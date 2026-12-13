package com.wlh.cfoptimize.data

import android.content.Context
import com.wlh.cfoptimize.core.Segments
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

data class SegmentStat(
    val base: String,
    val probes: Int,
    val ok: Int,
    val updatedAt: Long
) {
    val rate: Double get() = if (probes <= 0) 0.0 else ok.toDouble() / probes
}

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

    fun load() {
        synchronized(lock) {
            if (loaded) return
            cache = read().associateBy { it.base }.toMutableMap()
            loaded = true
        }
    }

    /** 已知劣质段，阶段一直接排除。 */
    fun lowQualitySegments(): Set<String> {
        synchronized(lock) {
            load()
            return cache.values
                .filter { Segments.isLowQuality(it.probes, it.ok) }
                .map { it.base }
                .toSet()
        }
    }

    /** batch: /24 基址 -> (探测次数, 命中 2xx 次数) */
    fun record(batch: Map<String, Pair<Int, Int>>) {
        if (batch.isEmpty()) return
        synchronized(lock) {
            load()
            val now = System.currentTimeMillis()
            batch.forEach { (base, counts) ->
                val old = cache[base]
                cache[base] = SegmentStat(
                    base = base,
                    probes = (old?.probes ?: 0) + counts.first,
                    ok = (old?.ok ?: 0) + counts.second,
                    updatedAt = now
                )
            }
            if (cache.size > MAX_ENTRIES) {
                val keep = cache.values.sortedByDescending { it.updatedAt }.take(MAX_ENTRIES)
                cache = keep.associateBy { it.base }.toMutableMap()
            }
            persist()
        }
    }

    fun clear() {
        synchronized(lock) {
            cache = mutableMapOf()
            loaded = true
            persist()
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
                    else SegmentStat(base, o.optInt("p"), o.optInt("o"), o.optLong("t"))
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
