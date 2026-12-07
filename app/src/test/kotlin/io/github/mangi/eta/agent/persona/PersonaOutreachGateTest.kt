package io.github.mangi.eta.agent.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 时机判断只看数字，不看语言模型。
 */
class PersonaOutreachGateTest {

    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun state(
        sentToday: Int = 0,
        quota: Int = 3,
        lastSentAt: Long = 0,
        unanswered: Int = 0,
        lastUserAt: Long = 0,
        lastWorkActivityAt: Long = 0,
        minuteOfDay: Int = 15 * 60,
        sleepStart: String = "00:30",
        sleepEnd: String = "08:30",
        respectWork: Boolean = true,
    ) = PersonaOutreachGate.State(
        sentToday = sentToday,
        quota = quota,
        lastSentAt = lastSentAt,
        unanswered = unanswered,
        lastUserAt = lastUserAt,
        lastWorkActivityAt = lastWorkActivityAt,
        minuteOfDay = minuteOfDay,
        sleepStart = sleepStart,
        sleepEnd = sleepEnd,
        respectWork = respectWork,
    )

    @Test
    fun `quota depends on how talkative it is set to be`() {
        assertEquals(1, PersonaOutreachGate.quota("low"))
        assertEquals(3, PersonaOutreachGate.quota("medium"))
        assertEquals(5, PersonaOutreachGate.quota("high"))
        assertEquals(3, PersonaOutreachGate.quota("unknown"))
    }

    @Test
    fun `sleep window wraps around midnight`() {
        assertTrue(PersonaOutreachGate.sleeping(2 * 60, "00:30", "08:30"))
        assertTrue(PersonaOutreachGate.sleeping(23 * 60, "22:00", "07:00"))
        assertTrue(!PersonaOutreachGate.sleeping(12 * 60, "00:30", "08:30"))
        assertTrue(!PersonaOutreachGate.sleeping(23 * 60, "00:30", "08:30"))
    }

    @Test
    fun `quiet at night even when everything else is fine`() {
        assertEquals("它在睡觉", PersonaOutreachGate.blockReason(state(minuteOfDay = 3 * 60), now))
    }

    @Test
    fun `daily quota caps it`() {
        assertEquals("今天说得够多了", PersonaOutreachGate.blockReason(state(sentToday = 3), now))
    }

    @Test
    fun `three unanswered messages make it wait`() {
        assertEquals("连着三次没回，先等着", PersonaOutreachGate.blockReason(state(unanswered = 3), now))
    }

    @Test
    fun `gap grows with unanswered messages`() {
        val justSent = state(lastSentAt = now - hour, unanswered = 1)
        assertEquals("刚说过", PersonaOutreachGate.blockReason(justSent, now))
        val longAgo = state(lastSentAt = now - 3 * hour, unanswered = 1)
        assertNull(PersonaOutreachGate.blockReason(longAgo, now))
    }

    @Test
    fun `do not interrupt an ongoing conversation`() {
        assertEquals(
            "正在聊",
            PersonaOutreachGate.blockReason(state(lastUserAt = now - 5 * 60 * 1000), now),
        )
    }

    @Test
    fun `respect busy time only when asked`() {
        val busy = state(lastWorkActivityAt = now - 5 * 60 * 1000)
        assertEquals("对方在忙", PersonaOutreachGate.blockReason(busy, now))
        assertNull(PersonaOutreachGate.blockReason(busy.copy(respectWork = false), now))
    }

    @Test
    fun `a clean state passes`() {
        assertNull(PersonaOutreachGate.blockReason(state(), now))
        assertNotNull(PersonaOutreachGate.minutes("08:30"))
        assertEquals(510, PersonaOutreachGate.minutes("08:30"))
        assertNull(PersonaOutreachGate.minutes("25:00"))
    }
}
