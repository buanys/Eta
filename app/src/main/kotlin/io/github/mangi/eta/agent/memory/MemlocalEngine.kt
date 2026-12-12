package io.github.mangi.eta.agent.memory

import android.content.Context
import android.util.Log
import io.github.mangi.eta.agent.memory.embedding.BgeEmbedder
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * memlocal 引擎的 Kotlin 门面。
 *
 * 只做三件事：管句柄、拼工具调用、把结果解出来。所有记忆逻辑都在 Rust 那边。
 *
 * 线程模型：句柄用 `@Synchronized` 保护；工具调用本身不加锁，Rust 侧有自己的并发控制。
 */
internal object MemlocalEngine {

    private const val TAG = "MemlocalEngine"
    private const val DB_DIR = "memlocal"
    private const val DB_NAME = "memory.db"

    /**
     * 单人使用先固定一个作用域；多角色时按会话或角色区分。
     *
     * 引擎自己**没有**默认 user_id：不传就落空串，之后按 "default" 查永远查不到。
     * 12-12 真机就是这里错配：写入没传、召回查 "main"，库里 78 条一条也召不回。
     * 所以写入和读取都必须显式带上同一个值。
     */
    const val DEFAULT_SCOPE = "default"

    @Volatile
    private var handle: Long = 0

    private val callSeq = AtomicLong(0)

    val isOpen: Boolean get() = handle != 0L

    /** 一次工具调用的结果。`content` 就是 Rust 侧 `ToolResult.content` 原文。 */
    data class Outcome(val success: Boolean, val content: String) {
        fun asLog(): String = if (success) content else "失败：$content"
    }

    /**
     * 打开引擎。已打开直接返回 true。
     * 失败不抛异常——记忆功能降级，调用方按 [isOpen] 判断。
     */
    @Synchronized
    fun open(context: Context): Boolean {
        if (handle != 0L) return true
        if (!MemlocalNative.available) {
            Log.w(TAG, "so 未加载，记忆功能不可用")
            return false
        }
        MemlocalHost.attach(context)
        val dir = File(context.filesDir, DB_DIR).apply { mkdirs() }
        val dbPath = File(dir, DB_NAME).absolutePath
        val opened = MemlocalNative.open(dbPath, BgeEmbedder.DIMENSION)
        if (opened == 0L) {
            Log.e(TAG, "打开记忆库失败：${MemlocalNative.lastError()}")
            return false
        }
        handle = opened
        Log.i(TAG, "记忆库已打开：$dbPath")
        return true
    }

    @Synchronized
    fun close() {
        val current = handle
        if (current == 0L) return
        handle = 0
        MemlocalNative.close(current)
    }

    /** 跑一个工具。引擎没开返回失败，不抛异常。 */
    fun execute(tool: String, arguments: JSONObject): Outcome = run(tool, arguments, useLlm = false)

    /**
     * 跑一个需要模型参与的工具。**会阻塞到模型返回，只能在后台线程调**。
     */
    fun executeWithLlm(tool: String, arguments: JSONObject): Outcome =
        run(tool, arguments, useLlm = true)

    private fun run(tool: String, arguments: JSONObject, useLlm: Boolean): Outcome {
        val current = handle
        if (current == 0L) return Outcome(false, "引擎未打开")
        val call = JSONObject().apply {
            put("id", "eta-${callSeq.incrementAndGet()}")
            put("name", tool)
            put("arguments", arguments)
        }
        val raw = if (useLlm) {
            // 把本地时区带进去，引擎用它解析「明天下午」这类相对时间
            val zone = java.util.TimeZone.getDefault()
            MemlocalNative.executeToolWithLlm(
                current,
                call.toString(),
                zone.getOffset(System.currentTimeMillis()) / 60_000,
                zone.id,
            )
        } else {
            MemlocalNative.executeTool(current, call.toString())
        } ?: return Outcome(false, MemlocalNative.lastError().ifBlank { "工具执行返回空" })
        return runCatching {
            val parsed = JSONObject(raw)
            Outcome(parsed.optBoolean("success", false), parsed.optString("content", ""))
        }.getOrElse { Outcome(false, "解析结果失败：${it.message}｜原文=${raw.take(200)}") }
    }

    /**
     * 从一段对话原文里批量抽取记忆。走 LLM，慢，必须在后台线程调。
     *
     * @param preserveSource 是否同时把原文段落存成 episodic，建议开——抽取会丢细节
     */
    /** 诊断：跑一次向量检索，返回命中的条目和分数（JSON）。 */
    fun debugSemantic(query: String): String {
        val current = handle
        if (current == 0L) return "engine not open"
        return MemlocalNative.debugSemantic(current, query) ?: "null"
    }

    fun addMemories(text: String, sessionId: String? = null, preserveSource: Boolean = true): Outcome =
        executeWithLlm(
            "add_memories",
            JSONObject().apply {
                put("text", text)
                // 显式带上 scope：引擎没有默认值，不传就落空串，召回按 "default" 查永远查不到
                put("user_id", DEFAULT_SCOPE)
                // 会话 id 决定引擎建不建会话边和会话摘要；不传这两块永远是空的
                if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
                if (preserveSource) put("preserve_source", true)
            },
        )

    // ── 常用动作的薄封装 ──

    /**
     * 存一条记忆。
     *
     * @param type 十二类之一：factual / episodic / semantic / procedural / social /
     *   spatial / prospective / affective。默认 factual。
     */
    fun addMemory(
        content: String,
        type: String = "factual",
        confidence: Double = 0.9,
        userId: String = DEFAULT_SCOPE,
    ): Outcome = execute(
        "add_memory",
        JSONObject().apply {
            put("content", content)
            put("memory_type", type)
            put("confidence", confidence)
            put("user_id", userId)
        },
    )

    /** 检索。[mode] 可选 semantic / text / graph / hybrid，默认 hybrid。 */
    fun search(query: String, limit: Int = 5, mode: String = "hybrid"): Outcome = execute(
        "search_memory",
        JSONObject().apply {
            put("query", query)
            put("limit", limit)
            put("mode", mode)
        },
    )

    /** 一轮分层召回，返回已组装好的上下文块。引擎没开返回 null。 */
    fun prepareContext(query: String, userId: String = DEFAULT_SCOPE, maxResults: Int = 6): String? {
        val current = handle
        if (current == 0L) return null
        return MemlocalNative.prepareContext(current, query, userId, maxResults)
    }

    /** 写用户画像。引擎没开或写失败返回 false。 */
    fun setProfile(profileJson: String, userId: String = DEFAULT_SCOPE): Boolean {
        val current = handle
        if (current == 0L) return false
        return MemlocalNative.setProfile(current, userId, profileJson)
    }

    /** 找出可以合并的簇。引擎没开返回 null。会算向量，慢，后台调。 */
    fun consolidationClusters(limit: Int = 200, userId: String = DEFAULT_SCOPE): String? {
        val current = handle
        if (current == 0L) return null
        return MemlocalNative.consolidationClusters(current, userId, limit)
    }

    /** 当前条数。引擎没开返回 -1。 */
    fun count(): Int {
        val current = handle
        if (current == 0L) return -1
        return MemlocalNative.memoryCount(current)
    }
}
