package io.github.mangi.eta.ui.screens.memory

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.memory.MemoryTelemetry
import io.github.mangi.eta.ui.components.PageBottomSpacer
import io.github.mangi.eta.ui.components.PageScaffold
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.model.AgentMemoryAction
import io.github.mangi.eta.ui.model.AgentMemoryUiState
import io.github.mangi.eta.ui.model.MemoryEntryUi
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun typeLabel(type: String): String = when (type) {
    "factual" -> "事实"
    "episodic" -> "经历"
    "semantic" -> "知识"
    "procedural" -> "技能"
    "social" -> "社交"
    "spatial" -> "地点"
    "prospective" -> "提醒"
    "affective" -> "情绪"
    else -> type
}

// ─────────────────────────────────────────────────────────────
// 主页（模型 v3）：纯文字。总数、状态、类型列表、刚才的活动
// ─────────────────────────────────────────────────────────────

@Composable
internal fun AgentMemoryScreen(
    state: AgentMemoryUiState,
    onOpenType: (String) -> Unit,
    onAction: (AgentMemoryAction) -> Unit,
) {
    val counts = remember(state.entries) {
        state.entries.groupingBy { it.type }.eachCount()
            .toList()
            .sortedByDescending { it.second }
    }
    val recent = state.activities.take(5)
    ScaffoldPage(
        title = stringResource(R.string.ui_memory_b55ff5),
        onBack = { onAction(AgentMemoryAction.NavigateBack) },
    ) {
        item(key = "memory_headline") {
            Headline(state = state, typeCount = counts.size)
        }
        item(key = "memory_profile_title") {
            SmallTitle("画像")
        }
        item(key = "memory_profile") {
            MemoryGroupCard {
                if (!state.engineReady) {
                    BasicComponent(title = "引擎未启动", summary = "启动后可查看")
                } else if (state.profileFacts.isEmpty() && state.profileContext.isEmpty()) {
                    BasicComponent(title = "还没有画像", summary = "每 10 轮抽取后从记忆里自动整理")
                } else {
                    state.profileFacts.forEach { (name, value) ->
                        BasicComponent(title = name, summary = value)
                    }
                    state.profileContext.forEach { (name, value) ->
                        BasicComponent(title = name, summary = value)
                    }
                }
            }
        }
        item(key = "memory_types_title") {
            SmallTitle("类型")
        }
        item(key = "memory_types") {
            MemoryGroupCard {
                if (counts.isEmpty()) {
                    BasicComponent(
                        title = if (state.engineReady) "还没有记忆" else "引擎未启动",
                        summary = if (state.engineReady) {
                            "聊几句之后会自动抽取"
                        } else {
                            "去设置里的「记忆引擎」预热"
                        },
                    )
                } else {
                    counts.forEach { (type, count) ->
                        ArrowPreference(
                            title = typeLabel(type),
                            summary = "$count 条",
                            onClick = { onOpenType(type) },
                        )
                    }
                }
            }
        }
        if (recent.isNotEmpty()) {
            item(key = "memory_recent_title") {
                SmallTitle("刚才")
            }
            item(key = "memory_recent") {
                MemoryGroupCard {
                    recent.forEach { activity ->
                        ActivityRow(activity)
                    }
                }
            }
        }
        item(key = "memory_bottom") {
            PageBottomSpacer()
        }
    }
}

/** 和设置页的分组卡片一致。 */
@Composable
private fun MemoryGroupCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
    ) {
        content()
    }
}

// ─────────────────────────────────────────────────────────────
// 读数
// ─────────────────────────────────────────────────────────────

@Composable
private fun Headline(state: AgentMemoryUiState, typeCount: Int) {
    val dim = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val empty = typeCount == 0
    val active = state.inFlight.firstOrNull()
    val engineTone = when {
        !state.engineReady -> DotTone.IDLE
        active != null -> DotTone.ACTIVE
        else -> DotTone.OK
    }
    val modelTone = when (state.modelState) {
        "就绪" -> DotTone.OK
        "加载中" -> DotTone.ACTIVE
        "加载失败" -> DotTone.BAD
        else -> DotTone.IDLE
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 28.dp, end = 28.dp, top = 4.dp, bottom = 18.dp),
    ) {
        Text(
            text = if (empty && !state.engineReady) "—" else "${state.entryCount}",
            style = MiuixTheme.textStyles.title1,
            fontSize = 56.sp,
            fontWeight = FontWeight.Light,
            letterSpacing = (-1).sp,
            maxLines = 1,
        )
        Text(
            text = when {
                empty && !state.engineReady -> "引擎未启动"
                empty -> "还没有记忆"
                else -> "条记忆 · $typeCount 类"
            },
            style = MiuixTheme.textStyles.body2,
            fontSize = 12.sp,
            letterSpacing = 1.5.sp,
            color = dim,
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            StatusItem(engineTone, if (state.engineReady) "引擎 运行中" else "引擎 已停止")
            StatusItem(
                modelTone,
                if (state.modelState == "未加载") "向量 按需加载" else "向量 ${state.modelState}",
            )
        }
        if (active != null) {
            Spacer(Modifier.height(8.dp))
            StatusItem(DotTone.ACTIVE, "正在${active.kind.label}", highlight = true)
        }
        state.notice?.let { notice ->
            Spacer(Modifier.height(10.dp))
            Text(
                text = notice,
                style = MiuixTheme.textStyles.body2,
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.error,
            )
        }
    }
}

