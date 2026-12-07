package io.github.mangi.eta.ui.screens.persona

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.persona.PersonaSnapshot
import io.github.mangi.eta.data.db.PersonaDatabase
import io.github.mangi.eta.data.db.PersonaEventEntity
import io.github.mangi.eta.data.repository.PersonaRepository
import io.github.mangi.eta.ui.components.ScaffoldPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 人格页：不以仪表盘的方式展示，而是让它用自己的口径讲自己。
 *
 * 只读，不提供手动改状态的入口——状态是「经历」的结果。
 */
@Composable
internal fun PersonaMonitorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf<PersonaSnapshot?>(null) }
    var events by remember { mutableStateOf<List<PersonaEventEntity>>(emptyList()) }
    var interactions by remember { mutableIntStateOf(0) }
    var firstSeenAt by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val dao = PersonaDatabase.get(context).personaDao()
            val current = PersonaRepository(dao).current()
            val recent = dao.recentEvents(EVENT_LIMIT)
            val count = dao.interactionCount()
            withContext(Dispatchers.Main) {
                snapshot = current
                events = recent
                interactions = count
                firstSeenAt = recent.lastOrNull()?.createdAt ?: 0L
            }
        }
    }

    val state = snapshot ?: PersonaSnapshot()
    ScaffoldPage(title = stringResource(R.string.persona_monitor_title), onBack = onBack) {
        item { PersonaMonologue(state, interactions, firstSeenAt) }
        item { SmallTitle(stringResource(R.string.persona_monitor_feeling)) }
        item { PersonaFeelingCard(state) }
        item { SmallTitle(stringResource(R.string.persona_monitor_diary)) }
        if (events.isEmpty()) {
            item { PersonaEmptyCard() }
        } else {
            events.forEach { event -> item { PersonaDiaryRow(event) } }
        }
    }
}

private const val EVENT_LIMIT = 12
private const val DAY_MS = 86_400_000L

@Composable
private fun PersonaMonologue(snapshot: PersonaSnapshot, interactions: Int, firstSeenAt: Long) {
    val accent = MiuixTheme.colorScheme.primary
    val mood = when {
        snapshot.energy <= 0.35 -> stringResource(R.string.persona_say_tired)
        snapshot.valence <= -0.3 -> stringResource(R.string.persona_say_annoyed)
        snapshot.valence >= 0.4 && snapshot.arousal >= 0.5 -> stringResource(R.string.persona_say_upbeat)
        snapshot.valence >= 0.2 -> stringResource(R.string.persona_say_good)
        else -> stringResource(R.string.persona_say_calm)
    }
    val relation = when {
        snapshot.trust < 0.25 -> stringResource(R.string.persona_say_stranger)
        snapshot.trust < 0.5 -> stringResource(R.string.persona_say_acquaintance)
        snapshot.trust < 0.75 -> stringResource(R.string.persona_say_close)
        else -> stringResource(R.string.persona_say_trusted)
    }
    val days = if (firstSeenAt > 0) {
        ((System.currentTimeMillis() - firstSeenAt) / DAY_MS).coerceAtLeast(0L) + 1
    } else {
        1L
    }
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = mood,
                style = MiuixTheme.textStyles.title3,
                color = accent,
            )
            Text(
                text = relation,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = stringResource(R.string.persona_say_history, days, interactions),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun PersonaFeelingCard(snapshot: PersonaSnapshot) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            FeelingBar(stringResource(R.string.persona_feel_valence), snapshot.valence, isValence = true)
            FeelingBar(stringResource(R.string.persona_feel_tension), snapshot.arousal, isValence = false)
            FeelingBar(stringResource(R.string.persona_feel_energy), snapshot.energy, isValence = false)
        }
    }
}

/** 只显示「差 / 平 / 好」，不报两位小数——数字一多就像仪表盘。 */
@Composable
private fun FeelingBar(label: String, value: Double, isValence: Boolean) {
    val normalized = ((value + if (isValence) 1.0 else 0.0) / 2.0).coerceIn(0.0, 1.0)
    val word = when {
        normalized < 0.35 -> stringResource(R.string.persona_level_low)
        normalized < 0.65 -> stringResource(R.string.persona_level_mid)
        else -> stringResource(R.string.persona_level_high)
    }
    val trackColor = MiuixTheme.colorScheme.onSurfaceVariantActions.copy(alpha = 0.25f)
    val fillColor = MiuixTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MiuixTheme.textStyles.body2)
            Text(
                text = word,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(6.dp)) {
            drawRoundRect(color = trackColor, cornerRadius = CornerRadius(3f, 3f))
            drawRoundRect(
                color = fillColor,
                size = Size(size.width * normalized.toFloat(), size.height),
                cornerRadius = CornerRadius(3f, 3f),
            )
        }
    }
}

@Composable
private fun PersonaDiaryRow(event: PersonaEventEntity) {
    val time = remember(event.createdAt) { dayLabel(event.createdAt) }
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = time,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(end = 14.dp),
            )
            Text(
                text = diaryLine(event),
                style = MiuixTheme.textStyles.body1,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun diaryLine(event: PersonaEventEntity): String = when (event.kind) {
    "praised" -> stringResource(R.string.persona_diary_praised)
    "rebuked" -> stringResource(
        R.string.persona_diary_rebuked,
        event.reason.ifBlank { stringResource(R.string.persona_diary_rebuked_plain) },
    )
    "late_night" -> stringResource(R.string.persona_diary_late_night)
    "long_session" -> stringResource(R.string.persona_diary_long_session)
    else -> stringResource(R.string.persona_diary_interaction)
}

@Composable
private fun PersonaEmptyCard() {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(
            text = stringResource(R.string.persona_monitor_events_empty),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(18.dp),
        )
    }
}

/** 用「今天 23:40」「昨天 08:12」「12-05 21:03」这种口语时间。 */
private fun dayLabel(timestamp: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = timestamp }
    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
    val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return "今天 $time"
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    val isYesterday = yesterday.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        yesterday.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    if (isYesterday) return "昨天 $time"
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
}
