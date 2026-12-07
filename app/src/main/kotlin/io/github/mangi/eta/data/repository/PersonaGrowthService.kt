package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.persona.PersonaGrowthMath
import io.github.mangi.eta.agent.persona.PersonaHints
import io.github.mangi.eta.agent.persona.PersonaLifeClient
import io.github.mangi.eta.agent.persona.PersonaProfile
import io.github.mangi.eta.data.db.PersonaDao
import io.github.mangi.eta.data.db.PersonaGrowthEntity

/**
 * 每周成长：把这一周的日子交给模型，看哪几个维度该动一点点、卡里该多出什么。
 *
 * 三条纪律：每步有原因、幅度有上限、能撤销。撤销只打标记，不删记录——
 * 「她为什么变成现在这样」要能一路查回去。
 */
internal class PersonaGrowthService(
    private val dao: PersonaDao,
    private val persona: PersonaRepository,
    private val client: PersonaLifeClient,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    suspend fun due(now: Long): Boolean {
        val life = persona.life()
        if (life.schedule.growth == 0L) return true
        return now - life.schedule.growth >= INTERVAL_MS
    }

    suspend fun run(now: Long): Int {
        val cards = dao.days(7)
        if (cards.isEmpty()) {
            stamp(now)
            return 0
        }
        val outcome = runCatching {
            client.growth(
                days = cards.map { "${it.day} ${it.title}：${it.summary}" },
                reactions = emptyList(),
            )
        }.getOrDefault(PersonaLifeClient.GrowthOutcome())
        if (outcome.traits.isEmpty() && outcome.items.isEmpty()) {
            stamp(now)
            return 0
        }

        val profile = persona.profileJson()
        val card = PersonaProfile.card(profile)
        var traits = PersonaGrowthMath.baseline(card.traits5)
        var applied = 0

        for (proposal in outcome.traits) {
            val delta = PersonaGrowthMath.sanitize(proposal.trait, proposal.delta) ?: continue
            val before = traits[proposal.trait] ?: PersonaGrowthMath.ANCHOR
            val after = PersonaGrowthMath.step(before, delta)
            if (after == before) continue
            traits = traits + (proposal.trait to after)
            dao.upsertGrowth(
                PersonaGrowthEntity(
                    id = "g-" + now.toString(16) + "-" + proposal.trait,
                    trait = proposal.trait,
                    beforeValue = before,
                    afterValue = after,
                    because = proposal.because,
                    createdAt = now,
                ),
            )
            applied++
        }

        val likes = card.likes.toMutableList()
        val dislikes = card.dislikes.toMutableList()
        val topics = card.topics.toMutableList()
        for (item in outcome.items) {
            val target = when (item.kind) {
                "like" -> likes
                "dislike" -> dislikes
                else -> topics
            }
            if (target.any { PersonaHints.similarTitle(it, item.value) }) continue
            target += item.value
            dao.upsertGrowth(
                PersonaGrowthEntity(
                    id = "g-" + now.toString(16) + "-" + item.kind + "-" + item.value.hashCode().toUInt().toString(16),
                    trait = item.kind,
                    beforeValue = 0.0,
                    afterValue = 1.0,
                    because = item.because,
                    detail = item.value,
                    createdAt = now,
                ),
            )
            applied++
        }

        if (applied > 0) {
            persona.updateProfile(
                PersonaProfile.encode(
                    traits = card.traits,
                    voice = card.voice,
                    boundaries = card.boundaries,
                    traits5 = traits,
                    name = card.name,
                    origin = card.origin,
                    likes = likes,
                    dislikes = dislikes,
                    topics = topics,
                    habits = card.habits,
                    scenes = card.scenes,
                    address = card.address,
                ),
            )
        }
        stamp(now)
        return applied
    }

    /** 撤销一条：五维回到当时之前；卡里加过的那一条拿掉。记录保留但标灰。 */
    suspend fun undo(id: String): Boolean {
        val record = dao.growthRecord(id) ?: return false
        if (record.undone != 0) return false
        val profile = persona.profileJson()
        val card = PersonaProfile.card(profile)
        val isItem = record.trait in setOf("like", "dislike", "topic")
        if (!isItem && record.detail.isBlank() && record.trait !in PersonaGrowthMath.TRAITS) return false

        val traits = if (!isItem) {
            PersonaGrowthMath.baseline(card.traits5) +
                (record.trait to PersonaGrowthMath.undo(
                    card.traits5[record.trait] ?: record.afterValue,
                    record.beforeValue,
                ))
        } else {
            PersonaGrowthMath.baseline(card.traits5)
        }
        val likes = when (record.trait) {
            "like" -> card.likes.filterNot { it == record.detail }
            else -> card.likes
        }
        val dislikes = when (record.trait) {
            "dislike" -> card.dislikes.filterNot { it == record.detail }
            else -> card.dislikes
        }
        val topics = when (record.trait) {
            "topic" -> card.topics.filterNot { it == record.detail }
            else -> card.topics
        }
        persona.updateProfile(
            PersonaProfile.encode(
                traits = card.traits,
                voice = card.voice,
                boundaries = card.boundaries,
                traits5 = traits,
                name = card.name,
                origin = card.origin,
                likes = likes,
                dislikes = dislikes,
                topics = topics,
                habits = card.habits,
                scenes = card.scenes,
                address = card.address,
            ),
        )
        dao.markGrowthUndone(id)
        return true
    }

    private suspend fun stamp(now: Long) {
        persona.updateLife { life, _ -> life.copy(schedule = life.schedule.copy(growth = now)) }
    }

    private companion object {
        const val INTERVAL_MS = 7L * 24 * 60 * 60 * 1000
    }
}
