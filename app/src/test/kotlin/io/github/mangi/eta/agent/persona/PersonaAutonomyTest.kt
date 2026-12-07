package io.github.mangi.eta.agent.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaAutonomyTest {

    private val now = 1_800_000_000_000L

    @Test
    fun `want is a weighted sum of the three inputs`() {
        assertEquals(1.0, PersonaAutonomy.want(1.0, 1.0, 1.0), 1e-9)
        assertEquals(0.0, PersonaAutonomy.want(0.0, 0.0, 0.0), 1e-9)
        // 0.5×0.7 + 0.3×0.3 + 0.2×0 = 0.44
        assertEquals(0.44, PersonaAutonomy.want(0.7, 0.3, 0.0), 1e-9)
    }

    @Test
    fun `chat threshold is lower than task threshold and repeats raise it`() {
        assertEquals(0.5, PersonaAutonomy.threshold(chatOnly = true, spokeThisTurn = false), 1e-9)
        assertEquals(0.72, PersonaAutonomy.threshold(chatOnly = false, spokeThisTurn = false), 1e-9)
        assertEquals(0.65, PersonaAutonomy.threshold(chatOnly = true, spokeThisTurn = true), 1e-9)
    }

    @Test
    fun `four tiers follow the bands`() {
        val book = PersonaAutonomy.Bookkeeping()
        assertEquals(
            PersonaAutonomy.Action.SILENT,
            PersonaAutonomy.decide(book, want = 0.49, now = now),
        )
        assertEquals(
            PersonaAutonomy.Action.ASK,
            PersonaAutonomy.decide(book, want = 0.50, now = now),
        )
        assertEquals(
            PersonaAutonomy.Action.ASSIST,
            PersonaAutonomy.decide(book, want = 0.60, now = now),
        )
        assertEquals(
            PersonaAutonomy.Action.ACT,
            PersonaAutonomy.decide(book, want = 0.70, now = now),
        )
    }

    @Test
    fun `cooldown silences whatever the score says`() {
        val book = PersonaAutonomy.Bookkeeping(cooldownUntil = now + 1_000)
        assertEquals(
            PersonaAutonomy.Action.SILENT,
            PersonaAutonomy.decide(book, want = 1.0, now = now),
        )
    }

    @Test
    fun `two dismissals in a row trigger a thirty minute cooldown`() {
        var book = PersonaAutonomy.markSpoke(PersonaAutonomy.Bookkeeping(), now)
        book = PersonaAutonomy.settle(book, dismissed = true, now = now + 1_000)
        assertEquals(1, book.ignoredStreak)
        assertEquals(0L, book.cooldownUntil)

        book = PersonaAutonomy.markSpoke(book, now + 2_000)
        book = PersonaAutonomy.settle(book, dismissed = true, now = now + 3_000)
        assertEquals(0, book.ignoredStreak)
        assertEquals(now + 3_000 + PersonaAutonomy.COOLDOWN_MS, book.cooldownUntil)
    }

    @Test
    fun `a real reply clears the streak and a late reply is ignored`() {
        var book = PersonaAutonomy.markSpoke(PersonaAutonomy.Bookkeeping(ignoredStreak = 1), now)
        book = PersonaAutonomy.settle(book, dismissed = false, now = now + 1_000)
        assertEquals(0, book.ignoredStreak)

        val late = PersonaAutonomy.markSpoke(PersonaAutonomy.Bookkeeping(ignoredStreak = 1), now)
        assertEquals(
            0,
            PersonaAutonomy.settle(late, dismissed = true, now = now + PersonaAutonomy.REPLY_WINDOW_MS + 1)
                .ignoredStreak,
        )
    }

    @Test
    fun `bookkeeping without a previous opening is left alone`() {
        val untouched = PersonaAutonomy.Bookkeeping()
        assertEquals(untouched, PersonaAutonomy.settle(untouched, dismissed = true, now = now))
    }

    @Test
    fun `task-ish phrasings score higher than chit chat`() {
        assertTrue(PersonaHints.relevanceOf("帮我查一下明天天气") > PersonaHints.relevanceOf("在干嘛"))
        assertTrue(PersonaHints.relevanceOf("这怎么办？") > PersonaHints.relevanceOf("嗯"))
        assertEquals(0.0, PersonaHints.relevanceOf("   "), 1e-9)
    }

    @Test
    fun `dismissive replies are short or explicit`() {
        assertTrue(PersonaHints.isDismissive("不用"))
        assertTrue(PersonaHints.isDismissive("先不管"))
        assertTrue(PersonaHints.isDismissive("行"))
        assertFalse(PersonaHints.isDismissive("那你帮我看看这个报错在哪"))
    }

    @Test
    fun `proactive hints only appear when the tier speaks`() {
        val silent = PersonaHints.compose("", null, drift = false, proactive = PersonaAutonomy.Action.SILENT)
        assertEquals("", silent)
        val ask = PersonaHints.compose("", null, drift = false, proactive = PersonaAutonomy.Action.ASK)
        assertTrue(ask.contains("顺带问一句"))
        val act = PersonaHints.compose("", null, drift = false, proactive = PersonaAutonomy.Action.ACT)
        assertTrue(act.contains("直接做"))
    }
}
