package io.github.mangi.eta.agent.memory

import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp

/**
 * 衰减与强化的数学部分。
 *
 * 这条路只在纯 JVM 里测：真正的写入靠 DAO 的 SQL（`MIN(2.0, strength + 0.2)`），
 * 那部分要真机才跑得起来。这里保证公式本身没写反。
 */
class MemoryStrengthTest {

    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun entry(
        kind: MemoryKind,
        strength: Double = 1.0,
        ageDays: Long = 0,
        lastHitDays: Long? = null,
        importance: Double = 0.7,
        pinned: Int = 0,
    ) = MemoryEntry(
        id = "x",
        scope = "main",
        kind = kind,
        subject = "user",
        content = "内容",
        payloadJson = "{}",
        confidence = 0.9,
        importance = importance,
        strength = strength,
        expiresAt = null,
        pinned = pinned,
        source = io.github.mangi.eta.data.model.MemorySource.USER,
        evidenceId = null,
        status = "active",
        validFrom = now - ageDays * day,
        validTo = null,
        supersededBy = null,
        revision = 0,
        createdAt = now - ageDays * day,
        updatedAt = now - ageDays * day,
        lastHitAt = lastHitDays?.let { now - it * day },
        hitCount = 0,
    )

    @Test
    fun `rules do not decay`() {
        val rule = entry(MemoryKind.CONSTRAINT, ageDays = 1000)
        assertEquals(1.0, MemoryStrength.current(rule, now), 0.0001)
    }

    @Test
    fun `facts decay slower than preferences which decay slower than guesses`() {
        val fact = MemoryStrength.current(entry(MemoryKind.FACT, ageDays = 30), now)
        val pref = MemoryStrength.current(entry(MemoryKind.PREFERENCE, ageDays = 30), now)
        val guess = MemoryStrength.current(entry(MemoryKind.INFERENCE, ageDays = 30), now)
        assertTrue(fact > pref)
        assertTrue(pref > guess)
    }

    @Test
    fun `decay follows the exponential curve`() {
        val fact = entry(MemoryKind.FACT, ageDays = 90)
        val expected = exp(-1.0)
        assertEquals(expected, MemoryStrength.current(fact, now), 0.0001)
    }

    @Test
    fun `being used resets the clock`() {
        val stale = entry(MemoryKind.FACT, ageDays = 365)
        val usedYesterday = entry(MemoryKind.FACT, ageDays = 365, lastHitDays = 1)
        assertTrue(MemoryStrength.current(usedYesterday, now) > MemoryStrength.current(stale, now) * 10)
    }

    @Test
    fun `reinforcement raises the baseline and is capped`() {
        // DAO 用 MIN(2.0, strength + 0.2)；这里只验基线强度确实进入公式
        val normal = MemoryStrength.current(entry(MemoryKind.FACT, strength = 1.0, ageDays = 10), now)
        val reinforced = MemoryStrength.current(entry(MemoryKind.FACT, strength = 1.4, ageDays = 10), now)
        assertTrue(reinforced > normal)
        val capped = MemoryStrength.current(entry(MemoryKind.FACT, strength = 2.0, ageDays = 10), now)
        assertTrue(capped > reinforced)
    }

    @Test
    fun `low importance guesses are forgotten but facts are not`() {
        val old = 400L
        assertTrue(MemoryStrength.forgotten(entry(MemoryKind.INFERENCE, importance = 0.4, ageDays = old), now))
        assertFalse(MemoryStrength.forgotten(entry(MemoryKind.FACT, importance = 0.7, ageDays = old), now))
        assertFalse(MemoryStrength.forgotten(entry(MemoryKind.INFERENCE, importance = 0.4, pinned = 1, ageDays = old), now))
    }
}
