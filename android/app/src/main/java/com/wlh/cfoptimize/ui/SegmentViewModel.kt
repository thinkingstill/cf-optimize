package com.wlh.cfoptimize.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wlh.cfoptimize.data.SegmentStat
import com.wlh.cfoptimize.data.SegmentStore
import com.wlh.cfoptimize.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SegmentViewModel(app: Application) : AndroidViewModel(app) {

    private val store = SegmentStore.get(app)
    private val settings = Settings(app)

    val segments: StateFlow<List<SegmentStat>> = store.segments

    /** 受限判定阈值跟随扫描参数，改完立即影响页面上的「将跳过」名单 */
    private val _threshold = MutableStateFlow(2)
    val threshold: StateFlow<Int> = _threshold.asStateFlow()

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.load() }
        }
        viewModelScope.launch {
            settings.config.collect { config ->
                _threshold.value = config.skipThreshold
            }
        }
    }

    fun clear() {
        viewModelScope.launch(Dispatchers.IO) { store.clear() }
    }
}
