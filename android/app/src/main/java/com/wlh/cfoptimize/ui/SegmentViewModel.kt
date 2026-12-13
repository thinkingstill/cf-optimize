package com.wlh.cfoptimize.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wlh.cfoptimize.data.SegmentStat
import com.wlh.cfoptimize.data.SegmentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SegmentViewModel(app: Application) : AndroidViewModel(app) {

    private val store = SegmentStore.get(app)

    val segments: StateFlow<List<SegmentStat>> = store.segments

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.load() }
        }
    }

    fun clear() {
        viewModelScope.launch(Dispatchers.IO) { store.clear() }
    }
}
