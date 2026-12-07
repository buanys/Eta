package io.github.mangi.eta.agent.persona.life

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaLifeMathTest {

    private val now = 1_800_000_000_000L
    private val hour = PersonaLifeMath.HOUR_MS.toLong()

    @Test
    fun `mood falls back to baseline with a six hour half life`() {
        val mood = Mood(valence = 0.8, arousal = 0.9, label = "开心", reason = "被夸了", at = now)
        val fresh = PersonaLifeMath.moodNow(mood, traitsN = 0.5, now = now)
        val half = PersonaLifeMath.moodNow(mood, traitsN = 0.5, now = now + 6 * hour)
        val day = PersonaLifeMath.moodNow(mood, traitsN = 0.5, now = now + 24 * hour)

        assertEquals(0.8, fresh.valence, 1e-6)
        val base = PersonaLifeMath.baseline(0.5)
        assertEquals(base + (0.8 - base) / 2, half.valence, 1e-6)
        assertTrue("一天之后应该基本回到基线", day.valence - base < 0.05)
        assertEquals("平静", day.label)
        assertEquals("", day.reason)
    }

    @Test
    fun `a sensitive personality sits lower at rest`() {
        assertTrue(PersonaLifeMath.baseline(0.9) < PersonaLifeMath.baseline(0.1))
    }

    @Test
    fun `praise lifts the mood and adds a closeness point`() {
        val (mood, mods) = PersonaLifeMath.appraise(
            mood = Mood(at = now),
            bond = Bond(),
            kind = "praise",
            intensity = 1.0,
            reason = "用户说不错",
            now = now,
        )
        assertTrue(mood.valence > PersonaLifeMath.baseline())
        assertEquals(1, mods.size)
        assertTrue(mods.single().value > 0)
        assertEquals(14, mods.single().days)
    }

    @Test
    fun `insult hits harder on a sensitive personality`() {
        val (calmMood, _) = PersonaLifeMath.appraise(Mood(at = now), Bond(), "insult", 1.0, "", now, traitsN = 0.0)
        val (edgyMood, _) = PersonaLifeMath.appraise(Mood(at = now), Bond(), "insult", 1.0, "", now, traitsN = 1.0)
        assertTrue("敏感的掉得更多", edgyMood.valence < calmMood.valence)
    }

    @Test
    fun `apology halves every old wound and marks it forgiven`() {
        val (_, first) = PersonaLifeMath.appraise(Mood(at = now), Bond(), "insult", 1.0, "", now - 2 * hour)
        val (_, second) = PersonaLifeMath.appraise(
            mood = Mood(at = now),
            bond = Bond(mods = first),
            kind = "apology",
            intensity = 1.0,
            reason = "对不起",
            now = now,
        )
        val wound = second.first { it.kind == "insult" }
        assertEquals(first.single().value / 2, wound.value, 1e-6)
        assertTrue(wound.forgiven)
        assertTrue("道歉本身是正项", second.any { it.kind == "apology" && it.value > 0 })
    }

    @Test
    fun `bond fades linearly and expired points stop counting`() {
        val mod = BondMod(kind = "praise", value = 0.4, days = 10, at = now)
        val bond = Bond(mods = listOf(mod), intimacy = 0.0)
        val fresh = PersonaLifeMath.bondNow(bond, now)
        val midway = PersonaLifeMath.bondNow(bond, now + 5L * PersonaLifeMath.DAY_MS.toLong())
        val gone = PersonaLifeMath.bondNow(bond, now + 11L * PersonaLifeMath.DAY_MS.toLong())
        assertEquals(0.4, fresh.closeness, 1e-6)
        assertEquals(0.2, midway.closeness, 1e-6)
        assertEquals(0.0, gone.closeness, 1e-6)
    }

    @Test
    fun `a fresh grudge shows up as a hurt and fades away`() {
        val (_, mods) = PersonaLifeMath.appraise(Mood(at = now), Bond(), "insult", 1.0, "你说我死板", now)
        val fresh = PersonaLifeMath.bondNow(Bond(mods = mods), now)
        assertNotNull(fresh.hurt)
        assertTrue(fresh.grudge > 0.0)
        val later = PersonaLifeMath.bondNow(Bond(mods = mods), now + 31L * PersonaLifeMath.DAY_MS.toLong())
        assertNull(later.hurt)
    }

    @Test
    fun `stage never goes back`() {
        val bond = Bond(stage = 2, intimacy = 0.0, stageAt = now)
        assertEquals(2, PersonaLifeMath.settleStage(bond, now + hour).stage)
        val grown = PersonaLifeMath.settleStage(Bond(stage = 0, intimacy = 45.0), now)
        assertEquals(2, grown.stage)
    }

    @Test
    fun `life json round trips and tolerates unknown fields`() {
        val life = PersonaLife(
            mood = Mood(valence = 0.4, label = "心情不错", reason = "被夸了", at = now),
            bond = Bond(intimacy = 13.0, stage = 1),
        )
        val decoded = PersonaLifeCodec.decode(PersonaLifeCodec.encode(life))
        assertEquals(life, decoded)

        val forward = """{"version":1,"mood":{"valence":0.3},"somethingNew":42}"""
        val tolerant = PersonaLifeCodec.decode(forward)
        assertNotNull(tolerant)
        assertEquals(0.3, tolerant!!.mood.valence, 1e-6)
        assertEquals(PersonaLifeMath.ENERGY_BASE, tolerant.mood.energy, 1e-6)
    }

    @Test
    fun `broken json decodes to null instead of crashing`() {
        assertNull(PersonaLifeCodec.decode("not json"))
    }
}
