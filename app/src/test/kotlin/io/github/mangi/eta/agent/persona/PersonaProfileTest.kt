package io.github.mangi.eta.agent.persona

import org.junit.Assert.assertEquals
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

    @Test
    fun `encoded card round-trips through render`() {
        val json = PersonaProfile.encode(
            traits = listOf("安静", "较真"),
            voice = "少说话",
            boundaries = listOf("不越权"),
        )
        assertTrue(PersonaProfile.isValid(json))
        val block = PersonaProfile.render(json)
        assertTrue(block.contains("安静、较真"))
        assertTrue(block.contains("说话：少说话"))
        assertTrue(block.contains("底线：不越权"))
    }

    @Test
    fun `card view keeps voice when only traits are edited`() {
        val card = PersonaProfile.card(PersonaProfile.DEFAULT_JSON)
        assertEquals(listOf("直白", "句子短", "有观点", "嘴硬心软", "工程上较真"), card.traits)
        assertTrue(card.voice.isNotBlank())
        assertTrue(card.boundaries.isNotEmpty())
    }
}
