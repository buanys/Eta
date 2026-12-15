package io.github.mangi.eta.agent.context

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONArray
import org.json.JSONObject

/** WorkingState 的显式写入入口；写入直接进当前 run 的唯一 owner。 */
internal class ContextWorkingStateTool(
    private val store: AgentWorkingStateStore,
) {
    fun execute(call: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        val args = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        return when (args.optString("action").trim()) {
            "clear" -> {
                store.update { AgentWorkingState() }
                ok(store.current())
            }
            "set" -> {
                val nextStep = args.optString("next_step").trim()
                val blockers = args.optJSONArray("blockers")?.toStringList().orEmpty()
                val entities = args.optJSONArray("entities")?.toStringList().orEmpty()
                val goal = args.optString("goal").trim()
                if (nextStep.isEmpty() && blockers.isEmpty() && entities.isEmpty() && goal.isEmpty()) {
                    failure("WORKING_STATE_EMPTY", "set 至少要给 goal / next_step / blockers / entities 之一。")
                } else {
                    store.update { current ->
                        current.copy(
                            goal = goal.ifEmpty { current.goal },
                            nextStep = nextStep.ifEmpty { current.nextStep },
                            blockers = blockers.ifEmpty { current.blockers },
                            entities = entities.ifEmpty { current.entities },
                        )
                    }
                    ok(store.current())
                }
            }
            else -> failure("WORKING_STATE_ACTION_UNKNOWN", "action 只能是 set / clear。")
        }
    }

    private fun ok(state: AgentWorkingState): AgentModelClient.ToolResult =
        AgentModelClient.ToolResult(
            JSONObject().put("ok", true).put("version", state.version)
                .put("next_step", state.nextStep).put("goal", state.goal).toString(),
        )

    private fun failure(code: String, message: String): AgentModelClient.ToolResult =
        AgentModelClient.ToolResult(JSONObject().put("ok", false).put("code", code).put("message", message).toString())

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }
}
