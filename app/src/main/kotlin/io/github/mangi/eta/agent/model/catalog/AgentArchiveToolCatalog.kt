package io.github.mangi.eta.agent.model.catalog

import org.json.JSONObject

/**
 * 温层归档检索：只在当前会话内查已被压缩折叠出来的摘要条目。
 *
 * 检索的是有损摘要，不是原文；需要逐字核对时应改用 [AgentConversationToolCatalog.READ_HISTORY]。
 */
internal object AgentArchiveToolCatalog {
    const val SEARCH_ARCHIVE = "context_archive"

    fun schema(): JSONObject = AgentToolSchema.function(
        name = SEARCH_ARCHIVE,
        description = "检索当前会话已被压缩折叠的历史摘要（温层归档）。每个命中带 archive_id、覆盖轮次、" +
            "原文游标范围和衰减状态。摘要是有损的，需要逐字原文、完整命令输出或精确数值时用 "
            + AgentConversationToolCatalog.READ_HISTORY + "。",
        parameters = JSONObject().put("type", "object")
            .put("properties", JSONObject()
                .put("query", JSONObject().put("type", "string").put("maxLength", 200))
                .put("limit", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 10)))
            .put("required", org.json.JSONArray().put("query")),
    )
}
