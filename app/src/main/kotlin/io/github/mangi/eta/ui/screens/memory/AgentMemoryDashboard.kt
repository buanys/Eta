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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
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
// 色板
//
// 八种类型归四族。饱和度 50% 上下——40% 那次降过头，看着发脏；
// 60% 又太艳像调色板。同族第二个类型靠明度差区分。
// ─────────────────────────────────────────────────────────────

private const val FACT_COLOR = 0xFF6B8FBF
private const val SKILL_COLOR = 0xFF5A9C8C
private const val LIFE_COLOR = 0xFF9A8BB0
private const val WARM_COLOR = 0xFFBE924A

private val CHART_HEIGHT = 300.dp
private val CHART_WIDTH = 96.dp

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

/** 同族的第二个类型压暗一档，八种类型在柱子上才分得清。 */
private fun segmentColor(type: String, colors: List<Color>): Color {
    val base = colors[typeGroup(type)]
    return when (type) {
        "semantic", "spatial", "social", "affective" -> base.darken(0.16f)
        else -> base
    }
}

private fun Color.darken(amount: Float): Color = Color(
    red = (red * (1f - amount)).coerceIn(0f, 1f),
    green = (green * (1f - amount)).coerceIn(0f, 1f),
    blue = (blue * (1f - amount)).coerceIn(0f, 1f),
    alpha = alpha,
)

private fun Color.lighten(amount: Float): Color = Color(
    red = (red + (1f - red) * amount).coerceIn(0f, 1f),
    green = (green + (1f - green) * amount).coerceIn(0f, 1f),
    blue = (blue + (1f - blue) * amount).coerceIn(0f, 1f),
    alpha = alpha,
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
// 主页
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
                .padding(horizontal = sidePadding + 20.dp),
        ) {
            // 状态行：一行小字，不占地方
            StatusLine(state)
            Spacer(Modifier.height(18.dp))
            // 活动流：最多三条，空了就整块不出现
            val recent = state.activities.take(3)
            if (recent.isNotEmpty()) {
                RecentList(recent)
                Spacer(Modifier.height(22.dp))
            }
            // 柱子区：吃掉剩下的全部高度
            StockArea(
                state = state,
                onOpenType = onOpenType,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────
// 状态行
// ─────────────────────────────────────────────────────────────

private enum class DotTone { IDLE, ACTIVE, OK, BAD }

@Composable
private fun StatusLine(state: AgentMemoryUiState) {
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
    val dim = MiuixTheme.colorScheme.onSurfaceVariantSummary

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ToneDot(engineTone)
            Spacer(Modifier.width(5.dp))
            Text(
                text = if (state.engineReady) "运行中" else "已停止",
                style = MiuixTheme.textStyles.body2,
                fontSize = 12.sp,
                color = dim,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ToneDot(modelTone)
            Spacer(Modifier.width(5.dp))
            Text(
                text = if (state.modelState == "未加载") "向量按需加载" else "向量${state.modelState}",
                style = MiuixTheme.textStyles.body2,
                fontSize = 12.sp,
                color = dim,
            )
        }
        if (active != null) {
            Text(
                text = "正在${active.kind.label}",
                style = MiuixTheme.textStyles.body2,
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun ToneDot(tone: DotTone) {
    if (tone == DotTone.ACTIVE) {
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

// ─────────────────────────────────────────────────────────────
// 活动流
// ─────────────────────────────────────────────────────────────

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

@Composable
private fun RecentList(activities: List<MemoryTelemetry.Activity>) {
    val dim = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        activities.forEach { activity ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = clockFormat.format(Instant.ofEpochMilli(activity.startedAt)),
                    style = MiuixTheme.textStyles.body2,
                    fontSize = 12.sp,
                    color = dim,
                )
                Spacer(Modifier.width(12.dp))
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
    }
}

private fun formatDuration(millis: Long): String = when {
    millis < 1000 -> "${millis}ms"
    millis < 60_000 -> "%.1fs".format(millis / 1000.0)
    else -> "${millis / 60_000}m"
}

// ─────────────────────────────────────────────────────────────
// 柱子区
// ─────────────────────────────────────────────────────────────

@Composable
private fun StockArea(
    state: AgentMemoryUiState,
    onOpenType: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = groupColors()
    val counts = remember(state.entries) {
        state.entries.groupingBy { it.type }.eachCount()
            .toList()
            .sortedByDescending { it.second }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        if (counts.isEmpty()) {
            EmptyStock(engineReady = state.engineReady)
            return@Column
        }
        // 总量：压在柱子上方，字距拉开
        Text(
            text = "${state.entryCount}",
            style = MiuixTheme.textStyles.title1,
            fontSize = 52.sp,
            fontWeight = FontWeight.Light,
            letterSpacing = (-1).sp,
        )
        Text(
            text = "条记忆 · ${counts.size} 类",
            style = MiuixTheme.textStyles.body2,
            fontSize = 11.sp,
            letterSpacing = 1.5.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.height(24.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(CHART_HEIGHT),
            verticalAlignment = Alignment.Top,
        ) {
            StackedBar(counts = counts, colors = colors)
            Spacer(Modifier.width(28.dp))
            TypeIndex(counts = counts, colors = colors, onOpenType = onOpenType)
        }
    }
}

/**
 * 一根竖柱，每段自带纵向渐变。
 *
 * 不是整根盖一层光——那样段落一多，只有最上面那段像有光。
 * 每段从自身色提亮 18% 渐到压暗 22%，每段都像一块有厚度的板。
 */
@Composable
private fun StackedBar(
    counts: List<Pair<String, Int>>,
    colors: List<Color>,
) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .width(CHART_WIDTH)
            .fillMaxHeight()
            .shadow(
                elevation = 22.dp,
                shape = shape,
                ambientColor = colors[0].copy(alpha = 0.6f),
                spotColor = colors[0].copy(alpha = 0.6f),
            )
            .clip(shape),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            counts.forEachIndexed { index, (type, count) ->
                val base = segmentColor(type, colors)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(count.toFloat().coerceAtLeast(0.4f))
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    base.lighten(0.18f),
                                    base,
                                    base.darken(0.22f),
                                ),
                            ),
                        ),
                )
                if (index != counts.lastIndex) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(Color.Black.copy(alpha = 0.18f)),
                    )
                }
            }
        }
    }
}

/** 右侧索引：跟柱子等高，条目均分，点一个进详情。 */
@Composable
private fun androidx.compose.foundation.layout.RowScope.TypeIndex(
    counts: List<Pair<String, Int>>,
    colors: List<Color>,
    onOpenType: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        counts.forEach { (type, count) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onOpenType(type) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(segmentColor(type, colors)),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = typeLabel(type),
                    style = MiuixTheme.textStyles.body1,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "$count",
                    style = MiuixTheme.textStyles.body2,
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun EmptyStock(engineReady: Boolean) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (engineReady) "还没有记忆。聊几句之后会自动抽取。" else "引擎未启动，去设置里预热。",
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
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

@Composable
private fun MemoryRow(entry: MemoryEntryUi, colors: List<Color>) {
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(segmentColor(entry.type, colors)),
            )
            Spacer(Modifier.width(6.dp))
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
