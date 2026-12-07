package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.persona.PersonaEventKind
import io.github.mangi.eta.agent.persona.PersonaAutonomy
import io.github.mangi.eta.agent.persona.PersonaExpressionBank
import io.github.mangi.eta.agent.persona.PersonaHints
import io.github.mangi.eta.agent.persona.PersonaSnapshot
import io.github.mangi.eta.agent.persona.PersonaStateMath
import io.github.mangi.eta.agent.persona.PersonaProfile
import io.github.mangi.eta.data.db.PersonaDao
import io.github.mangi.eta.data.db.PersonaEventEntity
import io.github.mangi.eta.data.db.PersonaExpressionEntity
import io.github.mangi.eta.data.db.PersonaProfileEntity
import io.github.mangi.eta.data.db.PersonaStateEntity

/**
 * 人格状态的读写入口。只在个人助理入口被调用，普通对话不读也不写。
 *
 * 每次读都先按时间衰减一遍再返回，避免「App 关着时状态不会老」这种假活。
 */
internal class PersonaRepository(
    private val dao: PersonaDao,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    suspend fun identityBlock(): String = PersonaProfile.render(profileJson())

    /** 当前人格卡原文；没有或损坏时写入默认卡再返回。 */
    suspend fun profileJson(): String {
        val stored = dao.profile()
        if (stored != null && PersonaProfile.isValid(stored.json)) return stored.json
        val seed = PersonaProfile.DEFAULT_JSON
        dao.upsertProfile(PersonaProfileEntity(json = seed, updatedAt = clock()))
        return seed
    }

    suspend fun updateProfile(json: String) {
        dao.upsertProfile(
            PersonaProfileEntity(json = json, updatedAt = clock()),
        )
    }

    suspend fun expressions(scope: String = PERSONA_SCOPE): List<PersonaExpressionEntity> =
        dao.expressions(scope)

    suspend fun deleteExpression(id: Long) = dao.deleteExpression(id)

    /** 学一批表达；已存在的按命中加权重，新的按初始权重入库。 */
    suspend fun learnExpressions(texts: List<String>, scope: String, now: Long) {
        val existing = dao.expressions(scope).associateBy { it.text }
        texts.distinct().forEach { text ->
            val found = existing[text]
            if (found == null) {
                dao.insertExpression(
                    PersonaExpressionEntity(
                        text = text,
                        kind = "assistant",
                        scope = scope,
                        weight = PersonaExpressionBank.INITIAL_WEIGHT,
                        createdAt = now,
                    ),
                )
            } else {
                dao.touchExpression(found.id, PersonaExpressionBank.hit(found.weight), now)
            }
        }
    }

    /** 按「权重 × 时间衰减」采样一条，命中即加权重。 */
    suspend fun sampleExpression(scope: String, now: Long): String? {
        val candidates = dao.expressions(scope).map {
            PersonaExpressionBank.Candidate(it.id, it.text, it.weight, it.lastHitAt)
        }
        val picked = PersonaExpressionBank.pick(candidates, now) ?: return null
        dao.touchExpression(picked.id, PersonaExpressionBank.hit(picked.weight), now)
        return picked.text
    }

    suspend fun pruneExpressions(now: Long): Int {
        val doomed = dao.expressions(PERSONA_SCOPE)
            .filter { PersonaExpressionBank.shouldPrune(it.weight, it.lastHitAt, now) }
        doomed.forEach { dao.deleteExpression(it.id) }
        dao.pruneEvents(EVENT_KEEP)
        return doomed.size
    }

    suspend fun current(): PersonaSnapshot {
        val stored = dao.state() ?: return PersonaStateMath.baseline()
        val snapshot = PersonaSnapshot(
            valence = stored.valence,
            arousal = stored.arousal,
            energy = stored.energy,
            trust = stored.trust,
            familiarity = stored.familiarity,
            lastReason = stored.lastReason,
            lastEventAt = stored.lastEventAt,
        )
        val decayed = PersonaStateMath.decay(snapshot, clock())
        if (decayed != snapshot) persist(decayed)
        return decayed
    }

    suspend fun record(kind: PersonaEventKind, reason: String): PersonaSnapshot {
        val now = clock()
        var next = PersonaStateMath.apply(current(), kind, reason, now)
        if (kind == PersonaEventKind.INTERACTION) {
            // 熟悉度只随轮次增长，不随情绪波动。
            next = next.copy(familiarity = PersonaStateMath.familiarityFor(dao.interactionCount() + 1)).clamped()
        }
        persist(next)
        dao.insertEvent(
            PersonaEventEntity(
                kind = kind.name.lowercase(),
                deltaJson = """{"valence":${next.valence},"arousal":${next.arousal},"energy":${next.energy},"trust":${next.trust}}""",
                reason = reason,
                createdAt = now,
            ),
        )
        dao.pruneEvents(EVENT_KEEP)
        return next
    }

    private suspend fun persist(snapshot: PersonaSnapshot) {
        // 自主轴的记账字段不参与状态演化，写状态时原样带过去，别被默认值抹掉。
        val prev = dao.state()
        dao.upsertState(
            PersonaStateEntity(
                valence = snapshot.valence,
                arousal = snapshot.arousal,
                energy = snapshot.energy,
                trust = snapshot.trust,
                familiarity = snapshot.familiarity,
                lastReason = snapshot.lastReason,
                lastEventAt = snapshot.lastEventAt,
                updatedAt = clock(),
                proactiveAt = prev?.proactiveAt ?: 0L,
                ignoredStreak = prev?.ignoredStreak ?: 0,
                cooldownUntil = prev?.cooldownUntil ?: 0L,
                proactiveCount = prev?.proactiveCount ?: 0,
            ),
        )
    }

    /**
     * 决定这轮要不要顺带开口，并把上一轮的开口结掉。
     *
     * 只有开口时才写记账；沉默是默认，不产生写入。失败一律当作沉默——
     * 主动是加分项，不该因为算不出来就打断正常回复。
     */
    suspend fun autonomy(prompt: String, snapshot: PersonaSnapshot, now: Long): PersonaAutonomy.Action {
        val row = dao.state() ?: return PersonaAutonomy.Action.SILENT
        val loaded = row.bookkeeping()
        var book = PersonaAutonomy.settle(loaded, PersonaHints.isDismissive(prompt), now)
        val want = PersonaAutonomy.want(
            relevance = PersonaHints.relevanceOf(prompt),
            relation = snapshot.trust,
            pressure = 0.0,
        )
        val action = PersonaAutonomy.decide(book, want, now)
        if (action != PersonaAutonomy.Action.SILENT) book = PersonaAutonomy.markSpoke(book, now)
        if (book != loaded) dao.upsertState(row.copy(bookkeeping = book))
        return action
    }

    /** 监控台只读预览：按闲聊基准算它此刻想不想开口，不记账。 */
    suspend fun autonomyPreview(snapshot: PersonaSnapshot, now: Long): PersonaAutonomy.Action {
        val book = dao.state()?.bookkeeping() ?: PersonaAutonomy.Bookkeeping()
        val want = PersonaAutonomy.want(
            relevance = 0.6,
            relation = snapshot.trust,
            pressure = 0.0,
        )
        return PersonaAutonomy.decide(book, want, now)
    }

    private fun PersonaStateEntity.bookkeeping() = PersonaAutonomy.Bookkeeping(
        proactiveAt = proactiveAt,
        ignoredStreak = ignoredStreak,
        cooldownUntil = cooldownUntil,
        proactiveCount = proactiveCount,
    )

    private fun PersonaStateEntity.copy(bookkeeping: PersonaAutonomy.Bookkeeping) = copy(
        proactiveAt = bookkeeping.proactiveAt,
        ignoredStreak = bookkeeping.ignoredStreak,
        cooldownUntil = bookkeeping.cooldownUntil,
        proactiveCount = bookkeeping.proactiveCount,
    )

    private companion object {
        const val EVENT_KEEP = 200
        const val PERSONA_SCOPE = "assistant"
    }
}
