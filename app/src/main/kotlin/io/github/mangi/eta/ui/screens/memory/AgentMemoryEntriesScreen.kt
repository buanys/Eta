package io.github.mangi.eta.ui.screens.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.mangi.eta.R
import io.github.mangi.eta.data.db.MemoryAuditEntity
import io.github.mangi.eta.data.model.MemoryDiagnostics
import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.model.MemoryUpdateResult
import io.github.mangi.eta.data.repository.MemoryRepository
import io.github.mangi.eta.ui.components.ScaffoldPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 记忆页：列表按创建时间倒序，点进详情看证据与变更记录。
 *
 * 数据直接读 `memory.db`（条目化），不再读写 Markdown。
 * 旧的 Markdown 编辑器在迁移完成前仍然存在，但入口已换成这里。
 */
@Composable
internal fun AgentMemoryEntriesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scopeFilter by remember { mutableStateOf(SCOPE_ALL) }
    var entries by remember { mutableStateOf<List<Pair<String, MemoryEntry>>>(emptyList()) }
    var selected by remember { mutableStateOf<Pair<String, MemoryEntry>?>(null) }
    var audit by remember { mutableStateOf<List<MemoryAuditEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var diagnostics by remember { mutableStateOf<MemoryDiagnostics?>(null) }

    suspend fun reload() {
        val scopes = SCOPE_ORDER.filter { scopeFilter == SCOPE_ALL || it == scopeFilter }
        val loaded = scopes
            .flatMap { scopeName ->
                withContext(Dispatchers.IO) {
                    MemoryRepository.forScope(context, scopeName).entries(200)
                }.map { scopeName to it }
            }
            .sortedByDescending { it.second.createdAt }
        // 体检行：一眼看出迁移跑没跑通、检索索引有没有掉行。
        val perScope = scopes.map { scopeName ->
            withContext(Dispatchers.IO) {
                MemoryRepository.forScope(context, scopeName).diagnostics()
            }
        }
        entries = loaded
        diagnostics = MemoryDiagnostics(
            active = perScope.sumOf { it.active },
            superseded = perScope.sumOf { it.superseded },
            archived = perScope.sumOf { it.archived },
            // FTS 是整表统计，取一份就够
            ftsRows = perScope.firstOrNull()?.ftsRows ?: -1,
        )
        loading = false
    }

    LaunchedEffect(scopeFilter) { reload() }

    val detailBackState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = detailBackState,
        isBackEnabled = selected != null,
        onBackCompleted = { selected = null },
    )

    val current = selected
    if (current != null) {
        var draft by remember(current.second.id, current.second.revision) {
            mutableStateOf(current.second.content)
        }
        var notice by remember(current.second.id) { mutableStateOf<String?>(null) }
        LaunchedEffect(current.second.id) {
            audit = withContext(Dispatchers.IO) {
                runCatching { MemoryRepository.forScope(context, current.first).audit(current.second.id) }
                    .getOrNull().orEmpty()
            }
        }
        ScaffoldPage(
            title = stringResource(R.string.memory_detail_title),
            onBack = { selected = null },
        ) {
            item(key = "memory_detail") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 内联编辑，不弹窗：改完直接保存，冲突时刷新为最新内容。
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it.take(200) },
                            textStyle = MiuixTheme.textStyles.body2.copy(
                                color = MiuixTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                                    RoundedCornerShape(10.dp),
                                )
                                .padding(10.dp),
                        )
                        notice?.let {
                            Text(
                                text = it,
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.error,
                            )
                        }
                        DetailLine(stringResource(R.string.memory_kind), kindLabel(current.second.kind))
                        DetailLine(stringResource(R.string.memory_source), sourceLabel(current.second.source))
                        DetailLine("subject", current.second.subject)
                        DetailLine(stringResource(R.string.memory_confidence), formatConfidence(current.second.confidence))
                        DetailLine("importance", formatConfidence(current.second.importance))
                        DetailLine(stringResource(R.string.memory_revision), current.second.revision.toString())
                        DetailLine(stringResource(R.string.memory_status), stringResource(statusLabel(current.second.status)))
                        if (current.second.validTo != null) {
                            DetailLine("valid_to", formatTime(current.second.validTo))
                        }
                        current.second.expiresAt?.let { expiresAt ->
                            val expired = expiresAt <= System.currentTimeMillis()
                            DetailLine("expires_at", formatTime(expiresAt) + if (expired) "（已过期）" else "")
                        }
                        if (current.second.pinned != 0) DetailLine("pinned", "已锁定")
                        DetailLine(
                            stringResource(R.string.memory_evidence),
                            current.second.evidenceId
                                ?: stringResource(R.string.memory_evidence_missing),
                        )
                    }
                }
            }
            item(key = "memory_audit_title") {
                SmallTitle(stringResource(R.string.memory_audit))
            }
            item(key = "memory_audit_list") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                ) {
                    Column {
                        if (audit.isEmpty()) {
                            Text(
                                text = "—",
                                style = MiuixTheme.textStyles.body2,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                        audit.forEachIndexed { index, row ->
                            if (index > 0) Box(Modifier.height(0.5.dp).fillMaxWidth().background(MiuixTheme.colorScheme.dividerLine))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("${row.action} · ${row.actor}", style = MiuixTheme.textStyles.body2)
                                Text(formatTime(row.at), style = MiuixTheme.textStyles.footnote2)
                            }
                        }
                    }
                }
            }
            item(key = "memory_pin") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(top = 8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    val target = current.second
                                    val result = withContext(Dispatchers.IO) {
                                        MemoryRepository.forScope(context, current.first).update(
                                            id = target.id,
                                            expectedRevision = target.revision,
                                            pinned = target.pinned == 0,
                                            actor = MemorySource.USER,
                                        )
                                    }
                                    when (result) {
                                        is MemoryUpdateResult.Ok -> {
                                            selected = current.first to result.entry
                                            reload()
                                        }
                                        is MemoryUpdateResult.Conflict -> {
                                            notice = context.getString(R.string.memory_conflict)
                                            selected = current.first to result.current
                                        }
                                        is MemoryUpdateResult.Missing -> {
                                            notice = context.getString(R.string.memory_missing)
                                            selected = null
                                            reload()
                                        }
                                        // 页面以 user 身份写入，锁不会拦住它。
                                        is MemoryUpdateResult.Locked -> Unit
                                    }
                                }
                            }
                            .padding(16.dp),
                    ) {
                        Text(
                            text = if (current.second.pinned != 0) "解除锁定" else "锁定这条记忆",
                            style = MiuixTheme.textStyles.body2,
                        )
                    }
                }
            }
            item(key = "memory_save") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(top = 12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        MemoryRepository.forScope(context, current.first).update(
                                            id = current.second.id,
                                            expectedRevision = current.second.revision,
                                            content = draft.trim().take(200),
                                            actor = MemorySource.USER,
                                        )
                                    }
                                    when (result) {
                                        is MemoryUpdateResult.Ok -> {
                                            selected = current.first to result.entry
                                            reload()
                                        }
                                        is MemoryUpdateResult.Conflict -> {
                                            // 用户优先：不重试覆盖，直接展示最新内容。
                                            notice = context.getString(R.string.memory_conflict)
                                            selected = current.first to result.current
                                        }
                                        is MemoryUpdateResult.Missing -> {
                                            notice = context.getString(R.string.memory_missing)
                                            selected = null
                                            reload()
                                        }
                                        is MemoryUpdateResult.Locked -> {
                                            // 页面以 user 身份写入，锁不会拦住它；仍然刷新为最新内容。
                                            selected = current.first to result.entry
                                            reload()
                                        }
                                    }
                                }
                            }
                            .padding(16.dp),
                    ) {
                        Text(stringResource(R.string.memory_save), style = MiuixTheme.textStyles.body2)
                    }
                }
            }
            if (current.second.kind == MemoryKind.INFERENCE) {
                item(key = "memory_confirm") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(top = 12.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            MemoryRepository.forScope(context, current.first)
                                                .confirm(current.second.id, MemorySource.USER)
                                        }
                                        selected = null
                                        reload()
                                    }
                                }
                                .padding(16.dp),
                        ) {
                            Text(stringResource(R.string.memory_confirm_fact), style = MiuixTheme.textStyles.body2)
                        }
                    }
                }
            }
            item(key = "memory_delete") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(top = 12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        MemoryRepository.forScope(context, current.first)
                                            .forget(current.second.id, "用户手动删除", MemorySource.USER)
                                    }
                                    selected = null
                                    reload()
                                }
                            }
                            .padding(16.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.memory_delete),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
        return
    }

    ScaffoldPage(title = stringResource(R.string.memory_page_title), onBack = onBack) {
        item(key = "memory_scopes") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(8.dp)) {
                    listOf(SCOPE_ALL, SCOPE_MAIN, SCOPE_ASSISTANT).forEach { option ->
                        val active = scopeFilter == option
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    if (active) MiuixTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    else MiuixTheme.colorScheme.surface,
                                    CircleShape,
                                )
                                .clickable { scopeFilter = option }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(scopeLabel(option)),
                                style = MiuixTheme.textStyles.body2,
                                color = if (active) MiuixTheme.colorScheme.primary
                                else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
        }
        diagnostics?.let { fit ->
            item(key = "memory_diagnostics") {
                Text(
                    text = fit.summary,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
        if (loading) {
            item(key = "memory_loading") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                ) {
                    Text("…", modifier = Modifier.padding(16.dp))
                }
            }
        } else if (entries.isEmpty()) {
            item(key = "memory_empty") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.memory_empty),
                        style = MiuixTheme.textStyles.body2,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            item(key = "memory_list") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                ) {
                    Column {
                        entries.forEachIndexed { index, (scopeName, entry) ->
                            if (index > 0) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp)
                                        .height(0.5.dp)
                                        .background(MiuixTheme.colorScheme.dividerLine),
                                )
                            }
                            MemoryRow(scopeName, entry) { selected = scopeName to entry }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryRow(scopeName: String, entry: MemoryEntry, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    val active = entry.status == MemoryEntry.STATUS_ACTIVE
    val statusText = if (active) null else stringResource(statusLabel(entry.status))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(7.dp).background(
                if (active) kindColor(entry.kind, scheme.primary, scheme.error)
                else scheme.onSurfaceVariantSummary.copy(alpha = 0.35f),
                CircleShape,
            )
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = entry.content.ifBlank { "（已归档，正文已清空）" },
                style = MiuixTheme.textStyles.body2,
                color = if (active) scheme.onSurface else scheme.onSurfaceVariantSummary,
            )
            Text(
                text = buildString {
                    if (statusText != null) append(statusText).append(" · ")
                    append(kindLabel(entry.kind))
                    append(" · ").append(formatConfidence(entry.confidence))
                    append(" · ").append(formatTime(entry.createdAt))
                    if (entry.pinned != 0) append(" · 已锁")
                    if (entry.expiredAt(System.currentTimeMillis())) append(" · 已过期")
                },
                style = MiuixTheme.textStyles.footnote2,
                color = scheme.onSurfaceVariantSummary,
            )
        }
        Text(
            text = scopeShort(scopeName),
            style = MiuixTheme.textStyles.footnote2,
            color = scheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(value, style = MiuixTheme.textStyles.body2)
    }
}

