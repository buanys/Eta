package io.github.mangi.eta.ui.screens.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.repository.DailyUsage
import io.github.mangi.eta.data.repository.UsageReport
import io.github.mangi.eta.data.repository.UsageStatsRepository
import io.github.mangi.eta.data.repository.UsageSummary
import io.github.mangi.eta.data.repository.UsageTimeRange
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.UsageHeatmap
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import java.util.Locale
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference

/**
 * 全局模型用量统计。数据来自独立的 usage_events 表，
 * 与聊天浮层的会话级统计同源（都取消息里的 usage 字段）。
 */
@Composable
internal fun UsageStatsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repository = remember(context) { UsageStatsRepository(context) }
    var range by remember { mutableStateOf(UsageTimeRange.SEVEN_DAYS) }
    var report by remember { mutableStateOf(UsageReport(range)) }
    var dailyUsage by remember { mutableStateOf<List<DailyUsage>>(emptyList()) }

    LaunchedEffect(range) {
        report = repository.report(range)
    }

    LaunchedEffect(Unit) {
        dailyUsage = repository.daily()
    }

    val rangeLabels = listOf(
        stringResource(R.string.usage_stats_range_today),
        stringResource(R.string.usage_stats_range_seven_days),
        stringResource(R.string.usage_stats_range_thirty_days),
        stringResource(R.string.usage_stats_range_all),
    )

    ScaffoldPage(
        title = stringResource(R.string.usage_stats_title),
        onBack = onBack,
    ) {
        item(key = "usage_range") {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                GlassDropdownPreference(
                    title = stringResource(R.string.usage_stats_range_title),
                    items = rangeLabels,
                    selectedIndex = range.ordinal,
                    backdrop = currentGlassOverlayBackdrop(),
                    onSelectedIndexChange = { index ->
                        UsageTimeRange.entries.getOrNull(index)?.let { range = it }
                    },
                )
            }
        }

        if (dailyUsage.isNotEmpty()) {
            item(key = "usage_heatmap") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    UsageHeatmap(
                        data = dailyUsage,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        }

        if (report.total.requests == 0) {
            item(key = "usage_empty") {
                Card(
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    BasicComponent(
                        title = stringResource(R.string.usage_stats_empty),
                        enabled = false,
                    )
                }
            }
        } else {
            item(key = "usage_total_title") {
                SmallTitle(stringResource(R.string.usage_stats_total_title))
            }
            item(key = "usage_total") {
                Card(
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    UsageRow(
                        title = stringResource(R.string.usage_stats_requests),
                        value = report.total.requests.toString(),
                    )
                    UsageRow(
                        title = stringResource(R.string.usage_stats_input_tokens),
                        value = formatTokenCount(report.total.inputTokens),
                    )
                    UsageRow(
                        title = stringResource(R.string.usage_stats_output_tokens),
                        value = formatTokenCount(report.total.outputTokens),
                    )
                    report.total.cacheHitRate?.let { hitRate ->
                        UsageRow(
                            title = stringResource(R.string.usage_stats_cache_hit),
                            value = formatPercent(hitRate),
                        )
                    }
                    if (report.total.llmMs > 0) {
                        UsageRow(
                            title = stringResource(R.string.usage_stats_avg_duration),
                            value = formatDuration(report.total.llmMs / report.total.requests),
                        )
                    }
                }
            }

            item(key = "usage_model_title") {
                SmallTitle(stringResource(R.string.usage_stats_by_model))
            }
            item(key = "usage_model") {
                Card(
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    report.byModel.forEach { entry ->
                        BasicComponent(
                            title = entry.label,
                            summary = summarize(entry.summary),
                        )
                    }
                }
            }

            item(key = "usage_kind_title") {
                SmallTitle(stringResource(R.string.usage_stats_by_kind))
            }
            item(key = "usage_kind") {
                Card(
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    report.byKind.forEach { entry ->
                        BasicComponent(
                            title = kindLabel(entry.kind),
                            summary = summarize(entry.summary),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageRow(title: String, value: String) {
    BasicComponent(title = title, summary = value)
}

@Composable
private fun kindLabel(kind: String): String = when (kind) {
    "compaction" -> stringResource(R.string.usage_stats_kind_compaction)
    else -> stringResource(R.string.usage_stats_kind_chat)
}

private fun summarize(summary: UsageSummary): String {
    val parts = mutableListOf<String>()
    parts += "${summary.requests} · ${formatTokenCount(summary.inputTokens)} in / " +
        "${formatTokenCount(summary.outputTokens)} out"
    summary.cacheHitRate?.let { parts += formatPercent(it) }
    return parts.joinToString(" · ")
}

private fun formatTokenCount(value: Long): String = when {
    value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format(Locale.US, "%.1fK", value / 1_000.0)
    else -> value.toString()
}

private fun formatPercent(rate: Float): String =
    String.format(Locale.US, "%.0f%%", rate * 100)

private fun formatDuration(ms: Long): String = when {
    ms >= 60_000 -> String.format(Locale.US, "%.1fm", ms / 60_000.0)
    ms >= 1_000 -> String.format(Locale.US, "%.1fs", ms / 1_000.0)
    else -> "${ms}ms"
}
