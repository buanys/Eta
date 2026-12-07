package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.persona.PersonaDigest
import io.github.mangi.eta.agent.persona.PersonaHints
import io.github.mangi.eta.agent.persona.life.PersonaLifeMath
import io.github.mangi.eta.data.db.PersonaDao
import io.github.mangi.eta.data.db.PersonaThreadEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 把一次抽取的结果落库：开事 / 更新事 / 关事、心情与关系、下一轮的一句提醒。
 *
 * 记忆条目另行处理（走 `memory.db`），这里只管「一条命」里的东西。
 * 任何一步失败都吞掉：抽取是加分项，不能因为它中断正常回复。
 */
internal class PersonaDigestService(
    private val dao: PersonaDao,
    private val persona: PersonaRepository,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex = Mutex()

    suspend fun apply(
        ops: PersonaDigest.Ops,
        sessionId: String? = null,
        applyAffect: Boolean = true,
    ) {
        if (ops.isEmpty) return
        mutex.withLock {
            val now = clock()
            applyThreads(ops.threads, now)
            if (applyAffect) applyAppraisals(ops, sessionId, now)
            if (ops.reminder.isNotBlank()) {
                persona.updateLife(sessionId) { life, _ -> life.copy(reminder = ops.reminder) }
            }
        }
    }

    private suspend fun applyThreads(ops: List<PersonaDigest.ThreadOp>, now: Long) {
        if (ops.isEmpty()) return
        val open = dao.activeThreads(THREAD_LIMIT)
        for (op in ops) {
            when (op.op) {
                "open" -> {
                    val existing = open.firstOrNull { sameTitle(it.title, op.title) }
                    if (existing != null) {
                        dao.upsertThread(
                            existing.copy(
                                stage = op.stage.ifBlank { existing.stage },
                                nextCheckAt = now + op.checkInHours * HOUR,
                                updatedAt = now,
                            ),
                        )
                    } else {
                        if (open.size >= THREAD_LIMIT) continue
                        dao.upsertThread(
                            PersonaThreadEntity(
                                id = "th-" + stableId(op.title),
                                title = op.title,
                                stage = op.stage,
                                owner = op.owner,
                                nextCheckAt = if (op.owner == "self") 0 else now + op.checkInHours * HOUR,
                                createdAt = now,
                                updatedAt = now,
                            ),
                        )
                    }
                }
                "update" -> open.firstOrNull { sameTitle(it.title, op.title) }?.let { found ->
                    dao.upsertThread(
                        found.copy(
                            stage = op.stage.ifBlank { found.stage },
                            nextCheckAt = now + op.checkInHours * HOUR,
                            updatedAt = now,
                        ),
                    )
                }
                "close" -> open.firstOrNull { sameTitle(it.title, op.title) }?.let { found ->
                    dao.setThreadStatus(found.id, "done", now)
                }
            }
        }
    }

    private suspend fun applyAppraisals(ops: PersonaDigest.Ops, sessionId: String?, now: Long) {
        if (ops.appraisals.isEmpty()) return
        persona.updateLife(sessionId) { life, sink ->
            var mood = life.mood
            var mods = life.bond.mods
            for (appraisal in ops.appraisals) {
                val (nextMood, nextMods) = PersonaLifeMath.appraise(
                    mood = mood,
                    bond = life.bond,
                    kind = appraisal.kind,
                    intensity = appraisal.intensity,
                    reason = appraisal.reason,
                    now = now,
                    feeling = appraisal.feeling,
                    existingMods = mods,
                )
                mood = nextMood
                mods = nextMods
                sink.log(
                    kind = "affect",
                    dataJson = """{"kind":"${appraisal.kind}","intensity":${appraisal.intensity}}""",
                    reason = appraisal.reason,
                    sessionId = sessionId,
                )
            }
            val bond = PersonaLifeMath.settleStage(life.bond.copy(mods = mods), now)
            life.copy(mood = mood, bond = bond)
        }
    }

    /** 标题近似就算同一件事：「养猫」与「想养只猫」不该开两条。 */
    private fun sameTitle(left: String, right: String): Boolean = PersonaHints.similarTitle(left, right)

    private fun stableId(title: String): String {
        var hash = 0
        for (char in PersonaHints.normalizeTitle(title)) {
            hash = hash * 31 + char.code
        }
        return (hash.toLong() and 0xFFFFFFFFL).toString(16).padStart(8, '0')
    }

    private companion object {
        const val THREAD_LIMIT = 24
        const val HOUR = 3_600_000L
    }
}
