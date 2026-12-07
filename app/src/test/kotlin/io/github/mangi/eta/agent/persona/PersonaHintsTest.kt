package io.github.mangi.eta.agent.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaHintsTest {

    @Test
    fun `praise and rebuke are detected from Chinese phrasings`() {
        assertEquals(PersonaEventKind.PRAISED, PersonaHints.detect("厉害啊，这都能查出来"))
        assertEquals(PersonaEventKind.REBUKED, PersonaHints.detect("你是不是蠢"))
        assertEquals(null, PersonaHints.detect("帮我看下这个报错"))
        assertEquals(null, PersonaHints.detect("   "))
    }

    @Test
    fun `rebuke wins when a sentence mixes both`() {
        assertEquals(PersonaEventKind.REBUKED, PersonaHints.detect("谢谢，不过你这也太笨了"))
    }

    @Test
    fun `late night covers midnight to five`() {
        assertTrue(PersonaHints.isLateNight(0))
        assertTrue(PersonaHints.isLateNight(5))
        assertFalse(PersonaHints.isLateNight(6))
    }

    @Test
    fun `neutral state keeps the voice hint but no emotion`() {
        val hint = PersonaHints.hint(PersonaStateMath.baseline())
        assertTrue(hint.contains("像朋友发微信"))
        assertFalse(hint.contains("现在有点烦"))
        assertFalse(hint.contains("有点累，少说两句"))
    }

    @Test
    fun `annoyed state asks for shorter replies`() {
        val hint = PersonaHints.hint(PersonaStateMath.baseline().copy(valence = -0.5))
        assertTrue(hint.contains("有点烦"))
        assertTrue(hint.startsWith("（") && hint.endsWith("）"))
    }

    @Test
    fun `tired state says fewer words`() {
        val hint = PersonaHints.hint(PersonaStateMath.baseline().copy(energy = 0.3))
        assertTrue(hint.contains("有点累"))
    }

    @Test
    fun `close relationship allows teasing`() {
        val hint = PersonaHints.hint(PersonaStateMath.baseline().copy(trust = 0.9, valence = 0.4))
        assertTrue(hint.contains("可以随便损"))
    }

    @Test
    fun `annoyed and tired combine`() {
        val hint = PersonaHints.hint(PersonaStateMath.baseline().copy(valence = -0.5, energy = 0.3))
        assertTrue(hint.contains("有点烦") && hint.contains("有点累"))
    }
}
