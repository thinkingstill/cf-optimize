package com.wlh.cfoptimize.ui

import android.app.Application
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wlh.cfoptimize.core.Ip
import com.wlh.cfoptimize.core.IpResult
import com.wlh.cfoptimize.core.ResultOrder
import com.wlh.cfoptimize.core.Segments
import com.wlh.cfoptimize.data.HistoryStore
import com.wlh.cfoptimize.data.IpSnapshot
import com.wlh.cfoptimize.data.RunRecord
import com.wlh.cfoptimize.data.ScanConfig
import com.wlh.cfoptimize.data.SegmentDelta
import com.wlh.cfoptimize.data.SegmentStore
import com.wlh.cfoptimize.data.Settings
import com.wlh.cfoptimize.net.DnsSeed
import com.wlh.cfoptimize.net.RangeFetcher
import com.wlh.cfoptimize.net.ScanEngine
import com.wlh.cfoptimize.net.ScanEvent
import com.wlh.cfoptimize.util.Net
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Phase { IDLE, FETCHING, SAMPLING, SCANNING, FINALIZING, DONE, CANCELLED, FAILED }

class ScanViewModel(app: Application) : AndroidViewModel(app) {

    data class UiState(
        val phase: Phase = Phase.IDLE,
        val config: ScanConfig = ScanConfig(),
        val totalProbes: Int = 0,
        val doneProbes: Int = 0,
        val validCount: Int = 0,
        val zeroLossCount: Int = 0,
        val elapsedMs: Long = 0L,
        val testedIps: Int = 0,
        val sorted: List<IpResult> = emptyList(),
        val rangesSource: String = "",
        val networkType: String = Net.UNKNOWN,
        val error: String? = null,
        val notice: String? = null,
        val historyCount: Int = 0,
        val best: IpResult? = null,
        /** 0=未开始，1=全池粗扫，2=优质段整段复扫 */
        val stage: Int = 0,
        val focusSegmentsFound: Int = 0,
        val seedIps: Set<String> = emptySet(),
        val skippedSegments: Int = 0
    ) {
        val running: Boolean
            get() = phase == Phase.FETCHING || phase == Phase.SAMPLING ||
                phase == Phase.SCANNING || phase == Phase.FINALIZING

        val progress: Float
            get() = if (totalProbes <= 0) 0f else (doneProbes.toFloat() / totalProbes).coerceIn(0f, 1f)

        val ratePerSec: Double
            get() = if (elapsedMs <= 0) 0.0 else doneProbes * 1000.0 / elapsedMs

        val etaMs: Long
            get() {
                val rate = ratePerSec
                if (rate <= 0.0) return 0L
                val remain = (totalProbes - doneProbes).coerceAtLeast(0)
                return (remain / rate * 1000).toLong()
            }

        val phaseLabel: String
            get() = when (phase) {
                Phase.IDLE -> "待开始"
                Phase.FETCHING -> "获取网段"
                Phase.SAMPLING -> "生成候选"
                Phase.SCANNING -> if (stage == 2) "聚焦复扫" else "并发探测"
                Phase.FINALIZING -> "汇总结果"
                Phase.DONE -> "已完成"
                Phase.CANCELLED -> "已取消"
                Phase.FAILED -> "失败"
            }
    }

    private val settings = Settings(app)
    private val history = HistoryStore.get(app)
    private val segmentStore = SegmentStore.get(app)
    private val fetcher = RangeFetcher(app)

    val items: SnapshotStateList<IpResult> = mutableStateListOf()

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var job: Job? = null

