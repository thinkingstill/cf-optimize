package com.wlh.cfoptimize.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "cf_settings")

data class ScanConfig(
    val domain: String = "",
    val sample: Int = 1000,
    val repeat: Int = 3,
    val concurrency: Int = 100,
    val timeoutMs: Int = 4000,
    /** 阶段二整段复扫的 /24 个数，0 表示关闭聚焦 */
    val focusSegments: Int = 3,
    /** 跳过历史上反复证实没有可用主机的 /24 */
    val skipBadSegments: Boolean = true,
    /** 判定受限段所需的 403 次数，1 最激进、5 最保守 */
    val skipThreshold: Int = 2
) {
    companion object {
        const val SAMPLE_MIN = 50
        const val SAMPLE_MAX = 5956
        const val REPEAT_MIN = 1
        const val REPEAT_MAX = 5
        const val CONCURRENCY_MIN = 20
        const val CONCURRENCY_MAX = 300
        const val TIMEOUT_MIN = 2000
        const val TIMEOUT_MAX = 8000
        val FOCUS_OPTIONS = listOf(0, 2, 3, 5)
        val THRESHOLD_OPTIONS = listOf(1, 2, 3, 5)

        /**
         * 阶段一的实测有效率，用于参数面板的预期提示。
         * 近 5 轮真机记录为 16% / 23% / 26% / 37% / 40%，取 28% 作点估计；
         * 阶段二复扫优质段后整体有效率会升到 67% 左右，但那不是候选池的真实比例。
         */
        const val EXPECTED_VALID_RATIO = 0.28
    }
}

class Settings(private val context: Context) {

    private object Keys {
        val DOMAIN = stringPreferencesKey("domain")
        val SAMPLE = intPreferencesKey("sample")
        val REPEAT = intPreferencesKey("repeat")
        val CONCURRENCY = intPreferencesKey("concurrency")
        val TIMEOUT = intPreferencesKey("timeout")
        val FOCUS = intPreferencesKey("focus_segments")
        val SKIP_BAD = booleanPreferencesKey("skip_bad_segments")
        val SKIP_THRESHOLD = intPreferencesKey("skip_threshold")
        val PENDING = booleanPreferencesKey("pending_scan")
    }

    val config: Flow<ScanConfig> = context.dataStore.data.map { p ->
        val defaults = ScanConfig()
        ScanConfig(
            domain = p[Keys.DOMAIN] ?: defaults.domain,
            sample = p[Keys.SAMPLE] ?: defaults.sample,
            repeat = p[Keys.REPEAT] ?: defaults.repeat,
            concurrency = p[Keys.CONCURRENCY] ?: defaults.concurrency,
            timeoutMs = p[Keys.TIMEOUT] ?: defaults.timeoutMs,
            focusSegments = p[Keys.FOCUS] ?: defaults.focusSegments,
            skipBadSegments = p[Keys.SKIP_BAD] ?: defaults.skipBadSegments,
            skipThreshold = p[Keys.SKIP_THRESHOLD] ?: defaults.skipThreshold
        )
    }

    suspend fun save(config: ScanConfig) {
        context.dataStore.edit { p ->
            p[Keys.DOMAIN] = config.domain
            p[Keys.SAMPLE] = config.sample
            p[Keys.REPEAT] = config.repeat
            p[Keys.CONCURRENCY] = config.concurrency
            p[Keys.TIMEOUT] = config.timeoutMs
            p[Keys.FOCUS] = config.focusSegments
            p[Keys.SKIP_BAD] = config.skipBadSegments
            p[Keys.SKIP_THRESHOLD] = config.skipThreshold
        }
    }

    suspend fun setPending(value: Boolean) {
        context.dataStore.edit { it[Keys.PENDING] = value }
    }

    suspend fun pending(): Boolean = context.dataStore.data.first()[Keys.PENDING] ?: false
}
