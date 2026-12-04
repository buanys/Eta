package io.github.mangi.eta.agent.model.catalog

import io.github.mangi.eta.data.model.MemoryKind
import org.json.JSONArray
import org.json.JSONObject

/**
 * 记忆工具：条目化的增删改查。
 *
 * 旧的两个（`memory_get` 分页读文件、`memory_write` 改章节）已下线。
 * 两套语义并存会让模型混淆「写文件」和「加条目」，产生的数据一半是脏的，
 * 而且不报错——不报错的脏数据比崩溃更难查。
 */
internal object AgentMemoryToolCatalog {

    val names: Set<String> = setOf(
        "memory_search",
        "memory_add",
        "memory_update",
        "memory_forget",
        "memory_confirm",
    )

    private val KIND_ENUM = JSONArray().apply {
        MemoryKind.entries.forEach { put(it.wire) }
    }

    private val SUBJECT_DESCRIPTION =
        "受控词表：user / device / app:<名> / place:<地点> / topic:<主题> / person:<联系人>。" +
            "跨主体的事实挂主主体，其余写进 content。"

    fun appendTo(tools: JSONArray, writable: Boolean = true) {
        tools.put(searchTool())
        if (!writable) return
        tools.put(addTool())
        tools.put(updateTool())
        tools.put(forgetTool())
        tools.put(confirmTool())
    }

    private fun searchTool() = AgentToolSchema.function(
        name = "memory_search",
        description = "Search long-term memory by keyword. Returns entries with kind, confidence, source and validity. " +
            "Call it when the user refers to something you should already know, or before answering questions about them.",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("query", JSONObject().put("type", "string").put("maxLength", 200))
                    .put("limit", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 50)),
            )
            .put("required", JSONArray().put("query")),
    )

    private fun addTool() = AgentToolSchema.function(
        name = "memory_add",
        description = "Store one durable fact about the user or their environment. " +
            "Use fact only when the user stated it or a tool returned it; anything you inferred must use inference and stays provisional. " +
            "Never store secrets, credentials, verification codes, or one-off requests.",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("kind", JSONObject().put("type", "string").put("enum", KIND_ENUM).put("description", kindDoc()))
                    .put("subject", JSONObject().put("type", "string").put("maxLength", 80).put("description", SUBJECT_DESCRIPTION))
                    .put("content", JSONObject().put("type", "string").put("maxLength", 200).put("description", "一句话，陈述事实本身。"))
                    .put(
                        "confidence",
                        JSONObject().put("type", "number").put("minimum", 0).put("maximum", 1)
                            .put("description", "可信度。inference 不得超过 0.5；fact/preference/constraint 不得超过 0.9，除非用户明说。"),
                    ),
            )
            .put("required", JSONArray().put("kind").put("subject").put("content")),
    )

    private fun updateTool() = AgentToolSchema.function(
        name = "memory_update",
        description = "Correct an existing entry. Requires the revision you last saw; " +
            "on conflict the tool returns the current entry and who changed it — you must not retry over a change the user made.",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("id", JSONObject().put("type", "string"))
                    .put("expected_revision", JSONObject().put("type", "integer").put("minimum", 0))
                    .put("content", JSONObject().put("type", "string").put("maxLength", 200))
                    .put("confidence", JSONObject().put("type", "number").put("minimum", 0).put("maximum", 1)),
            )
            .put("required", JSONArray().put("id").put("expected_revision")),
    )

    private fun forgetTool() = AgentToolSchema.function(
        name = "memory_forget",
        description = "Delete a memory the user asked to remove. The content is cleared; " +
            "the audit trail keeps only the event metadata, never the text.",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("id", JSONObject().put("type", "string"))
                    .put("reason", JSONObject().put("type", "string").put("maxLength", 120)),
            )
            .put("required", JSONArray().put("id").put("reason")),
    )

    private fun confirmTool() = AgentToolSchema.function(
        name = "memory_confirm",
        description = "Promote an inference to fact after the user confirmed it. " +
            "Returns the entry unchanged if it is not an inference. Never call this on your own judgement.",
        parameters = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().put("id", JSONObject().put("type", "string")))
            .put("required", JSONArray().put("id")),
    )

    private fun kindDoc(): String =
        "fact=用户说过或工具返回的客观事实；preference=偏好；constraint=约束；" +
            "authorization=授权范围；taboo=永远不要做或提；inference=你的推断或假设"
}
