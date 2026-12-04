package io.github.mangi.eta.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.repository.DailyUsage
import java.time.temporal.ChronoUnit
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val HEATMAP_WEEKS = 20
private val CellGap = 2.dp
private val MinCell = 6.dp
private val MaxCell = 14.dp
private val CellCorner = 2.dp

/**
 * 类 GitHub 贡献图的热力视图：一列一周，一行一天，颜色深浅代表当天 token 用量。
 * 格子宽度按可用宽度自适应，上限 [MaxCell]；空白日期同样占位，避免整列错位。
 */
@Composable
internal fun UsageHeatmap(
    data: List<DailyUsage>,
    modifier: Modifier = Modifier,
) {
    if (data.isEmpty()) return

    val byDate = remember(data) { data.associateBy { it.date } }
    val today = data.last().date
    val start = remember(today) {
        today.minusDays((HEATMAP_WEEKS * 7 - 1).toLong())
            .let { date -> date.minusDays((date.dayOfWeek.value - 1).toLong()) }
    }
    val columns = (ChronoUnit.DAYS.between(start, today).toInt() / 7) + 1
    val maxTokens = remember(data) { data.maxOfOrNull { it.tokens } ?: 0L }

    val scheme = MiuixTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.5f
    val palette = listOf(
        scheme.onSurface.copy(alpha = if (isDark) 0.10f else 0.07f),
        scheme.primary.copy(alpha = if (isDark) 0.28f else 0.18f),
        scheme.primary.copy(alpha = if (isDark) 0.50f else 0.38f),
        scheme.primary.copy(alpha = if (isDark) 0.75f else 0.65f),
        scheme.primary,
    )

    var selected by remember(data) { mutableStateOf<DailyUsage?>(null) }

    Column(modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = CellGap
            val cell = ((maxWidth - gap * (columns - 1)) / columns).coerceIn(MinCell, MaxCell)
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                repeat(columns) { column ->
                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        repeat(7) { row ->
                            val date = start.plusDays((column * 7 + row).toLong())
                            if (date.isAfter(today)) {
                                Box(Modifier.size(cell))
                            } else {
                                val day = byDate[date]
                                Box(
                                    Modifier
                                        .size(cell)
                                        .clip(RoundedCornerShape(CellCorner))
                                        .background(palette[heatLevel(day?.tokens ?: 0L, maxTokens)])
                                        .clickable { selected = day ?: DailyUsage(date, 0, 0) },
                                )
                            }
                        }
                    }
                }
            }
        }
        Text(
            text = selected?.let { day ->
                stringResource(
                    R.string.usage_heatmap_day,
                    day.date.toString(),
                    day.requests,
                    formatCompactTokens(day.tokens),
                )
            } ?: stringResource(R.string.usage_heatmap_hint),
            style = MiuixTheme.textStyles.body2,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

private fun heatLevel(tokens: Long, maxTokens: Long): Int {
    if (tokens <= 0L) return 0
    if (maxTokens <= 0L) return 1
    val ratio = tokens.toDouble() / maxTokens
    return when {
        ratio <= 0.25 -> 1
        ratio <= 0.50 -> 2
        ratio <= 0.75 -> 3
        else -> 4
    }
}

private fun formatCompactTokens(value: Long): String = when {
    value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format(Locale.US, "%.1fK", value / 1_000.0)
    else -> value.toString()
}
