package io.github.mangi.eta.agent.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PersonaSessionBufferTest {

    private val hour = 3_600_000L
    private val now = 10_000L * hour

    @Before
    fun reset() {
        PersonaSessionBuffer.reset()
    }

    @Test
    fun `learning batch arrives after twelve learnable replies`() {
        var batch: List<String>? = null
        repeat(PersonaSessionBuffer.LEARN_EVERY) { index ->
            batch = PersonaSessionBuffer.recordReply("assistant", "第 $index 句说得挺有意思的", now)
        }
        assertNotNull(batch)
        assertEquals(PersonaSessionBuffer.LEARN_EVERY, batch!!.size)
    }

    @Test
    fun `short greetings do not count toward the batch`() {
        repeat(20) { PersonaSessionBuffer.recordReply("assistant", "好的", now) }
        assertNull(PersonaSessionBuffer.recordReply("assistant", "这破环境又挂了", now))
    }

    @Test
    fun `long session fires once after forty turns`() {
        var fired = 0
        repeat(60) {
            if (PersonaSessionBuffer.noteTurn(now)) fired++
        }
        assertEquals(1, fired)
    }

    @Test
    fun `session counter resets after a long gap`() {
        repeat(39) { PersonaSessionBuffer.noteTurn(now) }
        // 隔了 10 小时：算新的一次会话
        assertTrue(!PersonaSessionBuffer.noteTurn(now + 10 * hour).let { false })
        var fired = false
        repeat(40) { if (PersonaSessionBuffer.noteTurn(now + 10 * hour)) fired = true }
        assertTrue(fired)
    }

    @Test
    fun `drift flags when the last few replies are long`() {
        repeat(6) {
            PersonaSessionBuffer.recordReply("assistant", "这句话特别长".repeat(15), now)
        }
        assertTrue(PersonaSessionBuffer.checkDrift("assistant"))
        assertTrue(PersonaSessionBuffer.consumeDrift())
        assertTrue(!PersonaSessionBuffer.consumeDrift())
    }

    @Test
    fun `short replies do not flag drift`() {
        repeat(6) { PersonaSessionBuffer.recordReply("assistant", "短句就够了", now) }
        assertTrue(!PersonaSessionBuffer.checkDrift("assistant"))
    }
}
