package io.github.mangi.eta.agent.memory

import android.util.Log

/**
 * memlocal 引擎的 JNI 入口。
 *
 * 只做一件事：把 so 里的函数接进 Kotlin。业务封装在 [MemlocalEngine]。
 * 库加载失败不抛异常——记忆功能整体降级，对话照常。
 */
internal object MemlocalNative {

    private const val TAG = "MemlocalNative"
    private const val LIBRARY = "eta_mem_bridge"

    /** so 是否加载成功。false 时所有调用都不可用。 */
    val available: Boolean = runCatching {
        System.loadLibrary(LIBRARY)
    }.onFailure {
        Log.e(TAG, "memlocal 引擎加载失败，记忆功能降级", it)
    }.isSuccess

    external fun bridgeVersion(): String

    external fun open(dbPath: String, embeddingDim: Int): Long

    external fun close(handle: Long)

    external fun memoryCount(handle: Long): Int

    /**
     * 执行一个工具调用。[callJson] 是 `ToolCall` 的 JSON，返回 `ToolResult` 的 JSON，
     * 失败返回 null（错误在 [lastError]）。
     */
    external fun executeTool(handle: Long, callJson: String): String?

    /**
     * 带 LLM 的工具执行。`add_memories` 必须走这条——它要用模型抽取。
     *
     * **会阻塞到模型返回**，只能在后台线程调用。
     */
    external fun debugSemantic(handle: Long, query: String): String?

    external fun executeToolWithLlm(
        handle: Long,
        callJson: String,
        tzOffsetMinutes: Int,
        tzName: String,
    ): String?

    /**
     * 一轮完整召回，返回已分层的上下文块（触发提醒 / 画像 / 关键词命中 /
     * 三元组 / 证据 / 原始片段 / 会话摘要 / 重要 / 补充 / 聚焦）。
     *
     * 比 `executeTool("get_context")` 多那些层。失败返回 null。
     */
    external fun prepareContext(
        handle: Long,
        query: String,
        userId: String,
        maxResults: Int,
    ): String?

    /**
     * 写用户画像。[profileJson] 形如
     * `{"static_facts":{"称呼":"老大"},"dynamic_context":{"最近":"在改记忆系统"}}`
     */
    external fun setProfile(handle: Long, userId: String, profileJson: String): Boolean

    /**
     * 找出可以合并的记忆簇，返回 JSON：
     * `[{"ids":[...],"contents":[...]}, ...]`。失败返回 null。
     */
    external fun consolidationClusters(handle: Long, userId: String, limit: Int): String?

    external fun lastError(): String

    /** 加载状态与桥接版本，用于设置页展示和排障。 */
    fun describe(): String = if (available) {
        runCatching { bridgeVersion() }.getOrElse { "加载失败：${it.message}" }
    } else {
        "未加载"
    }
}
