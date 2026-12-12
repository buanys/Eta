package io.github.mangi.eta.agent.memory

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 记忆系统的运行时埋点。
 *
 * 这套引擎每轮对话都在干活——召回、抽取、巩固、画像——但干完就没了，界面上什么都看不见。
 * 这里只做一件事：把「正在干什么」和「刚干完什么」记下来，给仪表盘订阅。
 *
 * **只在内存里**，进程重启清空。要跨重启得落表，那是另一个功能。
 */
object MemoryTelemetry {

    /** 四种会被记录的活动。 */
    enum class Kind(val label: String) {
        RECALL("召回"),
        INGEST("抽取"),
        CONSOLIDATE("巩固"),
        PROFILE("画像"),
    }

    /** 一次已经结束的活动。 */
    data class Activity(
        val kind: Kind,
        val startedAt: Long,
        val durationMs: Long,
        val summary: String,
        val failed: Boolean = false,
    )

    /** 一次正在进行中的活动。 */
    data class InFlight(val kind: Kind, val startedAt: Long, val token: Long)

    /** 只留最近这么多条，界面上也只显示五条。 */
    private const val MAX_ACTIVITIES = 20

    private val _activities = MutableStateFlow<List<Activity>>(emptyList())

    /** 最近的活动，最新的在前。 */
    val activities: StateFlow<List<Activity>> = _activities.asStateFlow()

    private val _inFlight = MutableStateFlow<List<InFlight>>(emptyList())

    /** 正在进行中的活动。可能同时有多条（不同会话的抽取可以并行）。 */
    val inFlight: StateFlow<List<InFlight>> = _inFlight.asStateFlow()

    /**
     * 标记一次活动开始。返回的 token 要原样传给 [finish]——
     * 并发时靠它认领自己那条，不能只按 kind 匹配。
     */
    fun begin(kind: Kind): Long {
        val now = System.currentTimeMillis()
        val token = now xor (kind.ordinal.toLong() shl 32)
        _inFlight.update { current -> current + InFlight(kind, now, token) }
        return token
    }

    /** 标记活动结束，写进历史。 */
    fun finish(kind: Kind, token: Long, summary: String, failed: Boolean = false) {
        var startedAt = System.currentTimeMillis()
        _inFlight.update { current ->
            val matched = current.firstOrNull { it.token == token }
            if (matched != null) startedAt = matched.startedAt
            current.filterNot { it.token == token }
        }
        val activity = Activity(
            kind = kind,
            startedAt = startedAt,
            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0),
            summary = summary,
            failed = failed,
        )
        _activities.update { current -> (listOf(activity) + current).take(MAX_ACTIVITIES) }
    }

    /** 包一层：自动记开始和结束，异常也记一笔失败。 */
    inline fun <T> trace(kind: Kind, summary: (T) -> String, block: () -> T): T {
        val token = begin(kind)
        return try {
            val result = block()
            finish(kind, token, summary(result))
            result
        } catch (throwable: Throwable) {
            finish(kind, token, throwable.message?.take(60) ?: throwable.javaClass.simpleName, failed = true)
            throw throwable
        }
    }

    /** 供界面在引擎整个不可用时清场。 */
    fun clear() {
        _inFlight.value = emptyList()
    }
}