private enum class DotTone { IDLE, ACTIVE, OK, BAD }

@Composable
private fun StatusItem(tone: DotTone, label: String, highlight: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ToneDot(tone)
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            fontSize = 12.sp,
            color = if (highlight) {
                MiuixTheme.colorScheme.primary
            } else {
                MiuixTheme.colorScheme.onSurfaceVariantSummary
            },
        )
    }
}

@Composable
private fun ToneDot(tone: DotTone) {
    if (tone == DotTone.ACTIVE) {
        // 全页唯一持续动的点
        val transition = rememberInfiniteTransition(label = "breath")
        val radius by transition.animateFloat(
            initialValue = 1.4f,
            targetValue = 2.4f,
            animationSpec = infiniteRepeatable(tween(820), RepeatMode.Reverse),
            label = "r",
        )
        Canvas(modifier = Modifier.size(8.dp)) {
            drawCircle(color = Color(0xFF8FB4D9), radius = radius.dp.toPx())
        }
        return
    }
    Box(
        modifier = Modifier.size(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(
                    when (tone) {
                        DotTone.OK -> Color(0xFF6FA37F)
                        DotTone.BAD -> MiuixTheme.colorScheme.error
                        else -> MiuixTheme.colorScheme.disabledOnSurface
                    },
                ),
        )
    }
}

// ─────────────────────────────────────────────────────────────
// 刚才的活动
// ─────────────────────────────────────────────────────────────

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

@Composable
private fun ActivityRow(activity: MemoryTelemetry.Activity) {
    val dim = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val numberStyle = MiuixTheme.textStyles.body2.copy(fontFeatureSettings = "tnum")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = clockFormat.format(Instant.ofEpochMilli(activity.startedAt)),
            style = numberStyle,
            fontSize = 12.sp,
            color = dim,
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = activity.kind.label,
            style = MiuixTheme.textStyles.body2,
            fontSize = 12.sp,
            color = dim,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = activity.summary,
            style = MiuixTheme.textStyles.body2,
            fontSize = 12.sp,
            color = dim.copy(alpha = 0.7f),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (activity.failed) "失败" else formatDuration(activity.durationMs),
            style = MiuixTheme.textStyles.body2,
            fontSize = 12.sp,
            color = if (activity.failed) MiuixTheme.colorScheme.error else dim,
        )
    }
}

private fun formatDuration(millis: Long): String = when {
    millis < 1000 -> "${millis}ms"
    millis < 60_000 -> "%.1fs".format(millis / 1000.0)
    else -> "${millis / 60_000}m"
}

// ─────────────────────────────────────────────────────────────
// 类型详情页
// ─────────────────────────────────────────────────────────────

@Composable
internal fun MemoryTypeScreen(
    state: AgentMemoryUiState,
    type: String,
    onBack: () -> Unit,
) {
    val entries = remember(state.entries, type) { state.entries.filter { it.type == type } }
    PageScaffold(
        title = "${typeLabel(type)} · ${entries.size} 条",
        onBack = onBack,
    ) { paddingValues, _, sidePadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = sidePadding + 16.dp),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            itemsIndexed(entries, key = { _, entry -> entry.id }) { index, entry ->
                MemoryRow(entry)
                if (index != entries.lastIndex) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MiuixTheme.colorScheme.dividerLine,
                    )
                }
            }
        }
    }
}

@Composable
private fun MemoryRow(entry: MemoryEntryUi) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
    ) {
        Text(
            text = entry.content,
            style = MiuixTheme.textStyles.body1,
            fontSize = 14.5.sp,
            lineHeight = 21.sp,
            maxLines = 3,
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = buildString {
                append(typeLabel(entry.type))
                append(" · ")
                append("${(entry.confidence * 100).toInt()}%")
                if (entry.createdAt > 0) {
                    append(" · ")
                    append(relativeTime(entry.createdAt))
                }
                if (entry.accessCount > 0) {
                    append(" · 召回 ")
                    append(entry.accessCount)
                    append(" 次")
                }
            },
            style = MiuixTheme.textStyles.body2,
            fontSize = 11.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

private fun relativeTime(epochMillis: Long): String {
    val elapsed = Duration.between(Instant.ofEpochMilli(epochMillis), Instant.now())
    return when {
        elapsed.toMinutes() < 1 -> "刚刚"
        elapsed.toHours() < 1 -> "${elapsed.toMinutes()} 分钟前"
        elapsed.toDays() < 1 -> "${elapsed.toHours()} 小时前"
        else -> "${elapsed.toDays()} 天前"
    }
}
