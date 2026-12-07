package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.persona.PersonaGrowthMath
import io.github.mangi.eta.agent.persona.PersonaLifeClient
import io.github.mangi.eta.agent.persona.PersonaProfile
import io.github.mangi.eta.data.db.PersonaDao
import io.github.mangi.eta.data.db.PersonaGrowthEntity

/**
 * 每周成长：把这一周的日子交给模型，看哪几个维度该动一点点。
 *
 * 每一步都落一条记录（从多少到多少、因为什么），可以撤销；
 * 撤销只打标记，不删记录——「她为什么变成现在这样」要能一路查回去。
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
            persona.updateLife { life, _ -> life.copy(schedule = life.schedule.copy(growth = now)) }
            return 0
        }
        val proposals = runCatching {
            client.growth(
                days = cards.map { "${it.day} ${it.title}：${it.summary}" },
                reactions = emptyList(),
            )
        }.getOrDefault(emptyList())
        if (proposals.isEmpty()) {
            persona.updateLife { life, _ -> life.copy(schedule = life.schedule.copy(growth = now)) }
            return 0
        }

        val profile = persona.profileJson()
        val card = PersonaProfile.card(profile)
        var traits = PersonaGrowthMath.baseline(card.traits5)
        var applied = 0
        for (proposal in proposals) {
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
        if (applied > 0) {
            persona.updateProfile(
                PersonaProfile.encode(card.traits, card.voice, card.boundaries, traits),
            )
        }
        persona.updateLife { life, _ -> life.copy(schedule = life.schedule.copy(growth = now)) }
        return applied
    }

    /** 撤销一条：数值回到当时之前，记录保留但标灰。 */
    suspend fun undo(id: String): Boolean {
        val record = dao.growthRecord(id) ?: return false
        if (record.undone != 0) return false
        val profile = persona.profileJson()
        val card = PersonaProfile.card(profile)
        val traits = PersonaGrowthMath.baseline(card.traits5) +
            (record.trait to PersonaGrowthMath.undo(
                card.traits5[record.trait] ?: record.afterValue,
                record.beforeValue,
            ))
        persona.updateProfile(PersonaProfile.encode(card.traits, card.voice, card.boundaries, traits))
        dao.markGrowthUndone(id)
        return true
    }

    private companion object {
        const val INTERVAL_MS = 7L * 24 * 60 * 60 * 1000
    }
}
