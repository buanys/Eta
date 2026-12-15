package io.github.mangi.eta.agent.context

import android.content.Context
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.repository.ContextArchiveRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * 温层归档召回工具。只在当前会话内检索，不允许模型指定别的会话身份。
 *
 * 返回的是有损摘要加来源指针，调用方必须把它当“线索”而不是原文。
 */
internal class ContextArchiveTool(
    private val appContext: Context,
    private val conversationId: String,
) {
    fun execute(call: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        val args = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        val query = args.optString("query").trim()
        if (query.isEmpty()) {
            return failure("ARCHIVE_QUERY_REQUIRED", "需要 query 才能检索温层归档。")
        }
        val limit = args.optInt("limit", DEFAULT_LIMIT).coerceIn(1, MAX_LIMIT)
        return runCatching {
            val hits = runBlocking(Dispatchers.IO) {
                ContextArchiveRepository(
                    EtaDatabase.get(appContext.applicationContext).contextArchiveDao(),
                ).search(query = query, conversationId = conversationId, limit = limit)
            }
            val payload = JSONObject()
                .put("ok", true)
                .put("count", hits.size)
                .put(
                    "note",
                    "以下是有损摘要，不是原文；需要逐字内容或精确数值时改用 conversation_history。",
                )
                .put("entries", JSONArray().also { array ->
                    hits.forEach { hit ->
                        array.put(
                            JSONObject()
                                .put("archive_id", hit.archiveId)
                                .put("summary", hit.summary)
                                .put("covered_user_turns", hit.coveredUserTurns)
                                .put("cursor_start", hit.cursorStart)
                                .put("cursor_end", hit.cursorEnd)
                                .put("created_at", hit.createdAt)
                                .put("status", hit.status)
                                .put("pinned", hit.pinned)
                                .put("source_first_message_id", hit.sourceFirstMessageId)
                                .put("source_last_message_id", hit.sourceLastMessageId)
                                .put("generator_version", hit.generatorVersion)
                                .put("turn_ids", hit.coveredTurnIds),
                        )
                    }
                })
            AgentModelClient.ToolResult(payload.toString())
        }.getOrElse { failure ->
            failure("ARCHIVE_READ_FAILED", "读取温层归档失败：${failure.message ?: failure::class.simpleName}")
        }
    }

    private fun failure(code: String, message: String): AgentModelClient.ToolResult =
        AgentModelClient.ToolResult(JSONObject().put("ok", false).put("code", code).put("message", message).toString())

    private companion object {
        const val DEFAULT_LIMIT = 5
        const val MAX_LIMIT = 10
    }
}
