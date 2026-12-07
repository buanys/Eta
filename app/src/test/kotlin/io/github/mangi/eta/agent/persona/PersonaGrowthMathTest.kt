package io.github.mangi.eta.agent.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaGrowthMathTest {

    @Test
    fun `a step is capped at three hundredths`() {
        // 0.5 + 0.03 上限，再被锚点拉回 0（当前等于锚点）
        assertEquals(0.53, PersonaGrowthMath.step(0.5, 0.5), 1e-9)
        assertEquals(0.47, PersonaGrowthMath.step(0.5, -0.5), 1e-9)
    }

    @Test
    fun `the anchor pulls back toward the middle`() {
        val high = PersonaGrowthMath.step(0.9, 0.0)
        val low = PersonaGrowthMath.step(0.1, 0.0)
        assertTrue("高的往下拉", high < 0.9)
        assertTrue("低的往上拉", low > 0.1)
    }

    @Test
    fun `values never leave the safe band`() {
        var value = 0.5
        repeat(200) { value = PersonaGrowthMath.step(value, 0.03) }
        assertTrue(value <= PersonaGrowthMath.MAX_VALUE + 1e-9)
        var low = 0.5
        repeat(200) { low = PersonaGrowthMath.step(low, -0.03) }
        assertTrue(low >= PersonaGrowthMath.MIN_VALUE - 1e-9)
    }

    @Test
    fun `unknown traits and empty deltas are dropped`() {
        assertNull(PersonaGrowthMath.sanitize("z", 0.02))
        assertNull(PersonaGrowthMath.sanitize("o", 0.0))
        assertEquals(0.03, PersonaGrowthMath.sanitize("o", 0.9)!!, 1e-9)
        assertEquals(-0.03, PersonaGrowthMath.sanitize("n", -0.9)!!, 1e-9)
    }

    @Test
    fun `labels read like a person, not a scale`() {
        assertEquals("较真", PersonaGrowthMath.label("c"))
        assertEquals("敏感", PersonaGrowthMath.label("n"))
    }

    @Test
    fun `undo restores the value before the step`() {
        assertEquals(0.42, PersonaGrowthMath.undo(0.45, 0.42), 1e-9)
    }
}
