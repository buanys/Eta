package io.github.mangi.eta.agent.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 人格状态演化：增量、衰减、边界。纯 JVM。 */
class PersonaStateMathTest {

    private val hour = 3_600_000L
    private val now = 1_000L * hour

    @Test
    fun `praise lifts valence and rebuke lowers it`() {
        val base = PersonaStateMath.baseline()
        assertTrue(PersonaStateMath.apply(base, PersonaEventKind.PRAISED, "夸了几句", now).valence > base.valence)
        assertTrue(PersonaStateMath.apply(base, PersonaEventKind.REBUKED, "被怼", now).valence < base.valence)
    }

    @Test
    fun `three rebukes in a row go noticeably colder`() {
        var snapshot = PersonaStateMath.baseline()
        repeat(3) { snapshot = PersonaStateMath.apply(snapshot, PersonaEventKind.REBUKED, "又怼一次", now) }
        assertTrue(snapshot.valence <= -0.5)
    }

    @Test
    fun `valence is clamped at minus one`() {
        var snapshot = PersonaStateMath.baseline()
        repeat(30) { snapshot = PersonaStateMath.apply(snapshot, PersonaEventKind.REBUKED, "骂", now) }
        assertEquals(-1.0, snapshot.valence, 1e-9)
    }

    @Test
    fun `valence halves back toward baseline after one half life`() {
        val angry = PersonaStateMath.baseline().copy(valence = -0.8, lastEventAt = now)
        val later = PersonaStateMath.decay(angry, now + 6 * hour)
        // 基线 0，半衰期 6h：剩一半，即 -0.4
        assertEquals(-0.4, later.valence, 1e-6)
    }

    @Test
    fun `arousal cools faster than valence`() {
        val hot = PersonaStateMath.baseline().copy(valence = -0.8, arousal = 0.9, lastEventAt = now)
        val later = PersonaStateMath.decay(hot, now + 2 * hour)
        val base = PersonaStateMath.baseline()
        val arousalRemaining = (later.arousal - base.arousal) / (0.9 - base.arousal)
        val valenceRemaining = (later.valence - base.valence) / (-0.8 - base.valence)
        assertTrue(arousalRemaining < valenceRemaining)
    }

    @Test
    fun `energy drains late at night and on long sessions`() {
        val base = PersonaStateMath.baseline()
        assertTrue(PersonaStateMath.apply(base, PersonaEventKind.LATE_NIGHT, "凌晨", now).energy < base.energy)
        assertTrue(PersonaStateMath.apply(base, PersonaEventKind.LONG_SESSION, "聊太久", now).energy < base.energy)
    }

    @Test
    fun `trust grows toward one and decays per day`() {
        var trust = 0.3
        repeat(10) { trust += PersonaStateMath.TRUST_GAIN * (1 - trust) }
        assertTrue(trust > 0.3)

        val snapshot = PersonaStateMath.baseline().copy(trust = 0.8, lastEventAt = now)
        val nextDay = PersonaStateMath.decay(snapshot, now + 86_400_000L)
        assertEquals(0.8 - PersonaStateMath.TRUST_DAILY_DECAY, nextDay.trust, 1e-9)
    }

    @Test
    fun `familiarity saturates and never exceeds one`() {
        assertEquals(0.0, PersonaStateMath.familiarityFor(0), 1e-9)
        assertTrue(PersonaStateMath.familiarityFor(500) > 0.6)
        assertTrue(PersonaStateMath.familiarityFor(100_000) <= 1.0)
    }

    @Test
    fun `no time passed means no drift`() {
        val snapshot = PersonaStateMath.baseline().copy(valence = -0.4, lastEventAt = now)
        assertEquals(snapshot, PersonaStateMath.decay(snapshot, now))
    }

    @Test
    fun `reason survives and blank reason does not erase it`() {
        val first = PersonaStateMath.apply(PersonaStateMath.baseline(), PersonaEventKind.REBUKED, "说我死板", now)
        val second = PersonaStateMath.apply(first, PersonaEventKind.LATE_NIGHT, "", now + hour)
        assertEquals("说我死板", second.lastReason)
    }
}
