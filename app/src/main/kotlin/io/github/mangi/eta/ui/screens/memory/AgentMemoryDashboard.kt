package io.github.mangi.eta.ui.screens.memory

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.memory.MemoryTelemetry
import io.github.mangi.eta.ui.components.PageScaffold
import io.github.mangi.eta.ui.model.AgentMemoryAction
import io.github.mangi.eta.ui.model.AgentMemoryUiState
import io.github.mangi.eta.ui.model.MemoryEntryUi
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// ─────────────────────────────────────────────────────────────
// 四色族：八种记忆类型归到四组，提醒和情绪用固定暖色，不跟主题走
// ─────────────────────────────────────────────────────────────

// 四个色族全部硬编码，不跟主题走。
// 跟主题走的话，某些主题下 primary 和 secondaryContainer 的色相几乎一样，
// 堆叠条会糊成一整块——实测过一次，左边两段看不出分界。
private const val FACT_COLOR = 0xFF4A90D9L      // 事实 / 知识
private const val SKILL_COLOR = 0xFF3FA88AL     // 技能 / 地点
private const val LIFE_COLOR = 0xFF9B7BB8L      // 经历 / 社交
private const val WARM_COLOR = 0xFFB4791EL      // 提醒 / 情绪

private fun typeGroup(type: String): Int = when (type) {
    "factual", "semantic" -> 0
    "procedural", "spatial" -> 1
    "episodic", "social" -> 2
    else -> 3
}

private fun groupColors(): List<Color> = listOf(
    Color(FACT_COLOR),
    Color(SKILL_COLOR),
    Color(LIFE_COLOR),
    Color(WARM_COLOR),
)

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
// 页面
// ─────────────────────────────────────────────────────────────

@Composable
internal fun AgentMemoryScreen(
    state: AgentMemoryUiState,
    onOpenType: (String) -> Unit,
    onAction: (AgentMemoryAction) -> Unit,
) {
    PageScaffold(
        title = stringResource(R.string.ui_memory_b55ff5),
        onBack = { onAction(AgentMemoryAction.NavigateBack) },
    ) { paddingValues, _, sidePadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = sidePadding + 16.dp),
        ) {
            NowBand(state)
            RecentBand(state.activities)
            Spacer(Modifier.height(20.dp))
            StockBand(state = state, onOpenType = onOpenType)
        }
    }
}

/**
 * 「存量」带：左边柱状图，右边类型索引。
 *
 * 左边 2/3 是八根柱子，高度按条数归一化；右边 1/3 只有文字——名字和条数，
 * 点进去看该类型的完整列表。柱状图只负责"一眼看出分布"，细节交给列表页。
 */
@Composable
private fun StockBand(
    state: AgentMemoryUiState,
    onOpenType: (String) -> Unit,
) {
    val colors = groupColors()
    val counts = remember(state.entries) {
        state.entries.groupingBy { it.type }.eachCount().toList().sortedByDescending { it.second }
    }
    SectionLabel("存量")
    Spacer(Modifier.height(12.dp))
    if (counts.isEmpty()) {
        EmptyStock(engineReady = state.engineReady)
        return
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        // 左 2/3：柱状图
        Box(
            modifier = Modifier
                .weight(2f)
                .height(184.dp),
        ) {
            StackedColumn(counts = counts, colors = colors)
        }
        Spacer(Modifier.width(16.dp))
        // 右 1/3：类型索引，只有文字
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            counts.forEach { (type, count) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onOpenType(type) }
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(colors[typeGroup(type)]),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = typeLabel(type),
                        style = MiuixTheme.textStyles.body2,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = count.toString(),
                        style = MiuixTheme.textStyles.body2,
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}

/**
 * 一根竖着的大柱子，按占比分成几段。
 *
 * 不是八根并排的柱子——那样看不出"总共多少、各占多少"。一整根从下往上堆，
 * 每段高度就是该类型在库里占的比例，柱子顶端一个数字给出总量。
 */
@Composable
private fun StackedColumn(
    counts: List<Pair<String, Int>>,
    colors: List<Color>,
) {
    val total = remember(counts) { counts.sumOf { it.second }.coerceAtLeast(1) }

    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val barWidth = (size.width * 0.54f).coerceIn(56.dp.toPx(), 88.dp.toPx())
            val left = (size.width - barWidth) / 2f
            val corner = CornerRadius(barWidth / 6f, barWidth / 6f)
            val seam = 1.5.dp.toPx()

            var bottom = size.height
            counts.forEachIndexed { index, (type, count) ->
                val rawHeight = size.height * count / total
                // 最底下一段兜住所有 seams，否则整根柱子会比容器矮
                val height = if (index == counts.lastIndex) {
                    bottom
                } else {
                    (rawHeight - seam).coerceAtLeast(2.dp.toPx())
                }
                val isTop = index == 0
                val isBottom = index == counts.lastIndex
                val radius = when {
                    isTop && isBottom -> corner
                    isTop -> CornerRadius(corner.x, corner.y)
                    else -> CornerRadius.Zero
                }
                drawRoundRect(
                    color = colors[typeGroup(type)],
                    topLeft = Offset(left, bottom - height),
                    size = Size(barWidth, height),
                    cornerRadius = radius,
                )
                // 底部受伤的话补一个圆角
                if (isBottom && !isTop) {
                    drawRoundRect(
                        color = colors[typeGroup(type)],
                        topLeft = Offset(left, bottom - corner.y * 2),
                        size = Size(barWidth, corner.y * 2),
                        cornerRadius = CornerRadius.Zero,
                    )
                }
                bottom -= height + seam
            }
        }
        // 柱子顶端的总数
        Text(
            text = "$total",
            style = MiuixTheme.textStyles.title1,
            fontSize = 28.sp,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp),
        )
    }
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
    val colors = groupColors()
    val entries = remember(state.entries, type) {
        state.entries.filter { it.type == type }
    }
    PageScaffold(
        title = "${typeLabel(type)} · ${entries.size} 条",
        onBack = onBack,
    ) { paddingValues, _, sidePadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = sidePadding + 16.dp),
        ) {
            itemsIndexed(entries, key = { _, entry -> entry.id }) { index, entry ->
                MemoryRow(entry, colors)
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

// ─────────────────────────────────────────────────────────────
// 「现在」带：三行状态 + 进行中指示
// ─────────────────────────────────────────────────────────────

@Composable
private fun NowBand(state: AgentMemoryUiState) {
    val active = state.inFlight.firstOrNull()
    val engineValue = if (state.engineReady) "运行中" else "未启动"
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

    Column(modifier = Modifier.heightIn(min = 76.dp).padding(top = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusUnit("引擎", engineValue, engineTone)
            StatusUnit(
                label = "模型",
                // 懒加载是设计不是故障，别让「未加载」看起来像出错
                value = if (state.modelState == "未加载") "按需加载" else state.modelState,
                tone = modelTone,
            )
            StatusUnit("库", "${state.entryCount} 条", DotTone.IDLE, showDot = false)
        }
        if (active != null) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BreathingDot(MiuixTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "正在${active.kind.label} · 已用 ${
                        ((System.currentTimeMillis() - active.startedAt) / 1000).coerceAtLeast(0)
                    }s",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.primary,
                )
            }
        }
    }
}

