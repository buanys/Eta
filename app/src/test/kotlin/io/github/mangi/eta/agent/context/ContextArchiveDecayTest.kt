package io.github.mangi.eta.agent.context

import io.github.mangi.eta.data.db.ContextArchiveEntryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextArchiveDecayTest {

    private val policy = ContextArchiveDecay.Policy()

    private fun entry(
        strength: Double = 1.0,
        status: String = ContextArchiveEntryEntity.STATUS_ACTIVE,
        pinned: Boolean = false,
        createdAt: Long = NOW,
        lastHitAt: Long? = null,
        hitCount: Int = 0,
    ) = ContextArchiveEntryEntity(
        id = "entry",
        conversationId = "conversation",
        episodeId = "episode",
        archiveId = "fold-1",
        summary = "摘要",
        cursorStart = 0,
        cursorEnd = 4,
        coveredUserTurns = 2,
        sourceMessageCount = 4,
        createdAt = createdAt,
        lastHitAt = lastHitAt,
        hitCount = hitCount,
        strength = strength,
        status = status,
        pinned = pinned,
    )

    @Test
    fun strengthHalvesEveryHalfLife() {
        assertEquals(0.5, ContextArchiveDecay.decayStrength(1.0, 30.0, 30.0), 1e-6)
        assertEquals(0.25, ContextArchiveDecay.decayStrength(1.0, 60.0, 30.0), 1e-6)
        assertEquals(1.0, ContextArchiveDecay.decayStrength(1.0, 0.0, 30.0), 1e-6)
    }

    @Test
    fun hitRefreshesStrengthAndNeverLowersIt() {
        assertEquals(1.0, ContextArchiveDecay.strengthAfterHit(0.1), 1e-6)
        assertEquals(1.0, ContextArchiveDecay.strengthAfterHit(1.0), 1e-6)
    }

    @Test
    fun pinnedEntriesAndDisabledPolicyAreNeverTouched() {
        assertNull(ContextArchiveDecay.evaluate(entry(pinned = true), NOW + 400L * DAY, policy))
        assertNull(
            ContextArchiveDecay.evaluate(
                entry(strength = 0.01),
                NOW + 400L * DAY,
                policy.copy(enabled = false),
            ),
        )
    }

    @Test
    fun freshEntryNeedsNoWrite() {
        assertNull(ContextArchiveDecay.evaluate(entry(), NOW, policy))
    }

    @Test
    fun staleEntryBecomesDormantWithoutLosingSummary() {
        val decision = ContextArchiveDecay.evaluate(
            entry(createdAt = NOW - 100L * DAY, lastHitAt = NOW - 100L * DAY),
            NOW,
            policy,
        )
        val required = checkNotNull(decision)
        assertEquals(ContextArchiveEntryEntity.STATUS_DORMANT, required.status)
        assertTrue(required.strength < policy.dormantStrength)
        assertTrue(!required.clearSummary)
    }

    @Test
    fun longForgottenEntryIsPrunedWithSummaryCleared() {
        val decision = ContextArchiveDecay.evaluate(
            entry(createdAt = NOW - 400L * DAY, lastHitAt = NOW - 400L * DAY),
            NOW,
            policy,
        )
        val required = checkNotNull(decision)
        assertEquals(ContextArchiveEntryEntity.STATUS_PRUNED, required.status)
        assertTrue(required.clearSummary)
    }

    @Test
    fun pruneDoesNotHappenWhileIdleWindowIsShortEvenIfStrengthIsLow() {
        val shortIdle = ContextArchiveDecay.Policy(pruneIdleDays = 1000.0)
        val decision = ContextArchiveDecay.evaluate(
            entry(strength = 0.01, createdAt = NOW - 200L * DAY, lastHitAt = NOW - 200L * DAY),
            NOW,
            shortIdle,
        )
        val required = checkNotNull(decision)
        assertEquals(ContextArchiveEntryEntity.STATUS_DORMANT, required.status)
        assertTrue(!required.clearSummary)
    }

    @Test
    fun alreadyPrunedEntryIsNotReprocessed() {
        assertNull(
            ContextArchiveDecay.evaluate(
                entry(status = ContextArchiveEntryEntity.STATUS_PRUNED),
                NOW + 400L * DAY,
                policy,
            ),
        )
    }

    @Test
    fun restoreBringsEntryBackToActive() {
        val restored = ContextArchiveDecay.restored(
            entry(strength = 0.01, status = ContextArchiveEntryEntity.STATUS_DORMANT),
        )
        assertEquals(ContextArchiveEntryEntity.STATUS_ACTIVE, restored.status)
        assertEquals(1.0, restored.strength, 1e-6)
    }

    @Test
    fun rankingPrefersPinnedThenStrongThenFrequentlyHit() {
        val pinned = ContextArchiveDecay.rankScore(entry(pinned = true, strength = 0.01))
        val strong = ContextArchiveDecay.rankScore(entry(strength = 0.9))
        val weak = ContextArchiveDecay.rankScore(entry(strength = 0.2))
        val weakButHit = ContextArchiveDecay.rankScore(entry(strength = 0.2, hitCount = 10))
        assertTrue(pinned > strong)
        assertTrue(strong > weakButHit)
        assertTrue(weakButHit > weak)
    }

    private companion object {
        const val DAY = ContextArchiveDecay.DAY_MS
        const val NOW = 1_000L * DAY
    }
}
