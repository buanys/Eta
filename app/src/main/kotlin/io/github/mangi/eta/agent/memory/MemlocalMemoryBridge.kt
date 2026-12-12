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

    /** 召回和写入必须是同一个作用域，直接引用引擎那边的常量，不再各写一份。 */
    private const val SCOPE = MemlocalEngine.DEFAULT_SCOPE

    /** 最多召回几条。多了会挤占上下文，也更容易混进无关内容。 */
    private const val RECALL_LIMIT = 12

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
        fun argumentsJson(): String = buildString {
            append("{\"count\":").append(count)
            if (titles.isNotEmpty()) {
                append(",\"titles\":[")
                titles.forEachIndexed { index, title ->
                    if (index > 0) append(',')
                    append(JSONObject.quote(title))
                }
                append(']')
            }
            append('}')
        }
    }

    /**
     * 给这一轮的输入拼上召回块。引擎不可用、没查到东西、或者任何异常，
     * 都原样返回——记忆是增益，不能成为对话的前置条件。
     */
    fun composePrompt(context: Context, prompt: String): Recall {
        val token = MemoryTelemetry.begin(MemoryTelemetry.Kind.RECALL)
        val result = runCatching { recall(context, prompt) }
        val recall = result.getOrDefault(Recall(prompt, 0))
        MemoryTelemetry.finish(
            kind = MemoryTelemetry.Kind.RECALL,
            token = token,
            summary = "${recall.count} 条",
            failed = result.isFailure,
        )
        Log.i(TAG, "召回：输入${prompt.length}字 → 命中${recall.count}条")
        return recall
    }

    /** 拿回分层组装后的上下文块。 */
    private fun recall(context: Context, prompt: String): Recall = runCatching {
        if (prompt.isBlank()) return@runCatching Recall(prompt, 0)
        if (!MemlocalEngine.isOpen && !MemlocalEngine.open(context)) return@runCatching Recall(prompt, 0)

        // prepare_context 比 get_context 全：多了触发提醒、关键词命中、原始片段、
        // 会话摘要这些层，而且是按优先级排好的。
        val block = MemlocalEngine.prepareContext(prompt, SCOPE, RECALL_LIMIT)
            ?.trim()
            .orEmpty()
        if (block.isEmpty()) return@runCatching Recall(prompt, 0)

        val count = block.lineSequence().count { it.trimStart().startsWith("- ") }
        // 每条召回都是「- 内容」格式，抽出来给界面展示
        val items = block.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("- ") }
            // 引擎的格式是「- [user] 内容」，去掉说话人标签，只留内容
            .map { it.removePrefix("- ").trim().replace(Regex("^\\[[^\\]]+\\]\\s*"), "") }
            .map { it.take(18) }
            .filter { it.isNotEmpty() }
            .toList()
        val composed = buildString {
            append("<recalled_memory>\n")
            append(block)
            append("\n</recalled_memory>\n\n")
            append(prompt)
        }
        Recall(composed, count, items)
    }.onFailure {
        Log.w(TAG, "召回失败，按无记忆处理", it)
    }.getOrDefault(Recall(prompt, 0))
}
