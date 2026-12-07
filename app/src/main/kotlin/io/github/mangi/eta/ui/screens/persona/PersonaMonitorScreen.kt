package io.github.mangi.eta.ui.screens.persona

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.persona.PersonaGrowthMath
import io.github.mangi.eta.agent.persona.PersonaHints
import io.github.mangi.eta.agent.persona.PersonaProfile
import io.github.mangi.eta.agent.persona.life.PersonaLife
import io.github.mangi.eta.agent.persona.life.PersonaLifeMath
import io.github.mangi.eta.data.db.PersonaDatabase
import io.github.mangi.eta.data.db.PersonaDayEntity
import io.github.mangi.eta.data.db.PersonaEventEntity
import io.github.mangi.eta.data.db.PersonaGrowthEntity
import io.github.mangi.eta.data.db.PersonaNoteEntity
import io.github.mangi.eta.data.db.PersonaThreadEntity
import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.repository.MemoryRepository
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
 * 它的生活：聊天背后的那块地方。
 *
 * 不是仪表盘——没有雷达、没有进度条、不显示小数。四个区各自回答一个问题：
 * 今天过得怎么样、它自己在忙什么、你们现在什么关系、它记住了什么。
 */
@Composable
internal fun PersonaMonitorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var generation by remember { mutableIntStateOf(0) }

    var life by remember { mutableStateOf(PersonaLife()) }
    var day by remember { mutableStateOf<PersonaDayEntity?>(null) }
    var notes by remember { mutableStateOf<List<PersonaNoteEntity>>(emptyList()) }
    var threads by remember { mutableStateOf<List<PersonaThreadEntity>>(emptyList()) }
    var growth by remember { mutableStateOf<List<PersonaGrowthEntity>>(emptyList()) }
    var memories by remember { mutableStateOf<List<MemoryEntry>>(emptyList()) }
    var events by remember { mutableStateOf<List<PersonaEventEntity>>(emptyList()) }
    var profile by remember { mutableStateOf("") }

    var editing by remember { mutableStateOf(false) }
    var draftTraits by remember { mutableStateOf("") }
    var draftBoundaries by remember { mutableStateOf("") }

    LaunchedEffect(generation) {
        withContext(Dispatchers.IO) {
            val dao = PersonaDatabase.get(context).personaDao()
            val repository = PersonaRepository(dao)
            val currentLife = repository.life()
            val today = dao.days(1).firstOrNull()
            val recentNotes = dao.notes(12)
            val openThreads = dao.threads(24)
            val growthRecords = dao.growth(10)
            val recentEvents = dao.eventsSince(System.currentTimeMillis() - 86_400_000L)
            val entries = runCatching {
                MemoryRepository.forScope(context, "assistant").entries(80)
            }.getOrDefault(emptyList())
            val json = repository.profileJson()
            withContext(Dispatchers.Main) {
                life = currentLife
                day = today
                notes = recentNotes
                threads = openThreads
                growth = growthRecords
                events = recentEvents
                memories = entries
                profile = json
            }
        }
    }

    val card = remember(profile) { PersonaProfile.card(profile) }
    fun repository() = PersonaRepository(PersonaDatabase.get(context).personaDao())

    ScaffoldPage(title = stringResource(R.string.persona_life_title), onBack = onBack) {
        item { LifeTabs(tab) { tab = it } }

        when (tab) {
            0 -> {
                item { TodayCard(day) }
                item { SceneLine(life, notes.firstOrNull()) }
                item { SmallTitle(stringResource(R.string.persona_life_events)) }
                val todayEvents = events.asReversed()
                    .filter { it.reason.isNotBlank() || it.kind in labelledKinds }
                    .take(12)
                if (todayEvents.isEmpty()) {
                    item { EmptyCard(stringResource(R.string.persona_monitor_events_empty)) }
                } else {
                    items(todayEvents, key = { "${it.id}-${it.createdAt}" }) { event ->
                        EventRow(event)
                    }
                }
            }
            1 -> {
                item { SmallTitle(stringResource(R.string.persona_life_threads)) }
                if (threads.isEmpty()) {
                    item { EmptyCard(stringResource(R.string.persona_life_threads_empty)) }
                } else {
                    items(threads, key = { it.id }) { thread -> ThreadRow(thread) }
                }
                item { SmallTitle(stringResource(R.string.persona_life_notes)) }
                if (notes.isEmpty()) {
                    item { EmptyCard(stringResource(R.string.persona_life_notes_empty)) }
                } else {
                    items(notes, key = { it.id }) { note -> NoteRow(note) }
                }
            }
            2 -> {
                item { BondCard(life) }
                item { SmallTitle(stringResource(R.string.persona_life_growth)) }
                if (growth.isEmpty()) {
                    item { EmptyCard(stringResource(R.string.persona_life_growth_empty)) }
                } else {
                    items(growth, key = { it.id }) { record ->
                        GrowthRow(record) {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    PersonaGrowthServiceFactory.undo(context, record.id)
                                }
                                generation += 1
                            }
                        }
                    }
                }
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
                                val json = PersonaProfile.encode(
                                    traits,
                                    card.voice,
                                    boundaries,
                                    card.traits5,
                                )
                                scope.launch {
                                    withContext(Dispatchers.IO) { repository().updateProfile(json) }
                                    editing = false
                                    generation += 1
                                }
                            }
                        },
                    )
                }
            }
            else -> {
                item { SmallTitle(stringResource(R.string.persona_life_memories)) }
                if (memories.isEmpty()) {
                    item { EmptyCard(stringResource(R.string.persona_life_memories_empty)) }
                } else {
                    items(memories, key = { it.id }) { entry ->
                        MemoryRow(entry) {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    MemoryRepository.forScope(context, "assistant")
                                        .forget(entry.id, "主人让它忘掉")
                                }
                                generation += 1
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LifeTabs(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf(
        R.string.persona_life_today,
        R.string.persona_life_things,
        R.string.persona_life_bond,
        R.string.persona_life_memories,
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            Text(
                text = stringResource(label),
                style = if (active) MiuixTheme.textStyles.body1 else MiuixTheme.textStyles.body2,
                color = if (active) {
                    MiuixTheme.colorScheme.primary
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
                modifier = Modifier.clickable { onSelect(index) }.padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun TodayCard(day: PersonaDayEntity?) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (day == null) {
                Text(
                    text = stringResource(R.string.persona_life_today_empty),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                return@Column
            }
            Text(text = day.title, style = MiuixTheme.textStyles.title3)
            Text(text = day.summary, style = MiuixTheme.textStyles.body2)
            if (day.feeling.isNotBlank()) {
                Text(
                    text = day.feeling,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.primary,
                )
            }
        }
    }
}

/** 这一刻在干嘛：一句话，不用彩色点。 */
@Composable
private fun SceneLine(life: PersonaLife, latestNote: PersonaNoteEntity?) {
    val now = System.currentTimeMillis()
    val clock = Calendar.getInstance().apply { timeInMillis = now }
    val minute = clock.get(Calendar.HOUR_OF_DAY) * 60 + clock.get(Calendar.MINUTE)
    val asleep = io.github.mangi.eta.agent.persona.PersonaOutreachGate.sleeping(
        minute,
        life.settings.sleepStart,
        life.settings.sleepEnd,
    )
    val reading = latestNote != null && latestNote.ok == 1 &&
        now - latestNote.createdAt < 90L * 60 * 1000
    val missing = life.lastUserAt > 0 && now - life.lastUserAt > 36L * 60 * 60 * 1000
    val text = when {
        asleep -> stringResource(R.string.persona_scene_sleeping)
        reading -> stringResource(R.string.persona_scene_reading, latestNote!!.title)
        missing -> stringResource(R.string.persona_scene_missing)
        else -> stringResource(R.string.persona_scene_idle)
    }
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
    )
}

@Composable
private fun BondCard(life: PersonaLife) {
    val now = System.currentTimeMillis()
    val bond = PersonaLifeMath.bondNow(life.bond, now)
    val stages = PersonaLifeMath.stageNames(lover = false)
    val stage = stages[life.bond.stage.coerceIn(0, stages.lastIndex)]
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = stage, style = MiuixTheme.textStyles.title3)
            val hurt = bond.hurt
            if (hurt != null) {
                Text(
                    text = stringResource(R.string.persona_life_grudge, hurt.reason),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                )
            }
            val changes = PersonaLifeMath.recentChanges(life.bond, now)
            if (changes.isEmpty()) {
                Text(
                    text = stringResource(R.string.persona_life_bond_empty),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            } else {
                changes.forEach { change ->
                    Text(
                        text = "${dayLabel(change.at)} · ${change.reason}" +
                            if (change.forgiven) "（已道歉）" else "",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}

@Composable
private fun GrowthRow(record: PersonaGrowthEntity, onUndo: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        R.string.persona_life_growth_line,
                        PersonaGrowthMath.label(record.trait),
                    ),
                    style = MiuixTheme.textStyles.body1,
                )
                Text(
                    text = "${dayLabel(record.createdAt)} · ${record.because}",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            if (record.undone == 0) {
                Text(
                    text = stringResource(R.string.persona_life_undo),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.clickable { onUndo() }.padding(start = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun ThreadRow(thread: PersonaThreadEntity) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text(text = thread.title, style = MiuixTheme.textStyles.body1)
            if (thread.stage.isNotBlank()) {
                Text(
                    text = thread.stage,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                text = if (thread.owner == "self") {
                    stringResource(R.string.persona_life_thread_self)
                } else {
                    stringResource(R.string.persona_life_thread_user)
                },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun NoteRow(note: PersonaNoteEntity) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text(
                text = if (note.ok == 1) note.title else note.title,
                style = MiuixTheme.textStyles.body1,
            )
            if (note.feeling.isNotBlank() || note.why.isNotBlank()) {
                Text(
                    text = note.feeling.ifBlank { note.why },
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                text = dayLabel(note.createdAt),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun MemoryRow(entry: MemoryEntry, onForget: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = entry.content, style = MiuixTheme.textStyles.body1)
                Text(
                    text = "${memorySourceLabel(entry.source)} · ${entry.kind.wire}",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                text = stringResource(R.string.persona_life_forget),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
                modifier = Modifier.clickable { onForget() }.padding(start = 12.dp),
            )
        }
    }
}

@Composable
private fun memorySourceLabel(source: io.github.mangi.eta.data.model.MemorySource): String =
    stringResource(
        when (source) {
            io.github.mangi.eta.data.model.MemorySource.USER -> R.string.memory_source_user
            io.github.mangi.eta.data.model.MemorySource.IMPORT -> R.string.memory_source_import
            io.github.mangi.eta.data.model.MemorySource.MODEL -> R.string.memory_source_model
            io.github.mangi.eta.data.model.MemorySource.TOOL -> R.string.memory_source_tool
            io.github.mangi.eta.data.model.MemorySource.SELF -> R.string.memory_source_self
        },
    )

@Composable
private fun EventRow(event: PersonaEventEntity) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = timeLabel(event.createdAt),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(end = 14.dp),
            )
            Text(
                text = eventText(event),
                style = MiuixTheme.textStyles.body1,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 没有 reason 也能显示一句人话的事件类型。 */
private val labelledKinds = setOf(
    "interaction",
    "praised",
    "rebuked",
    "late_night",
    "long_session",
)

@Composable
private fun eventText(event: PersonaEventEntity): String = when (event.kind) {
    "chat.user" -> stringResource(R.string.persona_life_event_user, event.reason)
    "chat.assistant" -> stringResource(R.string.persona_life_event_self, event.reason)
    "outreach.delivered" -> stringResource(R.string.persona_life_event_outreach, event.reason)
    "interaction" -> stringResource(R.string.persona_diary_interaction)
    "praised" -> stringResource(R.string.persona_diary_praised)
    "rebuked" -> stringResource(R.string.persona_diary_rebuked, event.reason)
    "late_night" -> stringResource(R.string.persona_diary_late_night)
    "long_session" -> stringResource(R.string.persona_diary_long_session)
    else -> event.reason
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
            Text(text = card.traits.joinToString("、"), style = MiuixTheme.textStyles.body1)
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
private fun EmptyCard(text: String) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(18.dp),
        )
    }
}

/** 成长服务的撤销入口，界面只借它一个方法。 */
private object PersonaGrowthServiceFactory {
    suspend fun undo(context: android.content.Context, id: String) {
        val dao = PersonaDatabase.get(context).personaDao()
        val persona = PersonaRepository(dao)
        val config = io.github.mangi.eta.data.repository.RuntimeConfigRepository
            .currentRuntimeConfig() ?: return
        val client = io.github.mangi.eta.agent.persona.PersonaLifeClient(
            config,
            controller = io.github.mangi.eta.agent.runtime.AgentRunController(),
        )
        io.github.mangi.eta.data.repository.PersonaGrowthService(dao, persona, client).undo(id)
    }
}

private fun dayLabel(timestamp: Long): String =
    SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(timestamp))

private fun timeLabel(timestamp: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
