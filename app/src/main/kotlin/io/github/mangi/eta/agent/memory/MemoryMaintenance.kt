package io.github.mangi.eta.agent.memory

import android.content.Context
import io.github.mangi.eta.data.db.MemoryDatabase

/**
 * 记忆的离线维护：启动时跑一次，不需要定时任务。
 *
 * 两件事：
 * - `superseded` 超过 30 天的，清空内容转 `archived`——它已经不成立了，
 *   留着正文只是让库变大。
 * - 已过期超过 30 天的，同样处理。`expires_at` 到期只是「不再注入」，
 *   内容还要留一段时间给人回看。
 *
 * 归档不碰 `pinned`：用户手写的条目不该被离线任务悄悄清掉。
 */
internal object MemoryMaintenance {

    private const val ARCHIVE_AFTER_DAYS = 30L
    private const val DAY_MS = 86_400_000L

    suspend fun run(context: Context) {
        val dao = MemoryDatabase.get(context).memoryDao()
        val now = System.currentTimeMillis()
        val cutoff = now - ARCHIVE_AFTER_DAYS * DAY_MS
        runCatching { dao.archiveSuperseded(cutoff, now) }
        runCatching { dao.archiveExpired(cutoff, now) }
    }
}
