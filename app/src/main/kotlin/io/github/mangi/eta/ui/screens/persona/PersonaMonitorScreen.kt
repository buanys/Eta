package io.github.mangi.eta.ui.screens.persona

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.persona.PersonaAutonomy
import io.github.mangi.eta.agent.persona.PersonaProfile
import io.github.mangi.eta.agent.persona.PersonaSnapshot
import io.github.mangi.eta.data.db.PersonaDatabase
import io.github.mangi.eta.data.db.PersonaEventEntity
import io.github.mangi.eta.data.db.PersonaExpressionEntity
import io.github.mangi.eta.data.repository.PersonaRepository
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.screens.characters.CharacterTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
 * 状态只读——状态是「经历」的结果，不给手动改的入口。
 * 人格卡与表达库是它自己的东西，这两块可以编辑。
 */
@Composable
internal fun PersonaMonitorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<PersonaSnapshot?>(null) }
    var events by remember { mutableStateOf<List<PersonaEventEntity>>(emptyList()) }
    var interactions by remember { mutableIntStateOf(0) }
    var firstSeenAt by remember { mutableLongStateOf(0L) }
    var autonomy by remember { mutableStateOf(PersonaAutonomy.Action.SILENT) }
    var profile by remember { mutableStateOf("") }
    var expressions by remember { mutableStateOf<List<PersonaExpressionEntity>>(emptyList()) }
    var editing by remember { mutableStateOf(false) }
    var draftTraits by remember { mutableStateOf("") }
    var draftBoundaries by remember { mutableStateOf("") }
    var generation by remember { mutableIntStateOf(0) }

    fun repository() = PersonaRepository(PersonaDatabase.get(context).personaDao())

    LaunchedEffect(generation) {
        withContext(Dispatchers.IO) {
            val dao = PersonaDatabase.get(context).personaDao()
            val repo = PersonaRepository(dao)
            val current = repo.current()
            val recent = dao.recentEvents(EVENT_LIMIT)
            val count = dao.countEvents("chat.user")
            val json = repo.profileJson()
            val phrases = repo.expressions()
            val action = repo.autonomyPreview(current, System.currentTimeMillis())
            withContext(Dispatchers.Main) {
                snapshot = current
                events = recent
                interactions = count
                firstSeenAt = recent.lastOrNull()?.createdAt ?: 0L
                profile = json
                expressions = phrases
                autonomy = action
            }
        }
    }

    val state = snapshot ?: PersonaSnapshot()
    val card = remember(profile) { PersonaProfile.card(profile) }

    ScaffoldPage(title = stringResource(R.string.persona_monitor_title), onBack = onBack) {
        item { PersonaMonologue(state, interactions, firstSeenAt, autonomy) }
        item { SmallTitle(stringResource(R.string.persona_monitor_feeling)) }
        item { PersonaFeelingCard(state) }
        item { SmallTitle(stringResource(R.string.persona_card_title)) }
        item {
            PersonaCardSection(
                card = card,
                editing = editing,
                draftTraits = draftTraits,
                draftBoundaries = draftBoundaries,
                onTraitsChange = { draftTraits = it },
                onBoundariesChange = { draftBoundaries = it },
                onEdit = {
                    draftTraits = card.traits.joinToString("、")
                    draftBoundaries = card.boundaries.joinToString("\n")
                    editing = true
                },
                onCancel = { editing = false },
                onSave = {
                    val traits = draftTraits.split("、", "，", ",", "\n")
                        .map { it.trim() }.filter { it.isNotEmpty() }
                    val boundaries = draftBoundaries.lines()
                        .map { it.trim() }.filter { it.isNotEmpty() }
                    if (traits.isNotEmpty()) {
                        val json = PersonaProfile.encode(traits, card.voice, boundaries)
                        scope.launch {
                            withContext(Dispatchers.IO) { repository().updateProfile(json) }
                            editing = false
                            generation += 1
                        }
                    }
                },
            )
        }
        item { SmallTitle(stringResource(R.string.persona_expression_title)) }
        if (expressions.isEmpty()) {
            item { PersonaEmptyCard(stringResource(R.string.persona_expression_empty)) }
        } else {
            items(expressions, key = { it.id }) { expression ->
                PersonaExpressionRow(
                    expression = expression,
                    onDelete = {
                        scope.launch {
                            withContext(Dispatchers.IO) { repository().deleteExpression(expression.id) }
                            generation += 1
                        }
                    },
                )
            }
        }
        item { SmallTitle(stringResource(R.string.persona_monitor_diary)) }
        if (events.isEmpty()) {
            item { PersonaEmptyCard(stringResource(R.string.persona_monitor_events_empty)) }
        } else {
            events.forEach { event -> item { PersonaDiaryRow(event) } }
        }
    }
}

private const val EVENT_LIMIT = 12
private const val DAY_MS = 86_400_000L

@Composable
private fun PersonaMonologue(
    snapshot: PersonaSnapshot,
    interactions: Int,
    firstSeenAt: Long,
    autonomy: PersonaAutonomy.Action,
) {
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
                text = stringResource(R.string.persona_say_autonomy, stringResource(autonomyLabel(autonomy))),
                style = MiuixTheme.textStyles.footnote1,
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

private fun autonomyLabel(action: PersonaAutonomy.Action): Int = when (action) {
    PersonaAutonomy.Action.SILENT -> R.string.persona_autonomy_silent
    PersonaAutonomy.Action.ASK -> R.string.persona_autonomy_ask
    PersonaAutonomy.Action.ASSIST -> R.string.persona_autonomy_assist
    PersonaAutonomy.Action.ACT -> R.string.persona_autonomy_act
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
private fun PersonaCardSection(
    card: PersonaProfile.Card,
    editing: Boolean,
    draftTraits: String,
    draftBoundaries: String,
    onTraitsChange: (String) -> Unit,
    onBoundariesChange: (String) -> Unit,
    onEdit: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    if (editing) {
        Column(modifier = Modifier.fillMaxWidth()) {
            CharacterTextField(
                label = stringResource(R.string.persona_card_traits_label),
                value = draftTraits,
                onChange = onTraitsChange,
                enabled = true,
                minLines = 2,
            )
            CharacterTextField(
                label = stringResource(R.string.persona_card_boundaries_label),
                value = draftBoundaries,
                onChange = onBoundariesChange,
                enabled = true,
                minLines = 4,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.clickable { onCancel() }.padding(10.dp),
                )
                Text(
                    text = stringResource(R.string.action_save),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.clickable { onSave() }.padding(10.dp),
                )
            }
        }
        return
    }
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = card.traits.joinToString("、"),
                style = MiuixTheme.textStyles.body1,
            )
            if (card.voice.isNotBlank()) {
                Text(
                    text = stringResource(R.string.persona_card_voice_label, card.voice),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            card.boundaries.forEach { line ->
                Text(
                    text = "· $line",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                text = stringResource(R.string.action_edit),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.primary,
                modifier = Modifier.clickable { onEdit() }.padding(vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun PersonaExpressionRow(
    expression: PersonaExpressionEntity,
    onDelete: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = expression.text, style = MiuixTheme.textStyles.body1)
                Text(
                    text = stringResource(R.string.persona_expression_stats, expression.weight, expression.hits),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                text = stringResource(R.string.action_delete),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
                modifier = Modifier.clickable { onDelete() }.padding(start = 12.dp),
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
private fun PersonaEmptyCard(text: String) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(
            text = text,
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
