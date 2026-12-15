package io.github.mangi.eta.agent.model.catalog

import org.json.JSONArray
import org.json.JSONObject

/**
 * 任务状态卡管理工具。只让模型显式写下一步/阻塞/实体/目标，撤销由 clear 完成。
 * 状态卡每次请求只读投影到末尾，不会回写历史。
 */
internal object AgentWorkingStateToolCatalog {
    const val WORKING_STATE = "working_state"

    fun schema(): JSONObject = AgentToolSchema.function(
        name = WORKING_STATE,
        description = "更新当前任务的 WorkingState（状态卡）：填写下一步、阻塞项、涉及实体，或显式清空。" +
            "只在任务状态真的变化时调用；不要每次请求都写。",
        parameters = JSONObject().put("type", "object")
            .put("properties", JSONObject()
                .put("action", JSONObject().put("type", "string")
                    .put("enum", JSONArray().put("set").put("clear")))
                .put("next_step", JSONObject().put("type", "string").put("maxLength", 300))
                .put("blockers", JSONObject().put("type", "array")
                    .put("items", JSONObject().put("type", "string")))
                .put("entities", JSONObject().put("type", "array")
                    .put("items", JSONObject().put("type", "string")))
                .put("goal", JSONObject().put("type", "string").put("maxLength", 200)))
            .put("required", JSONArray().put("action")),
    )
}
