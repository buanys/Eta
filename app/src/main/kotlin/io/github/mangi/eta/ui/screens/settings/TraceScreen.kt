package io.github.mangi.eta.ui.screens.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.mangi.eta.R
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.trace.TraceSpanName
import io.github.mangi.eta.core.trace.TraceStatus
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.trace.TraceNode
import io.github.mangi.eta.data.trace.TracePathDiff
import io.github.mangi.eta.data.trace.TraceRepository
import io.github.mangi.eta.data.trace.TraceSummary
import io.github.mangi.eta.data.trace.TraceTree
import io.github.mangi.eta.ui.components.ScaffoldPage
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 执行轨迹：按 run 列出阶段树，标出断口（开始没闭合的阶段），
 * 并与首次跑通的黄金路径对比，直接回答"这条路打通没有"。
 */
@Composable
internal fun TraceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repository = remember(context) { TraceRepository(EtaDatabase.get(context)) }
    val scope = rememberCoroutineScope()
    var traces by remember { mutableStateOf<List<TraceSummary>>(emptyList()) }
    var detail by remember { mutableStateOf<TraceTree?>(null) }
    var diff by remember { mutableStateOf<TracePathDiff?>(null) }

    LaunchedEffect(Unit) {
        repository.importHookRecords(Prefs.cachedRemotePreferencesForUi(EtaApp.serviceInstance))
        traces = repository.recent()
    }

    // 轨迹详情是页面内部状态，不是独立路由。系统返回键要先回到列表，
    // 否则会直接退出整个轨迹页，跳回设置主页面。
    val detailBackState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = detailBackState,
        isBackEnabled = detail != null,
        onBackCompleted = {
            detail = null
            diff = null
        },
    )

    val current = detail
    if (current != null) {
        ScaffoldPage(
            title = stringResource(R.string.trace_detail_title),
            onBack = {
                detail = null
                diff = null
            },
        ) {
            item(key = "trace_summary") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    TraceSummaryLines(current, diff)
                }
            }
            item(key = "trace_tree_title") {
                SmallTitle(stringResource(R.string.trace_stages_title))
            }
            item(key = "trace_tree") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        current.roots.forEach { node -> TraceNodeRow(node, depth = 0) }
                    }
                }
            }
            item(key = "trace_export") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                ) {
                    ArrowPreference(
                        title = stringResource(R.string.trace_export),
                        onClick = { shareTraceText(context, buildTraceText(current)) },
                    )
                }
            }
        }
        return
    }

    ScaffoldPage(title = stringResource(R.string.trace_title), onBack = onBack) {
        if (traces.isEmpty()) {
            item(key = "trace_empty") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.trace_empty),
                        style = MiuixTheme.textStyles.body2,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            traceDayGroups(traces).forEach { group ->
                item(key = "trace_day_${group.key}") {
                    SmallTitle(stringResource(group.labelRes))
                }
                item(key = "trace_card_${group.key}") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                    ) {
                        Column {
                            group.items.forEachIndexed { index, summary ->
                                if (index > 0) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(start = 35.dp)
                                            .height(0.5.dp)
                                            .background(MiuixTheme.colorScheme.dividerLine),
                                    )
                                }
                                TraceRunRow(summary) {
                                    scope.launch {
                                        val tree = repository.tree(summary.traceId)
                                        if (tree != null) {
                                            diff = repository.compareWithGolden(summary.traceId)
                                            detail = tree
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item(key = "trace_clear") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(top = 12.dp),
                ) {
                    ArrowPreference(
                        title = stringResource(R.string.trace_clear),
                        onClick = {
                            scope.launch {
                                repository.clear()
                                traces = emptyList()
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * 一次运行的列表项：状态点、功能名、耗时、时间与阶段数。
 * 之前只有一行"对话 · 完整 · 11"，看不出这次跑了多久、几个阶段。
 */
@Composable
private fun TraceRunRow(summary: TraceSummary, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    val statusColor = when {
        summary.hasError -> scheme.error
        summary.hasBreak -> scheme.error.copy(alpha = 0.55f)
        else -> scheme.primary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(7.dp)
                .background(statusColor, CircleShape),
        )
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = featureLabel(summary.feature),
                    style = MiuixTheme.textStyles.body2,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = formatDuration(summary.durationMs),
                    style = MiuixTheme.textStyles.body2,
                    color = scheme.onSurfaceVariantSummary,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = buildString {
                        append(clockText(summary.startedAtMs))
                        append(" · ")
                        append(stringResource(R.string.trace_stage_count, summary.spanCount))
                    },
                    style = MiuixTheme.textStyles.footnote2,
                    color = scheme.onSurfaceVariantSummary,
                )
                if (summary.hasBreak || summary.hasError) {
                    Text(
                        text = " · " + stringResource(
                            if (summary.hasError) R.string.trace_status_error else R.string.trace_status_break,
                        ),
                        style = MiuixTheme.textStyles.footnote2,
                        color = scheme.error,
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = "›",
            style = MiuixTheme.textStyles.body2,
            color = scheme.onSurfaceVariantSummary,
        )
    }
}

private data class TraceDayGroup(
    val key: String,
    val labelRes: Int,
    val items: List<TraceSummary>,
)

private fun traceDayGroups(
    traces: List<TraceSummary>,
    now: Long = System.currentTimeMillis(),
): List<TraceDayGroup> {
    val midnight = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val todayStart = midnight.timeInMillis
    val yesterdayStart = (midnight.clone() as Calendar)
        .apply { add(Calendar.DAY_OF_YEAR, -1) }
        .timeInMillis
    val today = mutableListOf<TraceSummary>()
    val yesterday = mutableListOf<TraceSummary>()
    val earlier = mutableListOf<TraceSummary>()
    traces.forEach { summary ->
        when {
            summary.startedAtMs >= todayStart -> today += summary
            summary.startedAtMs >= yesterdayStart -> yesterday += summary
            else -> earlier += summary
        }
    }
    return buildList {
        if (today.isNotEmpty()) add(TraceDayGroup("today", R.string.trace_day_today, today))
        if (yesterday.isNotEmpty()) add(TraceDayGroup("yesterday", R.string.trace_day_yesterday, yesterday))
        if (earlier.isNotEmpty()) add(TraceDayGroup("earlier", R.string.trace_day_earlier, earlier))
    }
}

@Composable
private fun featureLabel(feature: String): String = stringResource(
    when (feature) {
        "chat" -> R.string.trace_feature_chat
        "scheduled" -> R.string.trace_feature_scheduled
        "subagent" -> R.string.trace_feature_subagent
        else -> R.string.trace_feature_system
    },
)

private fun formatDuration(ms: Long): String = when {
    ms < 1_000 -> "$ms ms"
    ms < 60_000 -> String.format(Locale.US, "%.1f s", ms / 1_000.0)
    else -> {
        val seconds = ms / 1_000
        String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
    }
}

private fun clockText(timeMs: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timeMs))

@Composable
private fun TraceSummaryLines(tree: TraceTree, diff: TracePathDiff?) {
    val statusColor = when {
        tree.hasBreak -> MiuixTheme.colorScheme.error.copy(alpha = 0.75f)
        tree.hasError -> MiuixTheme.colorScheme.error
        else -> MiuixTheme.colorScheme.primary
    }
    Column(Modifier.padding(vertical = 8.dp)) {
        SummaryLine(
            label = stringResource(R.string.trace_status_label),
            value = when {
                tree.hasBreak -> stringResource(R.string.trace_status_break)
                tree.hasError -> stringResource(R.string.trace_status_error)
                else -> stringResource(R.string.trace_status_ok)
            },
            valueColor = statusColor,
        )
        SummaryLine(
            label = stringResource(R.string.trace_total_ms),
            value = formatDuration(tree.totalMs),
        )
        diff?.let { path ->
            SummaryLine(
                label = stringResource(R.string.trace_golden_path),
                value = if (path.matchesGolden) {
                    stringResource(R.string.trace_path_match)
                } else {
                    buildString {
                        if (path.missing.isNotEmpty()) {
                            append(stringResource(R.string.trace_path_missing))
                            append(": ")
                            append(path.missing.joinToString { it })
                        }
                        if (path.extra.isNotEmpty()) {
                            if (isNotEmpty()) append(" · ")
                            append(stringResource(R.string.trace_path_extra))
                            append(": ")
                            append(path.extra.joinToString { it })
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun SummaryLine(
    label: String,
    value: String,
    valueColor: Color = Color.Unspecified,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = MiuixTheme.textStyles.body2)
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
            color = valueColor,
        )
    }
}

@Composable
private fun TraceNodeRow(node: TraceNode, depth: Int) {
    val indent = (depth * 14).dp
    val markColor = when (node.status) {
        TraceStatus.ERROR -> MiuixTheme.colorScheme.error
        TraceStatus.RUNNING, TraceStatus.ABANDONED -> MiuixTheme.colorScheme.error.copy(alpha = 0.6f)
        TraceStatus.OK -> MiuixTheme.colorScheme.primary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp + indent, end = 16.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = statusMark(node.status),
                style = MiuixTheme.textStyles.body2,
                color = markColor,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = spanLabel(node.name),
                style = MiuixTheme.textStyles.body2,
            )
        }
        Text(
            text = node.durationMs?.let(::formatDuration) ?: stringResource(R.string.trace_open_ended),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
    if (node.name == TraceSpanName.MODEL_PREFIX) {
        Text(
            text = buildString {
                append("round=").append(node.attributes["round"] ?: "?")
                append("  tools=").append(node.attributes["tools"]?.take(6) ?: "-")
                append("  system=").append(node.attributes["system"]?.take(6) ?: "-")
                append("  history=").append(node.attributes["history"]?.take(6) ?: "-")
                append("  head=").append(node.attributes["historyHead"]?.take(6) ?: "-")
                append("  (").append(node.attributes["toolCount"] ?: "?")
                append("/").append(node.attributes["systemMsgs"] ?: "?")
                append("/").append(node.attributes["historyMsgs"] ?: "?").append(")")
            },
            style = MiuixTheme.textStyles.footnote2.copy(fontFamily = FontFamily.Monospace),
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(start = 16.dp + indent + 16.dp, bottom = 3.dp),
        )
    }
    if (node.name == TraceSpanName.USAGE_RECEIVED) {
        val input = node.attributes["in"]?.toLongOrNull() ?: 0L
        val cached = node.attributes["cached"]?.toLongOrNull() ?: 0L
        val percent = if (input > 0) cached * 100 / input else null
        Text(
            text = buildString {
                append("round=").append(node.attributes["round"] ?: "?")
                append("  in=").append(node.attributes["in"] ?: "-")
                append("  cached=").append(node.attributes["cached"] ?: "-")
                append("  out=").append(node.attributes["out"] ?: "-")
                append("  write=").append(node.attributes["write"] ?: "-")
                percent?.let { append("  (").append(it).append("%)") }
            },
            style = MiuixTheme.textStyles.footnote2.copy(fontFamily = FontFamily.Monospace),
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(start = 16.dp + indent + 16.dp, bottom = 3.dp),
        )
    }
    node.children.forEach { child -> TraceNodeRow(child, depth + 1) }
}

private fun statusMark(status: TraceStatus): String = when (status) {
    TraceStatus.OK -> "✓"
    TraceStatus.RUNNING -> "…"
    TraceStatus.ERROR -> "✗"
    TraceStatus.ABANDONED -> "⊘"
}

@Composable
private fun spanLabel(name: String): String = stringResource(
    when (name) {
        TraceSpanName.UI_SEND -> R.string.trace_span_ui_send
        TraceSpanName.UI_RESULT -> R.string.trace_span_ui_result
        TraceSpanName.IPC_REQUEST -> R.string.trace_span_ipc_request
        TraceSpanName.RUNTIME_ADMIT -> R.string.trace_span_runtime_admit
        TraceSpanName.RUN_EXECUTE -> R.string.trace_span_run_execute
        TraceSpanName.CONTEXT_BUILD -> R.string.trace_span_context_build
        TraceSpanName.MODEL_REQUEST -> R.string.trace_span_model_request
        TraceSpanName.TOOL_EXECUTE -> R.string.trace_span_tool_execute
        TraceSpanName.PERSIST_SAVE -> R.string.trace_span_persist_save
        TraceSpanName.RUN_COMMIT -> R.string.trace_span_run_commit
        TraceSpanName.RUN_STARTED -> R.string.trace_span_run_started
        TraceSpanName.ROUND_STARTED -> R.string.trace_span_round_started
        TraceSpanName.CONTEXT_COMPACTION -> R.string.trace_span_compaction
        TraceSpanName.RUN_FINISHED -> R.string.trace_span_run_finished
        TraceSpanName.RUN_FAILED -> R.string.trace_span_run_failed
        TraceSpanName.MODEL_PREFIX -> R.string.trace_span_model_prefix
        TraceSpanName.CONTEXT_PRUNED -> R.string.trace_span_context_pruned
        TraceSpanName.USAGE_RECEIVED -> R.string.trace_span_usage
        TraceSpanName.MODEL_RETRY -> R.string.trace_span_model_retry
        else -> R.string.trace_span_unknown
    },
)

private fun buildTraceText(tree: TraceTree): String = buildString {
    appendLine("trace ${tree.traceId}")
    appendLine("feature ${tree.feature}")
    appendLine("total ${tree.totalMs}ms")
    appendLine()
    fun walk(node: TraceNode, depth: Int) {
        repeat(depth) { append("  ") }
        append(node.name)
        append(' ').append(node.status.wireValue)
        node.durationMs?.let { append(' ').append(it).append("ms") }
        if (node.attributes.isNotEmpty()) {
            append(' ')
            append(node.attributes.entries.joinToString(" ") { "${it.key}=${it.value}" })
        }
        appendLine()
        node.children.forEach { walk(it, depth + 1) }
    }
    tree.roots.forEach { walk(it, 0) }
}

private fun shareTraceText(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, null))
}