private const val SCOPE_ALL = "all"
private const val SCOPE_MAIN = "main"
private const val SCOPE_ASSISTANT = "assistant"
private val SCOPE_ORDER = listOf(SCOPE_MAIN, SCOPE_ASSISTANT)

private fun scopeLabel(scope: String): Int = when (scope) {
    SCOPE_MAIN -> R.string.memory_scope_main
    SCOPE_ASSISTANT -> R.string.memory_scope_assistant
    else -> R.string.memory_scope_all
}

private fun scopeShort(scope: String): String = if (scope == SCOPE_ASSISTANT) "助手" else "应用"

private fun statusLabel(status: String): Int = when (status) {
    MemoryEntry.STATUS_SUPERSEDED -> R.string.memory_status_superseded
    MemoryEntry.STATUS_ARCHIVED -> R.string.memory_status_archived
    MemoryEntry.STATUS_DELETED -> R.string.memory_status_deleted
    else -> R.string.memory_status_active
}

private fun kindLabel(kind: MemoryKind): String = when (kind) {
    MemoryKind.FACT -> "事实"
    MemoryKind.PREFERENCE -> "偏好"
    MemoryKind.CONSTRAINT -> "约束"
    MemoryKind.AUTHORIZATION -> "授权"
    MemoryKind.TABOO -> "禁忌"
    MemoryKind.EVENT -> "经历"
    MemoryKind.PROMISE -> "约定"
    MemoryKind.MOMENT -> "共同回忆"
    MemoryKind.SELF -> "它的经历"
    MemoryKind.OPINION -> "它的看法"
    MemoryKind.INFERENCE -> "推断"
}

@Composable
private fun sourceLabel(source: MemorySource): String = stringResource(
    when (source) {
        MemorySource.USER -> R.string.memory_source_user
        MemorySource.IMPORT -> R.string.memory_source_import
        MemorySource.MODEL -> R.string.memory_source_model
        MemorySource.TOOL -> R.string.memory_source_tool
        MemorySource.SELF -> R.string.memory_source_self
    },
)

private fun kindColor(kind: MemoryKind, normal: androidx.compose.ui.graphics.Color, warn: androidx.compose.ui.graphics.Color) =
    when (kind) {
        MemoryKind.TABOO -> warn
        MemoryKind.INFERENCE -> warn.copy(alpha = 0.55f)
        else -> normal
    }

private fun formatConfidence(value: Double): String =
    String.format(Locale.US, "%.2f", value)

private fun formatTime(value: Long?): String =
    value?.let { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(it)) } ?: "—"
