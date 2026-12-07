package io.github.mangi.eta.agent.memory

import android.content.Context
import io.github.mangi.eta.data.db.MemoryDatabase

/**
 * 记忆的离线维护：启动时跑一次，不需要定时任务。
 *
 * 三件事：
 * - `superseded` 超过 30 天的，清空内容转 `archived`——它已经不成立了，
 *   留着正文只是让库变大。
 * - 已过期超过 30 天的，同样处理。`expires_at` 到期只是「不再注入」，
 *   内容还要留一段时间给人回看。
 * - 睡眠周期：删掉又轻（w < 0.05）又 90 天没走过的联想边。
 *   边只影响联想，删错了顶多少一条「顺带想起」，不会丢记忆。
 *
 * 归档不碰 `pinned`：用户手写的条目不该被离线任务悄悄清掉。
 * 剪边只看权重和触发时间，不看条目状态——边本来就没有锁定这回事。
 */
internal object MemoryMaintenance {

    private const val ARCHIVE_AFTER_DAYS = 30L

    /** 边的剪枝窗口比条目长：联想本来就不常走，三个月没走过才算废。 */
    private const val EDGE_PRUNE_DAYS = 90L
    private const val WEAK_EDGE_WEIGHT = 0.05
    private const val DORMANT_RETENTION = 0.05
    private const val DAY_MS = 86_400_000L

    suspend fun run(context: Context) {
        val dao = MemoryDatabase.get(context).memoryDao()
        val now = System.currentTimeMillis()
        val cutoff = now - ARCHIVE_AFTER_DAYS * DAY_MS
        runCatching { dao.archiveSuperseded(cutoff, now) }
        runCatching { dao.archiveExpired(cutoff, now) }
        runCatching { dao.pruneWeakEdges(WEAK_EDGE_WEIGHT, now - EDGE_PRUNE_DAYS * DAY_MS) }
        runCatching {
            // 留存掉到 0.05 以下：先转 dormant，不删内容，命中一次就复活。
            val dim = dao.activeUnpinned()
                .filter { it.importance < 1.0 }
                .filter {
                    MemoryStrength.current(
                        kind = it.kind,
                        strength = it.strength,
                        createdAt = it.createdAt,
                        lastHitAt = it.lastHitAt,
                        now = now,
                    ) < DORMANT_RETENTION
                }
                .map { it.id }
            if (dim.isNotEmpty()) dao.markDormant(dim, now)
        }
    }
}