    init {
        viewModelScope.launch {
            val config = settings.config.first()
            _state.update {
                it.copy(config = config, networkType = Net.type(getApplication()))
            }
            withContext(Dispatchers.IO) {
                history.load()
                segmentStore.load()
            }
            if (settings.pending()) {
                settings.setPending(false)
                _state.update { it.copy(notice = "上次扫描被系统中断，结果未保存") }
            }
        }
        viewModelScope.launch {
            history.records.collect { records ->
                _state.update { it.copy(historyCount = records.size) }
            }
        }
        viewModelScope.launch {
            while (true) {
                _state.update { s ->
                    if (s.running) s.copy(networkType = Net.type(getApplication())) else s
                }
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    fun updateConfig(config: ScanConfig) {
        _state.update { it.copy(config = config) }
    }

    /**
     * 参数面板关闭时提交：立即更新界面上的参数卡并落盘。
     * 这样改完阈值/聚焦段数后不必先跑一次扫描，「段」页的判定口径也会同步。
     */
    fun applyConfig(config: ScanConfig) {
        if (config == _state.value.config) return
        _state.update { it.copy(config = config) }
        viewModelScope.launch { settings.save(config) }
    }

    fun refreshNetwork() {
        _state.update { it.copy(networkType = Net.type(getApplication())) }
    }

    fun dismissMessages() {
        _state.update { it.copy(error = null, notice = null) }
    }

    fun resetSegmentMemory() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { segmentStore.clear() }
            _state.update { it.copy(notice = "已清空段记忆，下次扫描会重新覆盖全部网段") }
        }
    }

    fun start(rawDomain: String, config: ScanConfig) {
        if (job?.isActive == true) return
        val domain = normalizeDomain(rawDomain)
        if (domain == null) {
            _state.update { it.copy(error = "域名格式不正确，请填写如 node.example.com") }
            return
        }
        val cfg = config.copy(domain = domain)
        items.clear()
        _state.update {
            it.copy(
                phase = Phase.FETCHING,
                config = cfg,
                error = null,
                notice = null,
                totalProbes = 0,
                doneProbes = 0,
                validCount = 0,
                zeroLossCount = 0,
                elapsedMs = 0L,
                testedIps = 0,
                sorted = emptyList(),
                best = null,
                stage = 0,
                focusSegmentsFound = 0,
                seedIps = emptySet(),
                skippedSegments = 0,
                networkType = Net.type(getApplication())
            )
        }

        job = viewModelScope.launch {
            try {
                settings.save(cfg)
                settings.setPending(true)
                val startedAt = System.currentTimeMillis()

                val ranges = fetcher.fetch()
                if (ranges.ranges.isEmpty()) {
                    fail("未获取到 Cloudflare 网段，请检查网络")
                    return@launch
                }
                _state.update { it.copy(phase = Phase.SAMPLING, rangesSource = ranges.source) }

                // 保底：域名当前解析到的 IP 先测，保证至少有几个确定可用的结果
                val seeds = runCatching { DnsSeed.resolve(domain) }.getOrDefault(emptyList())

                val blocks = Ip.expandSlash24(ranges.ranges)
                val lowQuality = if (cfg.skipBadSegments) {
                    withContext(Dispatchers.IO) { segmentStore.skipSegments(cfg.skipThreshold) }
                } else {
                    emptySet()
                }
                val allBlocks = blocks.toList()
                val pool = allBlocks.filter { Ip.format(it) !in lowQuality }.ifEmpty { allBlocks }

                val sampled = withContext(Dispatchers.Default) {
                    Ip.sampleBlocks(pool.toLongArray(), cfg.sample, Random.Default)
                }
                val firstStage = (seeds + sampled).distinct()
                if (firstStage.isEmpty()) {
                    fail("没有生成候选 IP")
                    return@launch
                }

                _state.update {
                    it.copy(
                        phase = Phase.SCANNING,
                        stage = 1,
                        seedIps = seeds.toSet(),
                        skippedSegments = allBlocks.size - pool.size,
                        totalProbes = firstStage.size * cfg.repeat,
                        testedIps = firstStage.size
                    )
                }

                val results = LinkedHashMap<String, IpResult>()
                var doneBase = 0
                var totalBase = 0
                var valid = 0
                var zeroLoss = 0

                suspend fun consume(candidates: List<String>, stage: Int) {
                    if (candidates.isEmpty()) return
                    val engine = ScanEngine(domain, cfg.repeat, cfg.concurrency, cfg.timeoutMs)
                    engine.scan(candidates).collect { event ->
                        when (event) {
                            is ScanEvent.Started -> Unit
                            is ScanEvent.Progress -> _state.update {
                                it.copy(
                                    stage = stage,
                                    doneProbes = doneBase + event.done,
                                    totalProbes = totalBase + event.total,
                                    elapsedMs = System.currentTimeMillis() - startedAt
                                )
                            }

                            is ScanEvent.Item -> {
                                results[event.result.ip] = event.result
                                if (event.result.usable) valid++
                                if (event.result.zeroLoss) zeroLoss++
                                items.add(event.result)
                                _state.update { it.copy(validCount = valid, zeroLossCount = zeroLoss) }
                            }

                            is ScanEvent.Finished -> Unit
                        }
                    }
                    doneBase += candidates.size * cfg.repeat
                    totalBase += candidates.size * cfg.repeat
                }

                consume(firstStage, 1)

                // 阶段二：把阶段一里表现最好的几个 /24 整段复扫
                if (cfg.focusSegments > 0) {
                    val topSegments = Segments.pickTop(results.values.toList(), cfg.focusSegments)
                    val seen = results.keys + firstStage
                    val extra = topSegments
                        .flatMap { Segments.expand24(it) }
                        .filter { it !in seen }
                        .distinct()
                    if (extra.isNotEmpty()) {
                        _state.update { it.copy(stage = 2, focusSegmentsFound = topSegments.size) }
                        consume(extra, 2)
                    }
                }

                // 记录每个 /24 的实际质量，供下次跳过受限段
                val batch = results.values
                    .groupBy { Segments.baseOf(it.ip) }
                    .filterKeys { it.isNotEmpty() }
                    .mapValues { (_, list) ->
                        SegmentDelta(
                            probes = list.size,
                            ok = list.count { it.httpOk },
                            blocked = list.count { it.httpCode == 403 }
                        )
                    }
                withContext(Dispatchers.IO) { segmentStore.record(batch) }

                _state.update { it.copy(phase = Phase.FINALIZING) }
                complete(results.values.sortedWith(ResultOrder), cfg, results.size)
            } catch (e: CancellationException) {
                withContext(NonCancellable) { settings.setPending(false) }
                _state.update { it.copy(phase = Phase.CANCELLED, notice = "已取消，本次结果不写入历史") }
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "扫描失败：${e.javaClass.simpleName}")
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    private suspend fun complete(sorted: List<IpResult>, config: ScanConfig, tested: Int) {
        // 优先取「握手成功且返回 2xx/3xx」的 IP；全都只返回错误码时才退回第一个可用 IP
        val best = sorted.firstOrNull { it.usable && it.httpOk }
            ?: sorted.firstOrNull { it.usable }
        val top = sorted.filter { it.usable }.take(20).map { IpSnapshot.of(it) }
        val snapshot = _state.value
        val record = RunRecord(
            id = UUID.randomUUID().toString(),
            finishedAt = System.currentTimeMillis(),
            domain = config.domain,
            networkType = Net.type(getApplication()),
            sample = config.sample,
            repeat = config.repeat,
            concurrency = config.concurrency,
            timeoutMs = config.timeoutMs,
            tested = tested,
            valid = snapshot.validCount,
            zeroLoss = snapshot.zeroLossCount,
            durationMs = snapshot.elapsedMs,
            rangesSource = snapshot.rangesSource,
            best = best?.let { IpSnapshot.of(it) },
            top = top
        )
        withContext(Dispatchers.IO) { history.append(record) }
        settings.setPending(false)
        _state.update {
            it.copy(phase = Phase.DONE, sorted = sorted, best = best, doneProbes = it.totalProbes)
        }
    }

    private suspend fun fail(message: String) {
        withContext(NonCancellable) { settings.setPending(false) }
        _state.update { it.copy(phase = Phase.FAILED, error = message) }
    }

    private fun normalizeDomain(raw: String): String? {
        var d = raw.trim().lowercase()
        d = d.removePrefix("https://").removePrefix("http://")
        d = d.substringBefore('/').substringBefore('?')
        d = d.substringBefore(':')
        if (d.isEmpty()) return null
        val pattern = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")
        return if (pattern.matches(d)) d else null
    }
}
