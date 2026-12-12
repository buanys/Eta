package io.github.mangi.eta.agent.memory

import android.util.Log
import org.json.JSONObject

/**
 * 从记忆条目里提炼用户画像。
 *
 * memlocal 只负责把画像存进 `mem_profiles` 和读出来，怎么生成是宿主的事。
 * 这里用一次 LLM：喂最近的一批记忆，让它输出 `static_facts` / `dynamic_context` 两段。
 *
 * 画像的实际用途是进 `prepare_context` 的第二层——每轮召回都会带上它，
 * 比让模型从散条目里自己拼要省事得多。
 */
internal class MemoryProfileBuilder(
    private val llm: MemoryExtractionClient = MemoryExtractionClient(),
) {

    private companion object {
        const val TAG = "MemoryProfile"

        /** 一次最多喂多少条，太多会把 prompt 撑爆，也会稀释重点。 */
        const val MAX_MEMORIES = 120

        val SYSTEM = """
            你是用户画像整理器。根据给出的记忆条目，输出一个 JSON 对象：
            {"static_facts":{...},"dynamic_context":{...}}

            static_facts：长期稳定的东西——称呼、所在城市、职业、生日、长期偏好、常用工具。
            dynamic_context：近期状态——当前在做的项目、最近关注的事、短期目标。

            规则：
            - 键名用简短中文（如「称呼」「城市」「当前项目」），值写成一句话。
            - 只写记忆里确实有的，没根据的一律不写，宁可少写。
            - 只输出 JSON，不要任何解释，不要代码围栏。
        """.trimIndent()
    }

    /**
     * 用给定的记忆重建画像。成功返回 true。
     *
     * 会阻塞到模型返回，**必须在后台线程调**。
     */
    fun rebuildBlocking(memories: List<String>): Boolean {
        val token = MemoryTelemetry.begin(MemoryTelemetry.Kind.PROFILE)
        var ok = false
        try {
            ok = doRebuild(memories)
        } finally {
            // 失败也要如实写，别在界面上显示「已更新」
            MemoryTelemetry.finish(
                MemoryTelemetry.Kind.PROFILE,
                token,
                if (ok) "已更新" else "没生成",
                failed = !ok,
            )
        }
        return ok
    }

    private fun doRebuild(memories: List<String>): Boolean {
        val usable = memories.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_MEMORIES)
        if (usable.size < 3) {
            Log.i(TAG, "记忆太少（${usable.size} 条），不生成画像")
            return false
        }
        val prompt = usable.joinToString("\n") { "- $it" }
        val raw = llm.completeBlocking(SYSTEM, prompt) ?: run {
            Log.w(TAG, "模型没有返回")
            return false
        }
        val json = extractJson(raw) ?: run {
            Log.w(TAG, "返回不是 JSON：${raw.take(200)}")
            return false
        }
        val ok = MemlocalEngine.setProfile(json.toString())
        Log.i(TAG, if (ok) "画像已更新：${json.keys().asSequence().toList()}" else "写画像失败")
        return ok
    }

    /** 剥掉可能的 ```json 围栏，取出第一个完整 JSON 对象。 */
    private fun extractJson(raw: String): JSONObject? {
        val trimmed = raw.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(trimmed.substring(start, end + 1)) }.getOrNull()
    }
}
