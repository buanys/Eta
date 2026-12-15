package io.github.mangi.eta.agent.model.catalog

import org.json.JSONArray
import org.json.JSONObject

/**
 * 显式约束账本的管理工具。
 *
 * 只接受显式写入/撤销/列出，不做任何关键词抽取——模型认为某条用户要求是长期约束时显式记下，
 * 来源消息 id 由运行时填，不由模型伪造。
 */
internal object AgentConstraintToolCatalog {
    const val CONSTRAINT = "context_constraint"

    fun schema(): JSONObject = AgentToolSchema.function(
        name = CONSTRAINT,
        description = "管理本会话的显式约束账本（add/remove/list）。约束与有损摘要分开保存，" +
            "每次请求都会原样投影，压缩时必须全部保留。只在用户明确给出长期约束或要求撤销时调用。",
        parameters = JSONObject().put("type", "object")
            .put("properties", JSONObject()
                .put("action", JSONObject().put("type", "string")
                    .put("enum", JSONArray().put("add").put("remove").put("list")))
                .put("text", JSONObject().put("type", "string").put("maxLength", 500))
                .put("id", JSONObject().put("type", "string").put("maxLength", 100)))
            .put("required", JSONArray().put("action")),
    )
}
