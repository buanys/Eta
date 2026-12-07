package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.persona.PersonaHints
import io.github.mangi.eta.agent.persona.PersonaLifeClient
import io.github.mangi.eta.agent.persona.PersonaOutreachGate
import io.github.mangi.eta.agent.persona.life.OutreachTask
import io.github.mangi.eta.agent.persona.life.PersonaLifeMath
import io.github.mangi.eta.data.db.PersonaDao
import java.util.Calendar

/**
 * 开口：她想起一件事，判一次时机，够格就说一句。
 *
 * 落盘顺序照 nook：先写 `planned`，发之前重查「这事还成立吗」，再 `delivering`，
 * 真正递出去之后才 `delivered`。进程中途被杀，重启时看到 `delivering` 就当已发过，
 * 不重发第二遍。
 */
internal class PersonaOutreachService(
    private val dao: PersonaDao,
    private val persona: PersonaRepository,
    private val client: PersonaLifeClient,
    private val deliver: (String) -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    data class Outcome(val spoke: Boolean, val text: String = "", val reason: String = "")

    suspend fun run(now: Long): Outcome {
        val life = persona.life()
        settle(life, now)
        val state = PersonaOutreachGate.State(
            sentToday = sentToday(life, now),
            quota = PersonaOutreachGate.quota(life.settings.outreach),
            lastSentAt = life.outreach.lastSentAt,
            unanswered = life.outreach.unanswered,
            lastUserAt = life.lastUserAt,
            lastWorkActivityAt = life.lastWorkActivityAt,
            minuteOfDay = minuteOfDay(now),
            sleepStart = life.settings.sleepStart,
            sleepEnd = life.settings.sleepEnd,
            respectWork = life.settings.respectWork,
        )
        PersonaOutreachGate.blockReason(state, now)?.let { return Outcome(false, reason = it) }

        val candidate = candidate(now) ?: return Outcome(false, reason = "没什么可说的")
        val mood = PersonaLifeMath.labelOf(persona.snapshot().valence)
        val reply = runCatching { client.outreach(candidate.brief, recentLine(), mood) }.getOrNull()
        if (reply == null || !reply.speak) {
            return Outcome(false, reason = "它不想说")
        }

        val id = "o-" + now.toString(16)
        var tasks = life.outreach.tasks + OutreachTask(
            id = id,
            kind = candidate.kind,
            ref = candidate.ref,
            brief = reply.text,
            status = "planned",
            createdAt = now,
            angle = reply.angle,
        )
        save(tasks)

        if (!stillValid(candidate)) {
            tasks = tasks.map { if (it.id == id) it.copy(status = "withdrawn", settledAt = now) else it }
            save(tasks)
            return Outcome(false, reason = "这事不成立了")
        }

        tasks = tasks.map { if (it.id == id) it.copy(status = "delivering") else it }
        save(tasks)
        runCatching { deliver(reply.text) }
        tasks = tasks.map {
            if (it.id == id) it.copy(status = "delivered", deliveredAt = now) else it
        }
        save(tasks) { life ->
            life.copy(
                outreach = life.outreach.copy(
                    lastSentAt = now,
                    sentDay = dayKey(now),
                    sentCount = life.outreach.sentCount + 1,
                ),
            )
        }
        persona.log("outreach.delivered", reply.text, sessionId = null)
        return Outcome(true, reply.text, reply.angle)
    }

    /** 上一句主动之后，对方回没回：回了清零，过了窗没回就记一次。 */
    private suspend fun settle(life: io.github.mangi.eta.agent.persona.life.PersonaLife, now: Long) {
        val last = life.outreach.lastSentAt
        if (last == 0L) return
        val replied = life.lastUserAt > last
        if (replied && life.outreach.unanswered != 0) {
            persona.updateLife { current, _ ->
                current.copy(outreach = current.outreach.copy(unanswered = 0))
            }
            return
        }
        if (!replied && now - last > UNANSWERED_WINDOW_MS / (life.outreach.unanswered + 1)) {
            persona.updateLife { current, _ ->
                current.copy(
                    outreach = current.outreach.copy(
                        unanswered = (current.outreach.unanswered + 1).coerceAtMost(5),
                    ),
                )
            }
        }
    }

    private data class Candidate(val kind: String, val ref: String, val brief: String, val score: Double)

    /** 候选按分数排：到期的事 > 快到的约定 > 读到的可分享 > 太久没见。 */
    private suspend fun candidate(now: Long): Candidate? {
        val items = mutableListOf<Candidate>()
        dao.openThreads("user").forEach { thread ->
            if (thread.nextCheckAt in 1..now) {
                items += Candidate(
                    kind = "thread",
                    ref = thread.id,
                    brief = "你说过「${thread.title}」${thread.stage.takeIf { it.isNotBlank() }?.let { "，现在：$it" } ?: ""}，早就想问后来怎么样了",
                    score = 1.2,
                )
            }
        }
        dao.readNotes(4).forEach { note ->
            if (note.share >= 0.6 && now - note.createdAt < 3L * 24 * 60 * 60 * 1000) {
                items += Candidate(
                    kind = "note",
                    ref = note.id,
                    brief = "你读过《${note.title}》：${note.feeling}",
                    score = note.share,
                )
            }
        }
        val life = persona.life()
        if (life.lastUserAt > 0 && now - life.lastUserAt > 20L * 60 * 60 * 1000) {
            items += Candidate("miss", "", "你们挺久没说话了", 0.7)
        }
        return items.maxByOrNull { it.score }
    }

    private suspend fun stillValid(candidate: Candidate): Boolean = when (candidate.kind) {
        "thread" -> dao.thread(candidate.ref)?.status == "open"
        "note" -> dao.notes(20).any { it.id == candidate.ref }
        else -> true
    }

    private fun recentLine(): String = ""

    private suspend fun save(
        tasks: List<OutreachTask>,
        transform: (io.github.mangi.eta.agent.persona.life.PersonaLife) -> io.github.mangi.eta.agent.persona.life.PersonaLife = { it },
    ) {
        val trimmed = tasks.takeLast(20)
        persona.updateLife { life, _ ->
            val next = transform(life)
            next.copy(outreach = next.outreach.copy(tasks = trimmed))
        }
    }

    private fun sentToday(life: io.github.mangi.eta.agent.persona.life.PersonaLife, now: Long): Int =
        if (life.outreach.sentDay == dayKey(now)) life.outreach.sentCount else 0

    private fun minuteOfDay(now: Long): Int {
        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        return calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
    }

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
        const val UNANSWERED_WINDOW_MS = 24L * 60 * 60 * 1000
    }
}
