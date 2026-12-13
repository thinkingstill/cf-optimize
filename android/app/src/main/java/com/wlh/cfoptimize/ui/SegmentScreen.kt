package com.wlh.cfoptimize.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wlh.cfoptimize.core.Segments
import com.wlh.cfoptimize.data.SegmentStat
import com.wlh.cfoptimize.ui.theme.NumberStyle
import com.wlh.cfoptimize.util.formatTime
import java.util.Locale

private enum class SegmentFilter(val label: String) {
    ALL("全部"),
    SOLID("整段复扫"),
    SKIPPED("将跳过")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SegmentScreen(
    segments: List<SegmentStat>,
    threshold: Int,
    onClear: () -> Unit
) {
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }

    val solid = remember(segments) { segments.filter { it.solid } }
    val skipped = remember(segments, threshold) {
        segments.filter { Segments.shouldSkip(it.probes, it.ok, it.blocked, threshold) }
    }
    val restrictedCount = remember(segments, threshold) {
        segments.count { Segments.isRestricted(it.ok, it.blocked, threshold) }
    }
    val shown = remember(segments, filter, skipped) {
        when (SegmentFilter.entries[filter]) {
            SegmentFilter.ALL -> segments
            SegmentFilter.SOLID -> solid
            SegmentFilter.SKIPPED -> skipped
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        SummaryCard(
            total = segments.size,
            solidCount = solid.size,
            skippedCount = skipped.size,
            restrictedCount = restrictedCount,
            threshold = threshold,
            onClear = { confirmClear = true }
        )
        Spacer(Modifier.height(12.dp))

        if (segments.isEmpty()) {
            EmptySegments()
        } else {
            QualityChart(solid)
            Spacer(Modifier.height(12.dp))

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentFilter.entries.forEachIndexed { index, item ->
                    SegmentedButton(
                        selected = filter == index,
                        onClick = { filter = index },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = SegmentFilter.entries.size
                        ),
                        label = { Text("${item.label} ${countFor(item, segments, solid, skipped)}") }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            if (shown.isEmpty()) {
                Text(
                    when (SegmentFilter.entries[filter]) {
                        SegmentFilter.SOLID -> "还没有整段复扫过的段。开启「聚焦段数」跑一次就有了。"
                        SegmentFilter.SKIPPED ->
                            "暂时没有会被跳过的段。受限段需要累计 $threshold 次 403 才会被判定。"

                        SegmentFilter.ALL -> "暂无数据"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 24.dp)
                )
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(shown, key = { it.base }) { stat ->
                        SegmentRow(stat, threshold)
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空段记忆？") },
            text = { Text("${segments.size} 个 /24 的探测记录将被清除，下次扫描不再跳过任何段。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClear()
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            }
        )
    }
}

private fun countFor(
    filter: SegmentFilter,
    all: List<SegmentStat>,
    solid: List<SegmentStat>,
    skipped: List<SegmentStat>
): Int = when (filter) {
    SegmentFilter.ALL -> all.size
    SegmentFilter.SOLID -> solid.size
    SegmentFilter.SKIPPED -> skipped.size
}

@Composable
private fun SummaryCard(
    total: Int,
    solidCount: Int,
    skippedCount: Int,
    restrictedCount: Int,
    threshold: Int,
    onClear: () -> Unit
) {
    Card(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("段记忆", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.weight(1f))
                if (total > 0) {
                    TextButton(onClick = onClear) { Text("清空") }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "已记录 $total 个 /24",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "整段复扫 $solidCount 个 · 将跳过 $skippedCount 个",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Text(
                buildString {
                    append("连续 $threshold 次 403 判定为受限段（整段不服务该域名），整段复扫零命中同样跳过。")
                    if (restrictedCount > 0) append(" 当前受限段 $restrictedCount 个。")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 只统计"样本 ≥ 20 次"的段，单次抽样的命中率没有统计意义。 */
@Composable
private fun QualityChart(solid: List<SegmentStat>) {
    val buckets = listOf(
        0 to "0%",
        1..49 to "1–49%",
        50..99 to "50–99%",
        100..100 to "100%"
    )
    val counts = buckets.map { (range, _) ->
        solid.count { stat ->
            val pct = (stat.rate * 100).toInt()
            when (range) {
                is Int -> pct == range
                is IntRange -> pct in range
                else -> false
            }
        }
    }
    val peak = (counts.maxOrNull() ?: 0).coerceAtLeast(1)
    val error = MaterialTheme.colorScheme.error
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)

    Column {
        Text(
            "命中率分布（样本 ≥ 20 次）",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        if (solid.isEmpty()) {
            Text(
                "还没有整段复扫的数据，跑一次带「聚焦段数」的扫描后这里会有分布图。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            buckets.forEachIndexed { index, (_, label) ->
                val count = counts[index]
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        label,
                        modifier = Modifier.width(52.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .height(14.dp)
                            .background(track, RoundedCornerShape(4.dp))
                    ) {
                        if (count > 0) {
                            Box(
                                Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(count.toFloat() / peak)
                                    .background(
                                        if (index == 0) error else primary.copy(alpha = 0.75f),
                                        RoundedCornerShape(4.dp)
                                    )
                            )
                        }
                    }
                    Text(
                        "$count",
                        modifier = Modifier.width(32.dp),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = NumberStyle.fontFamily
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End
                    )
                }
            }
        }
    }
}

@Composable
private fun SegmentRow(stat: SegmentStat, threshold: Int) {
    val ratePct = (stat.rate * 100).toInt()
    val skipped = Segments.shouldSkip(stat.probes, stat.ok, stat.blocked, threshold)
    val restricted = Segments.isRestricted(stat.ok, stat.blocked, threshold)
    val accent = when {
        skipped -> MaterialTheme.colorScheme.error
        // 单次抽样的命中率没有统计意义，弱化显示，避免与整段复扫的段视觉等权
        !stat.solid -> MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
        ratePct >= 90 -> MaterialTheme.colorScheme.primary
        ratePct >= 50 -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.outline
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stat.base,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = NumberStyle.fontFamily
                    )
                )
                if (skipped) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (restricted) "受限" else "跳过",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                buildString {
                    append("${stat.ok}/${stat.probes} 命中")
                    if (stat.blocked > 0) append(" · 403×${stat.blocked}")
                    if (!stat.solid) append(" · 样本不足")
                    append(" · ${formatTime(stat.updatedAt)}")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Box(
            Modifier
                .width(56.dp)
                .height(6.dp)
                .background(
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    RoundedCornerShape(3.dp)
                )
        ) {
            if (stat.rate > 0) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(stat.rate.toFloat())
                        .background(accent, RoundedCornerShape(3.dp))
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            String.format(Locale.US, "%3d%%", ratePct),
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = NumberStyle.fontFamily
            ),
            color = accent
        )
    }
}

@Composable
private fun EmptySegments() {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("还没有段数据", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "完成一次扫描后，这里会记录每个 /24 的命中情况",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
