package io.github.mangi.eta.agent.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PersonaExpressionBankTest {

    private val now = 1_000_000_000_000L

    @Test
    fun `learnable expressions are short plain sentences`() {
        assertTrue(PersonaExpressionBank.isLearnable("这破环境又挂了"))
        assertFalse(PersonaExpressionBank.isLearnable("嗯"))
        assertFalse(PersonaExpressionBank.isLearnable("好的"))
        assertFalse(PersonaExpressionBank.isLearnable("```kotlin\nval x = 1\n```"))
        assertFalse(PersonaExpressionBank.isLearnable("""{"ok":true}"""))
        assertFalse(PersonaExpressionBank.isLearnable("第一行\n第二行"))
        assertFalse(PersonaExpressionBank.isLearnable("!!!???"))
        assertFalse(PersonaExpressionBank.isLearnable("长".repeat(PersonaExpressionBank.MAX_CHARS + 1)))
    }

    @Test
    fun `weight decays by half every thirty days`() {
        val weight = PersonaExpressionBank.effectiveWeight(0.8, now - 30L * 86_400_000L, now)
        assertEquals(0.4, weight, 1e-9)
    }

    @Test
    fun `hits raise weight but cap at one`() {
        assertEquals(0.55, PersonaExpressionBank.hit(0.5), 1e-9)
        assertEquals(1.0, PersonaExpressionBank.hit(0.99), 1e-9)
    }

    @Test
    fun `pruning needs low weight and a long silence`() {
        assertFalse(PersonaExpressionBank.shouldPrune(0.04, now - 10L * 86_400_000L, now))
        assertTrue(PersonaExpressionBank.shouldPrune(0.04, now - 100L * 86_400_000L, now))
        assertTrue(PersonaExpressionBank.shouldPrune(0.04, null, now))
        assertFalse(PersonaExpressionBank.shouldPrune(0.5, null, now))
    }

    @Test
    fun `pick returns null when there is nothing to say`() {
        assertNull(PersonaExpressionBank.pick(emptyList(), now))
    }

    @Test
    fun `pick prefers the heavier expression`() {
        val heavy = PersonaExpressionBank.Candidate(1, "这破事", 0.9, now)
        val light = PersonaExpressionBank.Candidate(2, "还行吧", 0.05, now)
        val random = Random(7)
        var heavyWins = 0
        repeat(200) {
            val picked = PersonaExpressionBank.pick(listOf(heavy, light), now, random)
            assertNotNull(picked)
            if (picked == heavy) heavyWins++
        }
        assertTrue(heavyWins > 150)
    }
}
