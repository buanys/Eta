package io.github.mangi.eta.agent.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaExpressionMathTest {

    @Test
    fun `crisis and requests filter the repertoire`() {
        assertEquals(PersonaExpressionMath.Situation.CRISIS, PersonaExpressionMath.situation("我不想活了"))
        assertEquals(PersonaExpressionMath.Situation.REQUEST, PersonaExpressionMath.situation("帮我查一下天气"))
        assertEquals(PersonaExpressionMath.Situation.OPEN, PersonaExpressionMath.situation("今天好累"))

        val crisis = PersonaExpressionMath.allowed(PersonaExpressionMath.Situation.CRISIS)
        assertTrue(crisis.none { it == PersonaExpressionMath.Strategy.TEASE })
        val request = PersonaExpressionMath.allowed(PersonaExpressionMath.Situation.REQUEST)
        assertEquals(
            listOf(PersonaExpressionMath.Strategy.ADVICE, PersonaExpressionMath.Strategy.ASK),
            request,
        )
    }

    @Test
    fun `reaction moves the preference and saturates`() {
        var prefs = emptyMap<String, Double>()
        repeat(40) {
            prefs = PersonaExpressionMath.learn(prefs, PersonaExpressionMath.Strategy.TEASE, 1)
        }
        assertTrue("越学越接近上限但不会越界", prefs["tease"]!! >= 0.99 && prefs["tease"]!! <= 1.0)

        var negative = emptyMap<String, Double>()
        repeat(40) {
            negative = PersonaExpressionMath.learn(negative, PersonaExpressionMath.Strategy.TEASE, -1)
        }
        assertEquals(-0.5, negative["tease"]!!, 1e-6)
    }

    @Test
    fun `neutral reaction changes nothing`() {
        val prefs = mapOf("tease" to 0.4)
        assertEquals(
            prefs,
            PersonaExpressionMath.learn(prefs, PersonaExpressionMath.Strategy.TEASE, 0),
        )
    }

    @Test
    fun `a strong preference wins the draw`() {
        val picked = PersonaExpressionMath.pick(
            prefs = mapOf("tease" to 1.0),
            allowed = listOf(PersonaExpressionMath.Strategy.EMPATHY, PersonaExpressionMath.Strategy.TEASE),
            next = { 0.6 },
        )
        assertEquals(PersonaExpressionMath.Strategy.TEASE, picked)
    }

    @Test
    fun `a single option is always chosen`() {
        assertEquals(
            PersonaExpressionMath.Strategy.QUIET,
            PersonaExpressionMath.pick(emptyMap(), listOf(PersonaExpressionMath.Strategy.QUIET), { 0.99 }),
        )
        assertEquals(
            PersonaExpressionMath.Strategy.QUIET,
            PersonaExpressionMath.pick(emptyMap(), emptyList(), { 0.1 }),
        )
    }

    @Test
    fun `catchphrases need more proof when the bond is shallow`() {
        assertTrue(!PersonaExpressionMath.catchphraseReady(2.0, intimacy = 0.0))
        assertTrue(PersonaExpressionMath.catchphraseReady(4.0, intimacy = 0.0))
        assertTrue("处久了门槛更低", PersonaExpressionMath.catchphraseReady(2.2, intimacy = 100.0))
    }

    @Test
    fun `phrases fade when unused and grow when used`() {
        assertEquals(0.85, PersonaExpressionMath.nightly(1.0), 1e-9)
        assertEquals(2.0, PersonaExpressionMath.used(1.0, reaction = 0), 1e-9)
        assertEquals(0.0, PersonaExpressionMath.used(0.0, reaction = -1), 1e-9)
    }
}
