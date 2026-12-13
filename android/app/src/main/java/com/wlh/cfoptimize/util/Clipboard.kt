package com.wlh.cfoptimize.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/**
 * 只负责写入剪贴板，不做任何 UI 反馈。
 * 反馈统一交给应用内的 CopyToast：部分 ROM（如 ColorOS）不显示系统的「已复制」浮层，
 * 只依赖系统提示会造成「点了没反应」的错觉。
 */
fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(ClipboardManager::class.java) ?: return
    manager.setPrimaryClip(ClipData.newPlainText("cf-optimize", text))
}
