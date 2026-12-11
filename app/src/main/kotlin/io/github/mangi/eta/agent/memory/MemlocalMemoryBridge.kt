package io.github.mangi.eta.agent.memory

import android.content.Context
import android.util.Log
import org.json.JSONObject

/**
 * 把记忆召回拼进当轮的用户消息。
 *
 * **为什么拼在这里而不是系统提示**：
 * 系统提示是请求前缀的开头，任何字节变化都会让后面整段历史失去缓存。
 * 记忆召回每轮都不一样，塞进去等于每轮付全价。放在最后一条用户消息前面，
 * 缓存断点就落在这一条，前面的系统提示和历史全保住。
 *
 * 代价是历史里会累积历轮的记忆块。它们带着 `<recalled_memory>` 标记，
 * 需要清理时按标记剥离即可，不影响当前这一轮。
 */
internal object MemlocalMemoryBridge {

    /**
     * 界面上把它当一条工具调用展示。这个名字会被
     * `AgentTraceFormatter.summarizeArguments` 翻译成「召回记忆 · 注入 N 条」。
     */
    const val TOOL_NAME = "memory_recall"

    private const val TAG = "MemoryRecall"

    /** 单人使用先固定一个作用域；将来做多角色时，这里换成会话或角色 id。 */
    private const val SCOPE = "main"

    /** 最多召回几条。多了会挤占上下文，也更容易混进无关内容。 */
    private const val RECALL_LIMIT = 6

    /** 召回块整体不超过这么多字符，防止一次塞爆。 */
    private const val RECALL_BUDGET_CHARS = 1200

    /**
     * 一次召回的结果。
     *
     * @param prompt 拼好召回块之后的用户输入
     * @param count 实际注入了几条，0 表示没有可注入的
     * @param titles 每条的前若干字，给界面展示用
     */
    data class Recall(
        val prompt: String,
        val count: Int,
        val titles: List<String> = emptyList(),
    ) {
        /** 塞进 ToolStarted.argsPreview，给 trace 格式化器解析。 */
        fun argumentsJson(): String = """{"count":$count}"""
    }

    /**
     * 给这一轮的输入拼上召回块。引擎不可用、没查到东西、或者任何异常，
     * 都原样返回——记忆是增益，不能成为对话的前置条件。
     */
    fun composePrompt(context: Context, prompt: String): Recall {
        val result = recall(context, prompt)
        Log.i(TAG, "召回：输入${prompt.length}字 → 命中${result.count}条")
        return result
    }

    /** 拿回一组可读的记忆条目，一行一条。 */
    private fun recall(context: Context, prompt: String): Recall = runCatching {
        if (prompt.isBlank()) return@runCatching Recall(prompt, 0)
        if (!MemlocalEngine.isOpen && !MemlocalEngine.open(context)) return@runCatching Recall(prompt, 0)
        // 用 get_context 而不是 search_memory：它一次带回相关记忆和用户画像，
        // 两段都值得进提示词，分两次调等于把 embedding 算两遍。
        val outcome = MemlocalEngine.execute(
            "get_context",
            JSONObject().apply {
                put("query", prompt)
                put("user_id", SCOPE)
            },
        )
        if (!outcome.success) return@runCatching Recall(prompt, 0)
        val payload = JSONObject(outcome.content)
        val results = payload.optJSONArray("relevant_memories")
            ?: return@runCatching Recall(prompt, 0)

        val lines = ArrayList<String>(results.length())
        val titles = ArrayList<String>(results.length())
        var used = 0
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val text = item.optString("content").trim()
            if (text.isEmpty()) continue
            val cost = text.length + 2
            if (used + cost > RECALL_BUDGET_CHARS) break
            used += cost
            lines += "- " + text
            titles += text
        }
        if (lines.isEmpty()) return@runCatching Recall(prompt, 0)

        val profile = payload.optString("user_profile").trim()
        val composed = buildString {
            append("<recalled_memory>\n")
            if (profile.isNotEmpty()) {
                append("用户画像：")
                append(profile)
                append('\n')
            }
            append("以下是长期记忆里按当前问题召回的条目，来自你过去保存并确认过的事实：\n")
            append(lines.joinToString("\n"))
            append("</recalled_memory>\n\n")
            append(prompt)
        }
        Recall(composed, lines.size, titles)
    }.onFailure {
        Log.w(TAG, "召回失败，按无记忆处理", it)
    }.getOrDefault(Recall(prompt, 0))
}
