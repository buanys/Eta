package io.github.mangi.eta.agent.context

import io.github.mangi.eta.agent.model.AgentMessage
import io.github.mangi.eta.agent.model.AgentUserContentPart

/**
 * 当前任务状态卡：单一 owner，只读投影到请求尾部，不写回历史、不回写系统提示。
 *
 * 每次更新递增版本。系统只填确定性字段（最新用户目标与来源消息 id）；
 * 下一步、阻塞、实体由显式动作填写，不做语义猜测。
 */
internal data class AgentWorkingState(
    val goal: String = "",
    val entities: List<String> = emptyList(),
    val blockers: List<String> = emptyList(),
    val nextStep: String = "",
    val sourceTurn: String = "",
    val sourceEpisode: String = "",
    val version: Int = 0,
) {
    val isEmpty: Boolean
        get() = goal.isBlank() && entities.isEmpty() && blockers.isEmpty() &&
            nextStep.isBlank() && sourceEpisode.isBlank()

    fun render(): String {
        if (isEmpty) return ""
        return buildString {
            append(WORKING_STATE_OPEN).append('\n')
            if (goal.isNotBlank()) append("- 目标：").append(goal).append('\n')
            if (entities.isNotEmpty()) append("- 涉及：").append(entities.joinToString("、")).append('\n')
            if (blockers.isNotEmpty()) append("- 阻塞：").append(blockers.joinToString("；")).append('\n')
            if (nextStep.isNotBlank()) append("- 下一步：").append(nextStep).append('\n')
            if (sourceEpisode.isNotBlank()) append("- 任务段：").append(sourceEpisode).append('\n')
            append("- 版本：").append(version).append('\n')
            append(WORKING_STATE_CLOSE)
        }
    }

    companion object {
        const val WORKING_STATE_OPEN = "<working_state>"
        const val WORKING_STATE_CLOSE = "</working_state>"
        const val MAX_GOAL_CHARS = 200
    }
}

/** WorkingState 的唯一写入口。所有更新都经过这里，版本只增不减。 */
internal class AgentWorkingStateStore(initial: AgentWorkingState = AgentWorkingState()) {
    private var state = initial

    @Synchronized
    fun current(): AgentWorkingState = state

    @Synchronized
    fun update(transform: (AgentWorkingState) -> AgentWorkingState): AgentWorkingState {
        val next = transform(state)
        val changed = next.copy(version = state.version) != state
        if (changed) state = next.copy(version = state.version + 1)
        return state
    }

    /**
     * 系统观察：最新一条真实用户输入成为当前目标。内容没变不递增版本。
     */
    @Synchronized
    fun observeUserPrompt(prompt: String, messageId: String) {
        val goal = prompt.trim().lines().firstOrNull()?.trim()?.take(AgentWorkingState.MAX_GOAL_CHARS).orEmpty()
        if (goal.isBlank()) return
        if (current().goal == goal) return
        update { current -> current.copy(goal = goal, sourceTurn = messageId) }
    }

    /** 把状态卡追加到请求里最后一条用户消息的尾部；只动请求副本，不动持久历史。 */
    fun appendTo(messages: List<AgentMessage>): List<AgentMessage> {
        val block = current().render()
        if (block.isEmpty()) return messages
        val lastUserIndex = messages.indexOfLast { it is AgentMessage.User }
        if (lastUserIndex < 0) return messages
        val lastUser = messages[lastUserIndex] as AgentMessage.User
        val appended = lastUser.copy(parts = lastUser.parts + AgentUserContentPart.Text(block))
        return messages.toMutableList().also { it[lastUserIndex] = appended }
    }
}
