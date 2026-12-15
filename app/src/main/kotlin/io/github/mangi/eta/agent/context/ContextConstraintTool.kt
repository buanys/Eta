package io.github.mangi.eta.agent.context

import android.content.Context
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.repository.ContextConstraintRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/** 显式约束账本工具：来源消息 id 由运行时传入，模型只能给 text。 */
internal class ContextConstraintTool(
    private val appContext: Context,
    private val conversationId: String,
    private val sourceMessageId: String,
) {
    fun execute(call: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        val args = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        val action = args.optString("action").trim()
        val repository = ContextConstraintRepository(
            EtaDatabase.get(appContext.applicationContext).contextConstraintDao(),
        )
        return runCatching {
            when (action) {
                "add" -> add(repository, args)
                "remove" -> remove(repository, args)
                "list" -> list(repository)
                else -> failure("CONSTRAINT_ACTION_UNKNOWN", "action 只能是 add / remove / list。")
            }
        }.getOrElse { error ->
            failure("CONSTRAINT_WRITE_FAILED", "约束账本操作失败：${error.message ?: error::class.simpleName}")
        }
    }

    private fun add(repository: ContextConstraintRepository, args: JSONObject): AgentModelClient.ToolResult {
        val text = args.optString("text").trim()
        if (text.isEmpty()) return failure("CONSTRAINT_TEXT_REQUIRED", "add 需要 text。")
        val id = runBlocking(Dispatchers.IO) {
            repository.add(conversationId, text, sourceMessageId)
        } ?: return failure("CONSTRAINT_WRITE_FAILED", "约束没有写入。")
        return AgentModelClient.ToolResult(
            JSONObject().put("ok", true).put("id", id).put("text", text)
                .put("source_message_id", sourceMessageId).toString(),
        )
    }

    private fun remove(repository: ContextConstraintRepository, args: JSONObject): AgentModelClient.ToolResult {
        val id = args.optString("id").trim()
        if (id.isEmpty()) return failure("CONSTRAINT_ID_REQUIRED", "remove 需要 id。")
        val removed = runBlocking(Dispatchers.IO) { repository.remove(conversationId, id) }
        return AgentModelClient.ToolResult(JSONObject().put("ok", true).put("removed", removed).toString())
    }

    private fun list(repository: ContextConstraintRepository): AgentModelClient.ToolResult {
        val items = runBlocking(Dispatchers.IO) { repository.active(conversationId) }
        return AgentModelClient.ToolResult(
            JSONObject().put("ok", true).put("count", items.size).put(
                "items",
                JSONArray().also { array ->
                    items.forEach { item ->
                        array.put(
                            JSONObject().put("id", item.id).put("text", item.text)
                                .put("version", item.version)
                                .put("source_message_id", item.sourceMessageId),
                        )
                    }
                },
            ).toString(),
        )
    }

    private fun failure(code: String, message: String): AgentModelClient.ToolResult =
        AgentModelClient.ToolResult(JSONObject().put("ok", false).put("code", code).put("message", message).toString())
}
