package io.github.mangi.eta.ui.screens.persona

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
    var draft by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    LaunchedEffect(generation) {
        // 打开生活区顺手敲一下：不用等下一拍才看到变化（tick 自己有预算与间隔）。
        if (generation == 0) io.github.mangi.eta.agent.persona.PersonaWatchdog.tickNow(context)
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
        item { PersonaHero(life, notes.firstOrNull()) }
        item { LifeTabs(tab) { tab = it } }

        when (tab) {
            0 -> {
                item { TodayCard(day) }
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
                    val rows = notes.chunked(2)
                    rows.forEach { pair ->
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                pair.forEach { note ->
                                    NoteCard(note, Modifier.weight(1f))
                                }
                                if (pair.size == 1) Box(Modifier.weight(1f))
                            }
                        }
                    }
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
                        draft = draft,
                        onDraft = { key, value -> draft = draft + (key to value) },
                        onEdit = {
                            draft = mapOf(
                                "name" to card.name,
                                "origin" to card.origin,
                                "traits" to card.traits.joinToString("、"),
                                "voice" to card.voice,
                                "likes" to card.likes.joinToString("、"),
                                "dislikes" to card.dislikes.joinToString("、"),
                                "topics" to card.topics.joinToString("、"),
                                "habits" to card.habits.joinToString("、"),
                                "address" to card.address,
                                "praise" to card.scenes["praise"].orEmpty(),
                                "rebuke" to card.scenes["rebuke"].orEmpty(),
                                "late_night" to card.scenes["late_night"].orEmpty(),
                                "busy" to card.scenes["busy"].orEmpty(),
                                "boundaries" to card.boundaries.joinToString("\n"),
                            )
                            editing = true
                        },
                        onCancel = { editing = false },
                        onSave = {
                            fun items(key: String): List<String> = draft[key].orEmpty()
                                .split("、", "，", ",", "；", ";")
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                            val traits = items("traits")
                            val boundaries = draft["boundaries"].orEmpty().lines()
                                .map { it.trim() }.filter { it.isNotEmpty() }
                            if (traits.isNotEmpty()) {
                                val scenes = listOf("praise", "rebuke", "late_night", "busy")
                                    .mapNotNull { key ->
                                        draft[key]?.trim()?.takeIf { it.isNotEmpty() }?.let { key to it }
                                    }
                                    .toMap()
                                val json = PersonaProfile.encode(
                                    traits = traits,
                                    voice = draft["voice"].orEmpty().trim(),
                                    boundaries = boundaries,
                                    traits5 = card.traits5,
                                    name = draft["name"].orEmpty().trim(),
                                    origin = draft["origin"].orEmpty().trim(),
                                    likes = items("likes"),
                                    dislikes = items("dislikes"),
                                    topics = items("topics"),
                                    habits = items("habits"),
                                    scenes = scenes,
                                    address = draft["address"].orEmpty().trim(),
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
        Column(
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (day == null) {
                Text(
                    text = stringResource(R.string.persona_life_today_empty),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                return@Column
            }
            Text(
                text = day.title,
                style = MiuixTheme.textStyles.title2,
            )
            Text(
                text = "“",
                style = MiuixTheme.textStyles.title1,
                color = MiuixTheme.colorScheme.primary.copy(alpha = 0.4f),
            )
            Text(
                text = day.summary,
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = day.feeling,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.primary,
                )
                Text(
                    text = day.day,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

/** 这一刻在干嘛：一句话，不用彩色点。 */
@Composable
private fun sceneText(life: PersonaLife, latestNote: PersonaNoteEntity?): String {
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
    return when {
        asleep -> stringResource(R.string.persona_scene_sleeping)
        reading -> stringResource(R.string.persona_scene_reading, latestNote!!.title)
        missing -> stringResource(R.string.persona_scene_missing)
        else -> stringResource(R.string.persona_scene_idle)
    }
}

/**
 * 「她」在顶部：情绪词、此刻在干嘛、相处了几天，右边一个头像位。
 *
 * 背景是一条会随心情偏暖或偏冷的渐变——这是整页唯一用颜色表达状态的地方，
 * 因为它表达的是"氛围"，不是参数。
 */
@Composable
private fun PersonaHero(life: PersonaLife, latestNote: PersonaNoteEntity?) {
    val now = System.currentTimeMillis()
    val mood = PersonaLifeMath.moodNow(life.mood, PersonaLifeMath.DEFAULT_N, now)
    val warm = mood.valence >= 0
    val tint = if (warm) Color(0x33FFB48A) else Color(0x334C7CFF)
    val days = if (life.firstSeenAt > 0) {
        ((now - life.firstSeenAt) / 86_400_000L).coerceAtLeast(0L) + 1
    } else {
        1L
    }
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(tint, Color.Transparent))),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(text = mood.label, style = MiuixTheme.textStyles.title2)
                    Text(
                        text = sceneText(life, latestNote),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Text(
                        text = stringResource(R.string.persona_life_days, days.toInt()),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                PersonaAvatar(MiuixTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun BondCard(life: PersonaLife) {
    val now = System.currentTimeMillis()
    val bond = PersonaLifeMath.bondNow(life.bond, now)
    val stages = PersonaLifeMath.stageNames(lover = false)
    val stage = stages[life.bond.stage.coerceIn(0, stages.lastIndex)]
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BondRing(closeness = bond.closeness, grudge = bond.grudge)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    changes.take(3).forEach { change ->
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
}

/**
 * 极简的一条鱼：椭圆身子、三角尾巴、一个圆点眼睛，慢慢上下浮。
 *
 * 没有美术资源也能给一个"她在那儿"的锚点——比一个「鱼」字强，
 * 又不用引入插画体系。
 */
@Composable
private fun PersonaAvatar(accent: Color) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "fish")
    val float by transition.animateFloat(
        initialValue = -2.5f,
        targetValue = 2.5f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(
                durationMillis = 2600,
                easing = androidx.compose.animation.core.FastOutSlowInEasing,
            ),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
        ),
        label = "float",
    )
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .size(44.dp)
                .offset(y = float.dp),
        ) {
            val w = size.width
            val h = size.height
            val bodyLeft = w * 0.12f
            val bodyTop = h * 0.3f
            val bodyW = w * 0.6f
            val bodyH = h * 0.4f
            drawOval(
                color = accent.copy(alpha = 0.85f),
                topLeft = Offset(bodyLeft, bodyTop),
                size = Size(bodyW, bodyH),
            )
            val tail = androidx.compose.ui.graphics.Path().apply {
                moveTo(bodyLeft + bodyW * 0.96f, bodyTop + bodyH * 0.5f)
                lineTo(w * 0.94f, bodyTop - bodyH * 0.12f)
                lineTo(w * 0.94f, bodyTop + bodyH * 1.12f)
                close()
            }
            drawPath(tail, accent.copy(alpha = 0.6f))
            drawCircle(
                color = Color.White.copy(alpha = 0.9f),
                radius = bodyH * 0.12f,
                center = Offset(bodyLeft + bodyW * 0.26f, bodyTop + bodyH * 0.38f),
            )
            drawCircle(
                color = accent,
                radius = bodyH * 0.06f,
                center = Offset(bodyLeft + bodyW * 0.27f, bodyTop + bodyH * 0.38f),
            )
        }
    }
}

/** 一圈弧：暖色是亲近，暗色是心结。没有数字，只有形状。 */
@Composable
private fun BondRing(closeness: Double, grudge: Double) {
    val track = MiuixTheme.colorScheme.onSurfaceVariantActions.copy(alpha = 0.18f)
    val warm = MiuixTheme.colorScheme.primary
    val cold = MiuixTheme.colorScheme.error
    Canvas(modifier = Modifier.size(76.dp)) {
        val stroke = size.minDimension * 0.12f
        val inset = stroke / 2
        val arcSize = Size(size.width - stroke, size.height - stroke)
        drawArc(
            color = track,
            startAngle = 135f,
            sweepAngle = 270f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawArc(
            color = warm,
            startAngle = 135f,
            sweepAngle = 270f * closeness.coerceIn(0.0, 1.0).toFloat(),
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        if (grudge > 0.02) {
            drawArc(
                color = cold.copy(alpha = 0.75f),
                startAngle = 135f,
                sweepAngle = -270f * grudge.coerceIn(0.0, 1.0).toFloat(),
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke * 0.55f, cap = StrokeCap.Round),
            )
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
private fun NoteCard(note: PersonaNoteEntity, modifier: Modifier = Modifier) {
    // 每条用域名散出一个颜色条：一眼能看出"这是另一篇"，又不用真的放封面图。
    val hues = listOf(0xFFE8A36B, 0xFF6B9BE8, 0xFF8ECF9A, 0xFFC98BE0, 0xFFE0C46B)
    val accent = Color(hues[(note.topic.hashCode() and 0x7FFFFFFF) % hues.size])
    Card(modifier = modifier) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .size(width = 22.dp, height = 3.dp)
                    .background(accent, CircleShape),
            )
            Column(
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(text = note.title, style = MiuixTheme.textStyles.body1)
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
}

@Composable
private fun MemoryRow(entry: MemoryEntry, onForget: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = entry.content, style = MiuixTheme.textStyles.body1)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(
                        text = memorySourceLabel(entry.source),
                        color = when (entry.source) {
                            io.github.mangi.eta.data.model.MemorySource.USER -> MiuixTheme.colorScheme.primary
                            io.github.mangi.eta.data.model.MemorySource.SELF -> Color(0xFF8ECF9A)
                            io.github.mangi.eta.data.model.MemorySource.MODEL -> Color(0xFFE8A36B)
                            else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                        },
                    )
                    Pill(text = entry.kind.wire, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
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
private fun Pill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(text = text, style = MiuixTheme.textStyles.footnote1, color = color)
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
    draft: Map<String, String>,
    onDraft: (String, String) -> Unit,
    onEdit: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    if (editing) {
        Column(modifier = Modifier.fillMaxWidth()) {
            EditField(R.string.persona_card_name, "name", draft, onDraft)
            EditField(R.string.persona_card_origin, "origin", draft, onDraft)
            EditField(R.string.persona_card_traits_label, "traits", draft, onDraft)
            EditField(R.string.persona_card_voice_label_plain, "voice", draft, onDraft)
            EditField(R.string.persona_card_likes, "likes", draft, onDraft)
            EditField(R.string.persona_card_dislikes, "dislikes", draft, onDraft)
            EditField(R.string.persona_card_topics, "topics", draft, onDraft)
            EditField(R.string.persona_card_habits, "habits", draft, onDraft)
            EditField(R.string.persona_card_address, "address", draft, onDraft)
            EditField(R.string.persona_card_scene_praise, "praise", draft, onDraft)
            EditField(R.string.persona_card_scene_rebuke, "rebuke", draft, onDraft)
            EditField(R.string.persona_card_scene_night, "late_night", draft, onDraft)
            EditField(R.string.persona_card_scene_busy, "busy", draft, onDraft)
            EditField(R.string.persona_card_boundaries_label, "boundaries", draft, onDraft, minLines = 4)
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
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (card.name.isNotBlank()) {
                Text(text = card.name, style = MiuixTheme.textStyles.title3)
            }
            if (card.origin.isNotBlank()) {
                Text(
                    text = card.origin,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            CardLines(stringResource(R.string.persona_card_traits_plain), card.traits.joinToString("、"))
            CardLines(stringResource(R.string.persona_card_voice_label_plain), card.voice)
            CardLines(stringResource(R.string.persona_card_likes), card.likes.joinToString("、"))
            CardLines(stringResource(R.string.persona_card_dislikes), card.dislikes.joinToString("、"))
            CardLines(stringResource(R.string.persona_card_topics), card.topics.joinToString("、"))
            CardLines(stringResource(R.string.persona_card_habits), card.habits.joinToString("、"))
            if (card.address.isNotBlank()) {
                CardLines(stringResource(R.string.persona_card_address), card.address)
            }
            val sceneLabels = listOf(
                "praise" to R.string.persona_card_scene_praise,
                "rebuke" to R.string.persona_card_scene_rebuke,
                "late_night" to R.string.persona_card_scene_night,
                "busy" to R.string.persona_card_scene_busy,
            )
            sceneLabels.forEach { (key, label) ->
                card.scenes[key]?.takeIf { it.isNotBlank() }?.let { value ->
                    CardLines(stringResource(label), value)
                }
            }
            CardLines(
                stringResource(R.string.persona_card_boundaries_plain),
                card.boundaries.joinToString("\n"),
            )
            Text(
                text = stringResource(R.string.action_edit),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.primary,
                modifier = Modifier.clickable { onEdit() }.padding(vertical = 4.dp),
            )
        }
    }
}

/** 卡里的一段：小标题 + 一行内容。 */
@Composable
private fun CardLines(label: String, value: String) {
    if (value.isBlank()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(text = value, style = MiuixTheme.textStyles.body2)
    }
}

/** 编辑态的一个字段：label 即提示，值放在 draft 里。 */
@Composable
private fun EditField(
    labelRes: Int,
    key: String,
    draft: Map<String, String>,
    onDraft: (String, String) -> Unit,
    minLines: Int = 1,
) {
    CharacterTextField(
        label = stringResource(labelRes),
        value = draft[key].orEmpty(),
        onChange = { onDraft(key, it) },
        enabled = true,
        minLines = minLines,
    )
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
