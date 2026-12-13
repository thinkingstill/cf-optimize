package com.wlh.cfoptimize.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast

/**
 * 复制到剪贴板并给出反馈。
 * Android 13+ 系统自带「已复制」浮层，此时不再叠加自己的 Toast，避免出现两次提示。
 */
fun copyToClipboard(context: Context, text: String, label: String? = null) {
    val manager = context.getSystemService(ClipboardManager::class.java) ?: return
    manager.setPrimaryClip(ClipData.newPlainText("cf-optimize", text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        val message = if (label.isNullOrBlank()) "已复制" else "已复制 $label"
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}
