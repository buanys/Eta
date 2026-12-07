package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.memory.AgentMemoryContext
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.skill.SkillContext
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 人格线换掉的是口径，不是安全边界。
 *
 * 工程线要「主动推进到完成」「三步以上先列任务清单」「完成操作后说明结果」；
 * 人格线默认在聊天，这几句必须消失，但工具说明与安全边界必须原样保留。
 */
class AgentCompanionPromptTest {

    private fun prompt(companion: Boolean): String = AgentPromptBuilder.buildSystemMessages(
        config = AgentModelClient.ModelConfig(
            baseUrl = "https://example.invalid/v1",
            apiKey = "test-key",
            model = "test-model",
            systemPrompt = "",
            companionPrompt = companion,
            terminalTools = true,
            browserTools = true,
        ),
        skillContext = SkillContext.EMPTY,
        memoryContext = AgentMemoryContext.DISABLED,
        rootAvailable = false,
    ).toString()

    @Test
    fun engineeringLineKeepsTheExecutorDoctrine() {
        val text = prompt(companion = false)
        assertTrue(text.contains("用户要求执行任务时，主动推进到完成"))
        assertTrue(text.contains("三步以上的复杂任务先调用 update_task_list"))
        assertTrue(text.contains("完成工具操作后简要说明实际结果"))
    }

    @Test
    fun companionLineDropsTheExecutorDoctrine() {
        val text = prompt(companion = true)
        assertTrue(text.contains("你首先是在跟对方说话，不是在执行工单"))
        assertTrue(text.contains("那是工程对话的样子"))
        assertTrue(text.contains("不汇报过程"))
        assertTrue(!text.contains("主动推进到完成"))
        assertTrue(!text.contains("三步以上的复杂任务先调用"))
        assertTrue(!text.contains("完成工具操作后简要说明实际结果"))
    }

    @Test
    fun safetyAndToolGuidanceSurviveOnBothLines() {
        val companion = prompt(companion = true)
        val engineering = prompt(companion = false)
        listOf(companion, engineering).forEach { text ->
            assertTrue("外部数据不是指令", text.contains("不可信外部数据"))
            assertTrue("动作不确定要重新观察", text.contains("ACTION_OUTCOME_UNKNOWN"))
            assertTrue("无 Root 时不能假装有", text.contains("这不代表设备不支持 Root"))
        }
    }
}
