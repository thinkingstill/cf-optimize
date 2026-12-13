package com.wlh.cfoptimize.data

import android.content.Context
import com.wlh.cfoptimize.core.Segments
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class SegmentStat(
    val base: String,
    val probes: Int,
    val ok: Int,
    /** 返回 403 的次数。403 是段级证据，用于识别受限段。 */
    val blocked: Int,
    val updatedAt: Long
) {
    val rate: Double get() = if (probes <= 0) 0.0 else ok.toDouble() / probes
    /** 样本是否足以判断整段质量 */
    val solid: Boolean get() = probes >= 20
    val restricted: Boolean get() = Segments.isRestricted(ok, blocked)
    val skipped: Boolean get() = Segments.shouldSkip(probes, ok, blocked)
}

/** 一次扫描对某个 /24 的增量。 */
data class SegmentDelta(val probes: Int, val ok: Int, val blocked: Int)

/**
 * 每个 /24 的历史质量记忆。用于跳过"反复证实没有可用主机"的段，节省探测时间。
 * 与历史记录分开存：历史是给用户看的，这里是给调度用的。
 */
class SegmentStore private constructor(context: Context) {

    companion object {
        private const val MAX_ENTRIES = 6000

        @Volatile
        private var instance: SegmentStore? = null

        fun get(context: Context): SegmentStore =
            instance ?: synchronized(this) {
                instance ?: SegmentStore(context.applicationContext).also { instance = it }
            }
    }

    private val file = File(context.filesDir, "segments.json")
    private val tmp = File(context.filesDir, "segments.json.tmp")
    private val lock = Any()
    private var cache: MutableMap<String, SegmentStat> = mutableMapOf()
    private var loaded = false

    private val _segments = MutableStateFlow<List<SegmentStat>>(emptyList())
    val segments: StateFlow<List<SegmentStat>> = _segments

    private fun publish() {
        _segments.value = cache.values.sortedWith(
            compareByDescending<SegmentStat> { it.probes }.thenByDescending { it.rate }
        )
    }

    fun load() {
        synchronized(lock) {
            if (loaded) return
            cache = read().associateBy { it.base }.toMutableMap()
            loaded = true
            publish()
        }
    }

    /** 需要跳过的段：已判定受限，或整段复扫后依然零命中。 */
    fun skipSegments(): Set<String> {
        synchronized(lock) {
            load()
            return cache.values.filter { it.skipped }.map { it.base }.toSet()
        }
    }

    /** batch: /24 基址 -> 本次增量 */
    fun record(batch: Map<String, SegmentDelta>) {
        if (batch.isEmpty()) return
        synchronized(lock) {
            load()
            val now = System.currentTimeMillis()
            batch.forEach { (base, delta) ->
                val old = cache[base]
                cache[base] = SegmentStat(
                    base = base,
                    probes = (old?.probes ?: 0) + delta.probes,
                    ok = (old?.ok ?: 0) + delta.ok,
                    blocked = (old?.blocked ?: 0) + delta.blocked,
                    updatedAt = now
                )
            }
            if (cache.size > MAX_ENTRIES) {
                val keep = cache.values.sortedByDescending { it.updatedAt }.take(MAX_ENTRIES)
                cache = keep.associateBy { it.base }.toMutableMap()
            }
            persist()
            publish()
        }
    }

    fun clear() {
        synchronized(lock) {
            cache = mutableMapOf()
            loaded = true
            persist()
            publish()
        }
    }

    fun snapshot(): List<SegmentStat> {
        synchronized(lock) {
            load()
            return cache.values.toList()
        }
    }

    private fun read(): List<SegmentStat> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { o ->
                    val base = o.optString("b")
                    if (base.isEmpty()) null
                    else SegmentStat(
                        base = base,
                        probes = o.optInt("p"),
                        ok = o.optInt("o"),
                        blocked = o.optInt("x"),
                        updatedAt = o.optLong("t")
                    )
                }
            }
        } catch (e: Exception) {
            runCatching {
                file.renameTo(File(file.parentFile, "segments.corrupt.${System.currentTimeMillis()}.json"))
            }
            emptyList()
        }
    }

    private fun persist() {
        try {
            val arr = JSONArray()
            cache.values.forEach {
                arr.put(JSONObject().apply {
                    put("b", it.base)
                    put("p", it.probes)
                    put("o", it.ok)
                    put("x", it.blocked)
                    put("t", it.updatedAt)
                })
            }
            val text = arr.toString()
            tmp.writeText(text)
            if (file.exists() && !file.delete()) {
                file.writeText(text)
                runCatching { tmp.delete() }
                return
            }
            if (!tmp.renameTo(file)) {
                file.writeText(text)
                runCatching { tmp.delete() }
            }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
        }
    }
}
