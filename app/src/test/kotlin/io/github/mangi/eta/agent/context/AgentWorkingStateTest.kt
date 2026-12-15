package io.github.mangi.eta.agent.context

import io.github.mangi.eta.agent.model.AgentMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentWorkingStateTest {

    @Test
    fun promptObservationSetsGoalOnceAndOnlyVersionsOnChange() {
        val store = AgentWorkingStateStore()
        store.observeUserPrompt("帮我整理会议纪要\n细节略", "m1")
        val first = store.current()
        assertEquals("帮我整理会议纪要", first.goal)
        assertEquals("m1", first.sourceTurn)
        assertEquals(1, first.version)

        // 同一内容重复观察不递增版本
        store.observeUserPrompt("帮我整理会议纪要\n细节略", "m2")
        assertEquals(1, store.current().version)
    }

    @Test
    fun blankStateProjectsNothing() {
        val store = AgentWorkingStateStore()
        assertFalse(store.current().render().contains("working_state"))
        val messages = listOf(AgentMessage.userText("你好"))
        assertEquals(messages, store.appendTo(messages))
    }

    @Test
    fun projectionAppendsToLastUserMessageWithoutTouchingHistory() {
        val store = AgentWorkingStateStore()
        store.observeUserPrompt("整理纪要", "m1")
        store.update { it.copy(nextStep = "梳理待办", entities = listOf("纪要.docx")) }
        val history = listOf(AgentMessage.userText("旧问题"), AgentMessage.assistant("旧回答"))
        val request = store.appendTo(history)
        assertEquals(history.size, request.size)
        val appendedUser = request[0] as AgentMessage.User
        val text = appendedUser.plainText()
        assertTrue(text.contains("<working_state>"))
        assertTrue(text.contains("下一步：梳理待办"))
        assertTrue(text.contains("纪要.docx"))
        assertFalse(request[1].toString().contains("working_state"))
        assertEquals("原列表未被改动", "旧问题", (history[0] as AgentMessage.User).plainText())
        assertEquals(2, store.current().version)
    }
}
