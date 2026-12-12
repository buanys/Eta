package io.github.mangi.eta.agent.memory

import android.util.Log
import org.json.JSONObject

/**
 * 记忆巩固：把同一件事的多个版本合并成一条。
 *
 * 分工是清楚的——memlocal 负责"哪几条是一类"（算向量 + 聚类），
 * 这里负责"合成什么"（一次 LLM 调用）和"怎么写回"。
 *
 * **顺序不能反**：先写合并后的新条目，写成功才删旧条目。
 * 反过来的话，模型一失败，那几条记忆就凭空消失了。
 */
internal class MemoryConsolidator(
    private val llm: MemoryExtractionClient = MemoryExtractionClient(),
) {

    private companion object {
        const val TAG = "MemoryConsolidate"

        /** 一次最多处理几个簇，防止一口气跑太久。 */
        const val MAX_CLUSTERS = 10

        val SYSTEM = """
            你在合并重复记忆。下面几条记录说的是同一件事的不同版本。
            把它们合成一条，要求：
            - 保留所有不冲突的细节，冲突时以更晚、更具体的那条为准。
            - 写成一句自足的话，不要"用户说"这类转述前缀之外的废话。
            - 不编造原文没有的内容。
            - 只输出合并后的那一句话，不要序号，不要解释。
        """.trimIndent()
    }

    /**
     * 跑一轮巩固。返回实际合并了几个簇。
     *
     * 会阻塞到模型返回，**必须在后台线程调**。
     */
    fun runBlocking(): Int {
        val token = MemoryTelemetry.begin(MemoryTelemetry.Kind.CONSOLIDATE)
        val merged = try {
            doRun()
        } finally {
            // 具体数字在 doRun 里已经打过日志，这里只记完成
            MemoryTelemetry.finish(MemoryTelemetry.Kind.CONSOLIDATE, token, "已合并")
        }
        return merged
    }

    private fun doRun(): Int {
        val raw = MemlocalEngine.consolidationClusters() ?: run {
            Log.w(TAG, "拿不到簇，跳过")
            return 0
        }
        val clusters = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return 0
        if (clusters.length() == 0) {
            Log.i(TAG, "没有需要合并的簇")
            return 0
        }

        var merged = 0
        for (i in 0 until minOf(clusters.length(), MAX_CLUSTERS)) {
            val cluster = clusters.optJSONObject(i) ?: continue
            val ids = cluster.optJSONArray("ids") ?: continue
            val contents = cluster.optJSONArray("contents") ?: continue
            if (ids.length() < 2) continue

            val texts = (0 until contents.length()).mapNotNull { contents.optString(it).takeIf(String::isNotBlank) }
            if (texts.size < 2) continue

            val summary = llm.completeBlocking(SYSTEM, texts.joinToString("\n") { "- $it" })
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (summary == null) {
                Log.w(TAG, "第 $i 簇合并失败，原样保留")
                continue
            }

            // 先写新的，成功了才删旧的。
            //
            // 类型用 semantic 而不是 episodic：聚类池只收 episodic，摘要也是 episodic 的话
            // 下一轮又会被当成簇成员，反复合并——引擎里本来有个 metadata.consolidated 标记
            // 用来防这个，但全仓库没有任何地方写它。
            val written = MemlocalEngine.addMemory(summary, type = "semantic", confidence = 0.95)
            if (!written.success) {
                Log.w(TAG, "第 $i 簇写入失败，原样保留")
                continue
            }
            // add_memory 命中语义去重时（相似度 > 0.85）不是新增，而是覆盖旧条目并返回它的 id。
            // 那个 id 很可能就在簇里——照着删就等于把刚写进去的合并结果删掉。
            val newId = runCatching { JSONObject(written.content).optString("id") }.getOrDefault("")
            for (j in 0 until ids.length()) {
                val id = ids.optString(j)
                if (id.isEmpty() || id == newId) continue
                MemlocalEngine.execute("delete_memory", JSONObject().put("memory_id", id))
            }
            merged++
            Log.i(TAG, "第 $i 簇：${texts.size} 条 → 1 条")
        }
        Log.i(TAG, "巩固完成，合并 $merged 个簇，当前 ${MemlocalEngine.count()} 条")
        return merged
    }
}