private enum class DotTone { IDLE, ACTIVE, OK, BAD }

@Composable
private fun StatusUnit(
    label: String,
    value: String,
    tone: DotTone,
    showDot: Boolean = true,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (showDot) {
            when (tone) {
                DotTone.ACTIVE -> BreathingDot(MiuixTheme.colorScheme.primary)
                else -> Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(
                            when (tone) {
                                DotTone.OK -> MiuixTheme.colorScheme.primary
                                DotTone.BAD -> MiuixTheme.colorScheme.error
                                else -> MiuixTheme.colorScheme.disabledOnSurface
                            },
                        ),
                )
            }
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = value,
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** 呼吸点：整页只有这一处持续动效。 */
@Composable
private fun BreathingDot(color: Color) {
    val transition = rememberInfiniteTransition(label = "breath")
    val radius by transition.animateFloat(
        initialValue = 1.5f,
        targetValue = 2.5f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "radius",
    )
    Canvas(modifier = Modifier.size(8.dp)) {
        drawCircle(color = color, radius = radius.dp.toPx())
    }
}

// ─────────────────────────────────────────────────────────────
// 「刚才」带：最近五条活动
// ─────────────────────────────────────────────────────────────

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

@Composable
private fun RecentBand(activities: List<MemoryTelemetry.Activity>) {
    Spacer(Modifier.height(18.dp))
    SectionLabel("刚才")
    if (activities.isEmpty()) {
        Text(
            text = "本次启动后还没有活动",
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(vertical = 10.dp),
        )
        return
    }
    activities.take(5).forEach { activity ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = clockFormat.format(Instant.ofEpochMilli(activity.startedAt)),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.width(14.dp))
            Text(
                text = activity.kind.label,
                style = MiuixTheme.textStyles.body2,
                modifier = Modifier.width(32.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = activity.summary,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (activity.failed) "失败" else formatDuration(activity.durationMs),
                style = MiuixTheme.textStyles.body2,
                color = if (activity.failed) {
                    MiuixTheme.colorScheme.error
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
            )
        }
    }
}

private fun formatDuration(millis: Long): String = when {
    millis < 1000 -> "${millis}ms"
    millis < 60_000 -> "%.1fs".format(millis / 1000.0)
    else -> "${millis / 60_000}m${(millis % 60_000) / 1000}s"
}

// ─────────────────────────────────────────────────────────────
// 「存量」带
// ─────────────────────────────────────────────────────────────

@Composable
private fun StockHeader(state: AgentMemoryUiState, selected: String?, onClear: () -> Unit) {
    Spacer(Modifier.height(20.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SectionLabel(if (selected == null) "存量" else "只看${typeLabel(selected)}")
        Spacer(Modifier.weight(1f))
        if (selected != null) {
            Text(
                text = "显示全部",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onClear),
            )
        } else if (state.isLoading) {
            Text(
                text = "读取中…",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun MemoryRow(entry: MemoryEntryUi, colors: List<Color>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp, max = 88.dp)
            .padding(vertical = 10.dp),
    ) {
        Text(
            text = entry.content,
            style = MiuixTheme.textStyles.body1,
            fontSize = 14.5.sp,
            lineHeight = 21.sp,
            maxLines = 2,
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(colors[typeGroup(entry.type)]),
            )
            Spacer(Modifier.width(5.dp))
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

@Composable
private fun EmptyStock(engineReady: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (engineReady) {
                "还没有记忆。聊几句之后会自动抽取。"
            } else {
                "引擎未启动。去设置里点一下「记忆引擎」预热。"
            },
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}
