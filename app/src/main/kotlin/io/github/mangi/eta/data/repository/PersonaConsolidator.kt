package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.persona.PersonaLifeClient
import io.github.mangi.eta.agent.persona.life.PersonaLifeMath
import io.github.mangi.eta.data.db.PersonaDao
import io.github.mangi.eta.data.db.PersonaDayEntity
import java.util.Calendar

/**
 * 每晚整理：把过去一天的原始事件过一遍，写成一张日记卡片，顺便收拾屋子。
 *
 * 卡片是「她记得这一天」的唯一凭据；没有它，生活区首页就只能显示参数，
 * 而参数永远不像日子。
 */
internal class PersonaConsolidator(
    private val dao: PersonaDao,
    private val persona: PersonaRepository,
    private val client: PersonaLifeClient,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    suspend fun due(now: Long): Boolean {
        val life = persona.life()
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        // 当晚 21 点后，如果今天还没有卡片，就先写一张；否则按 20 小时一次。
        val missingToday = hour >= 21 && dao.day(dayKey(now)) == null &&
            now - life.schedule.consolidate > 60L * 60 * 1000
        return missingToday || now - life.schedule.consolidate >= INTERVAL_MS
    }

    suspend fun run(now: Long): Boolean {
        val day = dayKey(now)
        if (dao.day(day) != null) {
            persona.updateLife { life, _ -> life.copy(schedule = life.schedule.copy(consolidate = now)) }
            return false
        }
        val since = now - LOOKBACK_MS
        val events = dao.eventsSince(since)
            .filter { it.kind in interesting }
            .mapNotNull { line(it.kind, it.reason) }
        val threads = dao.activeThreads(6).map {
            if (it.stage.isBlank()) it.title else "${it.title}：${it.stage}"
        }
        val mood = PersonaLifeMath.labelOf(persona.snapshot().valence)
        val card = runCatching { client.dayCard(events, threads, mood) }.getOrNull()
        if (card != null) {
            dao.upsertDay(
                PersonaDayEntity(
                    day = day,
                    title = card.title,
                    summary = card.summary,
                    feeling = card.feeling,
                    momentsJson = card.moments.joinToString(",", "[", "]") { "\"${it.replace("\"", "'")}\"" },
                    createdAt = now,
                ),
            )
        }
        closeStaleThreads(now)
        dao.scaleExpressionWeights(io.github.mangi.eta.agent.persona.PersonaExpressionMath.CATCHPHRASE_DECAY)
        persona.updateLife { life, _ -> life.copy(schedule = life.schedule.copy(consolidate = now)) }
        return card != null
    }

    /** 21 天没动的事自动关掉——她不该永远惦记一件早就过去的事。 */
    private suspend fun closeStaleThreads(now: Long) {
        dao.activeThreads(THREAD_SCAN).forEach { thread ->
            if (now - thread.updatedAt > STALE_MS) dao.setThreadStatus(thread.id, "dropped", now)
        }
    }

    private fun line(kind: String, reason: String): String? = when (kind) {
        "chat.user" -> "TA 说了：${reason.take(40)}".takeIf { reason.isNotBlank() }
        "chat.assistant" -> "我说：${reason.take(40)}".takeIf { reason.isNotBlank() }
        "affect" -> reason.take(40).takeIf { it.isNotBlank() }?.let { "心里：$it" }
        "explore.read" -> "读了：${reason.take(40)}".takeIf { reason.isNotBlank() }
        "outreach.delivered" -> "我找 TA：${reason.take(40)}".takeIf { reason.isNotBlank() }
        "interaction" -> "聊了一句"
        "praised" -> "被夸了一句"
        "rebuked" -> if (reason.isBlank()) "被怼了一句" else "被怼：${reason.take(40)}"
        "late_night" -> "凌晨还在聊"
        "long_session" -> "聊了太久"
        else -> null
    }

    private val interesting = setOf(
        "chat.user",
        "chat.assistant",
        "affect",
        "explore.read",
        "outreach.delivered",
        "interaction",
        "praised",
        "rebuked",
        "late_night",
        "long_session",
    )

    private fun dayKey(now: Long): String {
        val calendar = Calendar.getInstance().apply {
            timeInMillis = now
            if (get(Calendar.HOUR_OF_DAY) < 5) add(Calendar.DAY_OF_YEAR, -1)
        }
        return "%04d-%02d-%02d".format(
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH) + 1,
            calendar.get(Calendar.DAY_OF_MONTH),
        )
    }

    private companion object {
        const val INTERVAL_MS = 20L * 60 * 60 * 1000
        const val LOOKBACK_MS = 26L * 60 * 60 * 1000
        const val STALE_MS = 21L * 24 * 60 * 60 * 1000
        const val THREAD_SCAN = 48
    }
}
