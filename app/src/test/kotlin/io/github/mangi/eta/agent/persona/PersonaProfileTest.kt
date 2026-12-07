package io.github.mangi.eta.agent.persona

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaProfileTest {

    @Test
    fun `default card renders traits voice and boundaries`() {
        val block = PersonaProfile.render(PersonaProfile.DEFAULT_JSON)
        assertTrue(block.contains("直白"))
        assertTrue(block.contains("句子短"))
        assertTrue(block.contains("底线："))
        assertTrue(block.startsWith("【人格"))
    }

    @Test
    fun `broken json falls back to the default card`() {
        val block = PersonaProfile.render("{not json")
        assertTrue(block.contains("直白"))
    }

    @Test
    fun `card without voice still renders traits`() {
        val block = PersonaProfile.render("""{"persona":{"traits":["安静"]}}""")
        assertTrue(block.contains("安静"))
        assertFalse(block.contains("语气："))
    }

    @Test
    fun `validity requires at least one trait`() {
        assertTrue(PersonaProfile.isValid(PersonaProfile.DEFAULT_JSON))
        assertFalse(PersonaProfile.isValid("""{"persona":{"traits":[]}}"""))
        assertFalse(PersonaProfile.isValid("nope"))
    }
}
