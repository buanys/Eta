package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.persona.PersonaAutonomy
import io.github.mangi.eta.agent.persona.PersonaEventKind
import io.github.mangi.eta.agent.persona.PersonaExpressionBank
import io.github.mangi.eta.agent.persona.PersonaExpressionMath
import io.github.mangi.eta.agent.persona.PersonaHints
import io.github.mangi.eta.agent.persona.PersonaProfile
import io.github.mangi.eta.agent.persona.PersonaSnapshot
import io.github.mangi.eta.agent.persona.life.PersonaLife
import io.github.mangi.eta.agent.persona.life.PersonaLifeMath
import io.github.mangi.eta.data.db.PersonaDao
import io.github.mangi.eta.data.db.PersonaExpressionEntity
import io.github.mangi.eta.data.db.PersonaProfileEntity
import java.util.Calendar

/**
 * 人格的读写入口。只在个人助理入口被调用，普通对话不读也不写。
 *
 * 「此刻」全部从 [PersonaLifeStore] 里那一份状态来，读的时候按时间衰减一遍再返回，
 * 避免「App 关着时状态不会老」这种假活。事件流是历史，只追加。
 */
internal class PersonaRepository(
    private val dao: PersonaDao,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val store = PersonaLifeStore(dao, clock)

    // ---- 一条命 ----

    suspend fun life(): PersonaLife = store.read()

    suspend fun updateLife(
        sessionId: String? = null,
        block: (PersonaLife, PersonaLifeStore.Sink) -> PersonaLife,
    ): PersonaLife = store.update(sessionId, block)

    /** 只读视图：把「此刻」算出来，不写库。 */
    suspend fun snapshot(): PersonaSnapshot = toSnapshot(store.read())

    // ---- 人格卡（身份层，只读，改要显式操作） ----

    suspend fun identityBlock(): String = PersonaProfile.render(profileJson())

    /** 当前人格卡原文；没有、损坏或缺字段时补齐后写回。 */
    suspend fun profileJson(): String {
        val stored = dao.profile()?.json
        if (stored != null && PersonaProfile.isValid(stored)) {
            // 老卡只写了性格和底线，把缺的那几段用默认补上，不覆盖用户改过的内容。
            val upgraded = PersonaProfile.upgrade(stored)
            if (upgraded != null) {
                dao.upsertProfile(PersonaProfileEntity(json = upgraded, updatedAt = clock()))
                return upgraded
            }
            return stored
        }
        val seed = PersonaProfile.DEFAULT_JSON
        dao.upsertProfile(PersonaProfileEntity(json = seed, updatedAt = clock()))
        return seed
    }

    suspend fun updateProfile(json: String) {
        dao.upsertProfile(PersonaProfileEntity(json = json, updatedAt = clock()))
    }

    // ---- 表达库 ----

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
        val intimacy = store.read().bond.intimacy
        val candidates = dao.expressions(scope)
            .filter { PersonaExpressionMath.catchphraseReady(it.weight, intimacy) }
            .map {
                PersonaExpressionBank.Candidate(it.id, it.text, it.weight, it.lastHitAt)
            }
        val picked = PersonaExpressionBank.pick(candidates, now) ?: return null
        val next = PersonaExpressionMath.used(picked.weight, reaction = 0)
        dao.touchExpression(picked.id, next, now)
        return picked.text
    }

    suspend fun pruneExpressions(now: Long): Int {
        val doomed = dao.expressions(PERSONA_SCOPE)
            .filter { PersonaExpressionBank.shouldPrune(it.weight, it.lastHitAt, now) }
        doomed.forEach { dao.deleteExpression(it.id) }
        // 事件是历史，只裁很老的，不做「最近 200 条」那种截断。
        dao.pruneEventsBefore(now - EVENT_RETENTION_MS)
        return doomed.size
    }

    // ---- 表达 ----

    /**
     * 这一轮用哪种回法：情境先过滤（危机/请求/开放），再按学到的偏好采样。
     * 结果记在 life 里，等下一轮抽取拿到对方的反应时回填。
     */
    suspend fun pickStrategy(prompt: String): PersonaExpressionMath.Strategy {
        val life = store.read()
        val situation = PersonaExpressionMath.situation(prompt)
        val allowed = PersonaExpressionMath.allowed(situation)
        val picked = PersonaExpressionMath.pick(
            prefs = life.expression.prefs,
            allowed = allowed,
            next = { random.nextDouble() },
        )
        store.update { current, _ ->
            current.copy(expression = current.expression.copy(lastStrategy = picked.wire))
        }
        return picked
    }

    /** 对方的反应回填到上一轮用过的那一种上。 */
    suspend fun learnReaction(reaction: Int) {
        if (reaction == 0) return
        store.update { life, _ ->
            val strategy = PersonaExpressionMath.Strategy.of(life.expression.lastStrategy) ?: return@update life
            life.copy(
                expression = life.expression.copy(
                    prefs = PersonaExpressionMath.learn(life.expression.prefs, strategy, reaction),
                    lastStrategy = "",
                ),
            )
        }
    }

    private val random = kotlin.random.Random.Default

    // ---- 状态与事件 ----

    /** 只记一条事件：日记卡片要靠它还原「今天说了什么」。 */
    suspend fun log(kind: String, reason: String, sessionId: String? = null) {
        if (reason.isBlank()) return
        store.update(sessionId) { life, sink ->
            sink.log(kind = kind, reason = reason, sessionId = sessionId)
            life
        }
    }

    suspend fun current(): PersonaSnapshot = snapshot()

    /**
     * 记一轮对话带来的变化，并写一条事件。
     *
     * 心情按九类评估表走；关系项带自己的天数，之后自己淡出；
     * 亲密度一天只加 1 点，聊得再密也不会一天变成知己。
     */
    suspend fun record(kind: PersonaEventKind, reason: String, sessionId: String? = null): PersonaSnapshot {
        val now = clock()
        val life = store.update(sessionId) { current, sink ->
            var next = when (kind) {
                PersonaEventKind.PRAISED -> appraise(current, "praise", 0.8, reason, now)
                PersonaEventKind.REBUKED -> appraise(current, "insult", 0.7, reason, now)
                PersonaEventKind.LATE_NIGHT -> current.copy(
                    mood = current.mood.copy(
                        energy = (current.mood.energy - 0.1).coerceAtLeast(0.0),
                        reason = "凌晨还在聊",
                        at = now,
                    ),
                )
                PersonaEventKind.LONG_SESSION -> current.copy(
                    mood = current.mood.copy(
                        energy = (current.mood.energy - 0.15).coerceAtLeast(0.0),
                        reason = "聊了太久",
                        at = now,
                    ),
                )
                PersonaEventKind.INTERACTION -> current
            }
            val day = dayKey(now)
            val firstTalkToday = next.lastTalkDay != day
            next = next.copy(
                lastUserAt = now,
                lastTalkDay = day,
                bond = if (firstTalkToday) {
                    next.bond.copy(intimacy = next.bond.intimacy + 1.0)
                } else {
                    next.bond
                },
            )
            next = next.copy(bond = PersonaLifeMath.settleStage(next.bond, now))
            sink.log(
                kind = kind.name.lowercase(),
                dataJson = """{"valence":${next.mood.valence},"arousal":${next.mood.arousal},"energy":${next.mood.energy}}""",
                reason = reason,
                sessionId = sessionId,
            )
            next
        }
        return toSnapshot(life)
    }

    /**
     * 决定这轮要不要顺带开口，并把上一轮的开口结掉。
     *
     * 只有开口时才写记账；沉默是默认，不产生写入。失败一律当作沉默——
     * 主动是加分项，不该因为算不出来就打断正常回复。
     */
    suspend fun autonomy(prompt: String, snapshot: PersonaSnapshot, now: Long): PersonaAutonomy.Action {
        val life = store.read()
        val loaded = life.bookkeeping()
        var book = PersonaAutonomy.settle(loaded, PersonaHints.isDismissive(prompt), now)
        val want = PersonaAutonomy.want(
            relevance = PersonaHints.relevanceOf(prompt),
            relation = snapshot.trust,
            pressure = 0.0,
        )
        val action = PersonaAutonomy.decide(book, want, now)
        if (action != PersonaAutonomy.Action.SILENT) book = PersonaAutonomy.markSpoke(book, now)
        if (book != loaded) {
            store.update { current, _ ->
                current.copy(outreach = current.outreach.copy(lastSentAt = book.proactiveAt))
            }
        }
        return action
    }

    /** 只读预览：按闲聊基准算它此刻想不想开口，不记账。 */
    suspend fun autonomyPreview(snapshot: PersonaSnapshot, now: Long): PersonaAutonomy.Action {
        val book = store.read().bookkeeping()
        val want = PersonaAutonomy.want(relevance = 0.6, relation = snapshot.trust, pressure = 0.0)
        return PersonaAutonomy.decide(book, want, now)
    }

    private fun PersonaLife.bookkeeping() = PersonaAutonomy.Bookkeeping(
        proactiveAt = outreach.lastSentAt,
        ignoredStreak = outreach.unanswered,
        cooldownUntil = 0,
        proactiveCount = outreach.sentCount,
    )

    /** 应用一次评估：心情与关系项一起算，纯函数在 [PersonaLifeMath]。 */
    private fun appraise(life: PersonaLife, kind: String, intensity: Double, reason: String, now: Long): PersonaLife {
        val (mood, mods) = PersonaLifeMath.appraise(
            mood = life.mood,
            bond = life.bond,
            kind = kind,
            intensity = intensity,
            reason = reason,
            now = now,
            existingMods = life.bond.mods,
        )
        return life.copy(mood = mood, bond = life.bond.copy(mods = mods))
    }

    private fun toSnapshot(life: PersonaLife): PersonaSnapshot {
        val now = clock()
        val mood = PersonaLifeMath.moodNow(life.mood, PersonaLifeMath.DEFAULT_N, now)
        val bond = PersonaLifeMath.bondNow(life.bond, now)
        return PersonaSnapshot(
            valence = mood.valence,
            arousal = mood.arousal,
            energy = mood.energy,
            trust = bond.closeness,
            familiarity = (life.bond.intimacy / 100.0).coerceIn(0.0, 1.0),
            lastReason = mood.reason,
            lastEventAt = mood.at,
        ).clamped()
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
        const val PERSONA_SCOPE = "assistant"
        /** 事件保留 180 天：够复盘一整季，又不至于无限长。 */
        const val EVENT_RETENTION_MS = 180L * 24 * 60 * 60 * 1000
    }
}
