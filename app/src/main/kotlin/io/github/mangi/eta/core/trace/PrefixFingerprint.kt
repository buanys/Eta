package io.github.mangi.eta.core.trace

import java.security.MessageDigest
import org.json.JSONArray

/**
 * 前缀指纹：把一次请求拆成三段分别哈希。
 *
 * provider 的前缀缓存按字节匹配，任何一段变化都会让其后全部失效。
 * 分开哈希是为了在轨迹里直接看出"是哪一段在变"，而不是只知道命中率低。
 */
object PrefixFingerprint {
    data class Parts(
        val tools: String,
        val system: String,
        val history: String,
        val historyHead: String,
        val toolCount: Int,
        val systemMessages: Int,
        val historyMessages: Int,
    ) {
        fun attributes(): Map<String, String> = buildMap {
            put("tools", tools)
            put("system", system)
            put("history", history)
            put("historyHead", historyHead)
            put("toolCount", toolCount.toString())
            put("systemMsgs", systemMessages.toString())
            put("historyMsgs", historyMessages.toString())
        }
    }

    /**
     * @param systemCount 前多少条是 system 段；由 [io.github.mangi.eta.agent.model.AgentPromptBuilder] 决定
     */
    fun of(messages: JSONArray, tools: JSONArray, systemCount: Int): Parts {
        val system = StringBuilder()
        val history = StringBuilder()
        val head = StringBuilder()
        // 最后一条是本次用户输入，不算"已存在的前缀"。
        val headEnd = maxOf(systemCount, messages.length() - 1)
        for (index in 0 until messages.length()) {
            val item = messages.opt(index)?.toString() ?: continue
            if (index < systemCount) {
                system.append(item)
            } else {
                history.append(item)
                if (index < headEnd) head.append(item)
            }
        }
        return Parts(
            tools = hash(tools.toString()),
            system = hash(system.toString()),
            history = hash(history.toString()),
            historyHead = hash(head.toString()),
            toolCount = tools.length(),
            systemMessages = systemCount,
            historyMessages = messages.length() - systemCount,
        )
    }

    /**
     * 文本重载：只有强类型消息与工具定义、没有 wire JSON 时用（例如循环里发请求前）。
     * 分桶规则与 [of] 一致：system 段、历史段，最后一条消息不算已存在前缀。
     */
    fun ofText(
        toolsBlob: String,
        systemBlob: String,
        historyBlob: String,
        historyHeadBlob: String,
        systemMessages: Int,
        historyMessages: Int,
        toolCount: Int = 0,
    ): Parts = Parts(
        tools = hash(toolsBlob),
        system = hash(systemBlob),
        history = hash(historyBlob),
        historyHead = hash(historyHeadBlob),
        toolCount = toolCount,
        systemMessages = systemMessages,
        historyMessages = historyMessages,
    )

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray())
            .take(4)
            .joinToString("") { "%02x".format(it) }
}
