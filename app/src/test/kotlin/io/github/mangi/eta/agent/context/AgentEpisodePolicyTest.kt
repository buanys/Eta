package io.github.mangi.eta.agent.context

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AgentEpisodePolicyTest {

    @Test
    fun candidateSignalsNeverChangeOrCloseTheActiveEpisode() {
        val candidates = listOf(
            AgentEpisodePolicy.Signal.TOPIC_SHIFT,
            AgentEpisodePolicy.Signal.END_WORDS,
            AgentEpisodePolicy.Signal.FOREGROUND_CHANGED,
            AgentEpisodePolicy.Signal.TOOL_FAILED,
            AgentEpisodePolicy.Signal.LONG_SILENCE,
        )
        AgentEpisodePolicy.Status.entries.forEach { status ->
            candidates.forEach { signal ->
                assertNull("$signal 不得改动 $status", AgentEpisodePolicy.next(status, signal))
                assertFalse(AgentEpisodePolicy.canAutoClose(signal))
            }
        }
    }

    @Test
    fun explicitLifecycleTransitions() {
        val s = AgentEpisodePolicy.Signal.entries
        assertEquals(
            AgentEpisodePolicy.Status.INTERRUPTED,
            AgentEpisodePolicy.next(AgentEpisodePolicy.Status.OPEN, AgentEpisodePolicy.Signal.RUN_CANCELLED),
        )
        assertEquals(
            AgentEpisodePolicy.Status.INTERRUPTED,
            AgentEpisodePolicy.next(AgentEpisodePolicy.Status.IDLE, AgentEpisodePolicy.Signal.RUN_FAILED),
        )
        assertEquals(
            AgentEpisodePolicy.Status.OPEN,
            AgentEpisodePolicy.next(AgentEpisodePolicy.Status.INTERRUPTED, AgentEpisodePolicy.Signal.USER_CONTINUES),
        )
        assertEquals(
            AgentEpisodePolicy.Status.OPEN,
            AgentEpisodePolicy.next(AgentEpisodePolicy.Status.IDLE, AgentEpisodePolicy.Signal.USER_CONTINUES),
        )
        assertEquals(
            AgentEpisodePolicy.Status.IDLE,
            AgentEpisodePolicy.next(AgentEpisodePolicy.Status.OPEN, AgentEpisodePolicy.Signal.USER_PAUSES),
        )
        assertEquals(
            AgentEpisodePolicy.Status.CLOSED,
            AgentEpisodePolicy.next(AgentEpisodePolicy.Status.OPEN, AgentEpisodePolicy.Signal.USER_ENDS),
        )
        assertNull(AgentEpisodePolicy.next(AgentEpisodePolicy.Status.CLOSED, AgentEpisodePolicy.Signal.USER_ENDS))
        assertNull(AgentEpisodePolicy.next(AgentEpisodePolicy.Status.CLOSED, AgentEpisodePolicy.Signal.RUN_CANCELLED))
        assert(s.isNotEmpty())
    }

    @Test
    fun unknownWireValueFallsBackToOpenInsteadOfCrashing() {
        assertEquals(AgentEpisodePolicy.Status.OPEN, AgentEpisodePolicy.fromWire("???"))
        assertEquals(AgentEpisodePolicy.Status.INTERRUPTED, AgentEpisodePolicy.fromWire("interrupted"))
    }
}
