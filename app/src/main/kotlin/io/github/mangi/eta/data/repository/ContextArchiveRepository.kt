package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.context.AgentEpisodePolicy
import io.github.mangi.eta.agent.context.ContextArchiveDecay
import io.github.mangi.eta.data.db.ContextArchiveDao
import io.github.mangi.eta.data.db.ContextArchiveEntryEntity
import io.github.mangi.eta.data.db.ContextEpisodeEntity
import java.util.UUID

/**
 * 温层归档的读写入口。
 *
 * 写入只发生在压缩提交成功之后；召回按强度与命中历史排序；衰减是软降级，正文只在
 * pruned 时清空，来源指针与计数一直保留，所以恢复得回来。
 */
internal class ContextArchiveRepository(
    private val dao: ContextArchiveDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class ArchiveRecord(
        val archiveId: String,
        val summary: String,
        val cursorStart: Int,
        val cursorEnd: Int,
        val coveredUserTurns: Int,
        val sourceMessageCount: Int,
        val sourceFirstMessageId: String = "",
        val sourceLastMessageId: String = "",
        val generatorVersion: Int = 1,
        val coveredTurnIds: String = "",
    )

    /** 召回结果：带来源与状态，调用方不得把它当权威原文。 */
    data class Hit(
        val id: String,
        val conversationId: String,
        val episodeId: String,
        val archiveId: String,
        val summary: String,
        val cursorStart: Int,
        val cursorEnd: Int,
        val coveredUserTurns: Int,
        val createdAt: Long,
        val status: String,
        val pinned: Boolean,
        val hitCount: Int,
        val sourceFirstMessageId: String,
        val sourceLastMessageId: String,
        val generatorVersion: Int,
        val coveredTurnIds: String,
    )

    /**
     * 记录一次压缩折叠。同一 archiveId 重复写入按幂等处理（REPLACE 主键由 archiveId 派生）。
     */
    suspend fun recordCompaction(
        conversationId: String,
        record: ArchiveRecord,
    ): String {
        val timestamp = now()
        val latest = dao.latestEpisode(conversationId)
        val episode = latest?.takeIf {
            it.status == EPISODE_OPEN || it.status == EPISODE_IDLE || it.status == EPISODE_INTERRUPTED
        }?.let { existing ->
            // 中断/空闲之后的继续：回到 open，表示同一段任务被续上。
            existing.copy(status = EPISODE_OPEN, closedAt = null, closeReason = null)
        } ?: ContextEpisodeEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            status = EPISODE_OPEN,
            openedAt = timestamp,
            lastActivityAt = timestamp,
        )
        dao.upsertEpisode(episode.copy(lastActivityAt = timestamp))
        val entryId = "$conversationId:${record.archiveId}"
        dao.upsertEntry(
            ContextArchiveEntryEntity(
                id = entryId,
                conversationId = conversationId,
                episodeId = episode.id,
                archiveId = record.archiveId,
                summary = record.summary,
                cursorStart = record.cursorStart,
                cursorEnd = record.cursorEnd,
                coveredUserTurns = record.coveredUserTurns,
                sourceMessageCount = record.sourceMessageCount,
                createdAt = timestamp,
                sourceFirstMessageId = record.sourceFirstMessageId,
                sourceLastMessageId = record.sourceLastMessageId,
                generatorVersion = record.generatorVersion,
                coveredTurnIds = record.coveredTurnIds,
            ),
        )
        return entryId
    }

    /** 关键词/子串召回，按衰减权重排序。命中会计入命中历史。 */
    suspend fun search(
        query: String,
        conversationId: String? = null,
        limit: Int = DEFAULT_LIMIT,
    ): List<Hit> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val candidates = dao.searchBySummary(trimmed, conversationId, limit * 4)
            .sortedByDescending(ContextArchiveDecay::rankScore)
            .take(limit)
        if (candidates.isEmpty()) return emptyList()
        val timestamp = now()
        candidates.forEach { entry ->
            dao.markHit(entry.id, timestamp, ContextArchiveDecay.strengthAfterHit(entry.strength))
        }
        return candidates.map { it.toHit() }
    }

    /** 会话内最近的温层条目，不做关键词过滤。 */
    suspend fun recent(conversationId: String, limit: Int = DEFAULT_LIMIT): List<Hit> =
        dao.entriesForConversation(conversationId)
            .filter { it.status != ContextArchiveEntryEntity.STATUS_PRUNED }
            .sortedByDescending(ContextArchiveDecay::rankScore)
            .take(limit)
            .map { it.toHit() }

    /** 执行一次衰减。返回被改动条数与本次新降到 pruned 的条数。 */
    suspend fun applyDecay(policy: ContextArchiveDecay.Policy): DecayReport {
        if (!policy.enabled) return DecayReport(0, 0)
        val timestamp = now()
        var changed = 0
        var pruned = 0
        dao.allLiveEntries().forEach { entry ->
            val decision = ContextArchiveDecay.evaluate(entry, timestamp, policy) ?: return@forEach
            dao.applyDecay(entry.id, decision.strength, decision.status, decision.clearSummary)
            changed++
            if (decision.status == ContextArchiveEntryEntity.STATUS_PRUNED &&
                entry.status != ContextArchiveEntryEntity.STATUS_PRUNED
            ) {
                pruned++
            }
        }
        return DecayReport(changed, pruned)
    }

    data class DecayReport(val changed: Int, val pruned: Int)

    /** 撤销一次衰减或遗忘：回到 active、强度复位。 */
    suspend fun restore(entryId: String): Boolean {
        val entry = dao.entry(entryId) ?: return false
        val restored = ContextArchiveDecay.restored(entry)
        dao.setStatus(restored.id, restored.status, restored.strength, restored.pinned)
        return true
    }

    suspend fun setPinned(entryId: String, pinned: Boolean): Boolean {
        val entry = dao.entry(entryId) ?: return false
        dao.setStatus(entry.id, entry.status, entry.strength, pinned)
        return true
    }

    /** 会话被删除时调用；FK CASCADE 之外再显式清一遍，避免外键未启用的旧库留残。 */
    suspend fun deleteConversation(conversationId: String) {
        dao.deleteEntries(conversationId)
        dao.deleteEpisodes(conversationId)
    }

    /** 明确结束一段 episode；不因沉默或环境变化自动调用。 */
    suspend fun closeEpisode(conversationId: String, reason: String) {
        applySignal(conversationId, AgentEpisodePolicy.Signal.USER_ENDS, reason)
    }

    /**
     * 按显式信号推进 episode 状态。返回是否真的发生了变化。
     * S1–S5 这类候选信号会走到 policy 并被判为“不变化”，绝不会关闭活跃任务。
     */
    suspend fun applySignal(
        conversationId: String,
        signal: AgentEpisodePolicy.Signal,
        reason: String? = null,
    ): Boolean {
        val episode = dao.latestEpisode(conversationId) ?: return false
        val current = AgentEpisodePolicy.fromWire(episode.status)
        val next = AgentEpisodePolicy.next(current, signal) ?: return false
        val timestamp = now()
        dao.upsertEpisode(
            episode.copy(
                status = next.wire,
                closedAt = if (next == AgentEpisodePolicy.Status.CLOSED) timestamp else null,
                closeReason = if (next == AgentEpisodePolicy.Status.CLOSED) reason else null,
                lastActivityAt = timestamp,
            ),
        )
        return true
    }

    private fun ContextArchiveEntryEntity.toHit() = Hit(
        id = id,
        conversationId = conversationId,
        episodeId = episodeId,
        archiveId = archiveId,
        summary = summary,
        cursorStart = cursorStart,
        cursorEnd = cursorEnd,
        coveredUserTurns = coveredUserTurns,
        createdAt = createdAt,
        status = status,
        pinned = pinned,
        hitCount = hitCount,
        sourceFirstMessageId = sourceFirstMessageId,
        sourceLastMessageId = sourceLastMessageId,
        generatorVersion = generatorVersion,
        coveredTurnIds = coveredTurnIds,
    )

    private companion object {
        const val DEFAULT_LIMIT = 5
        const val EPISODE_OPEN = "open"
        const val EPISODE_IDLE = "idle"
        const val EPISODE_CLOSED = "closed"
        const val EPISODE_INTERRUPTED = "interrupted"
    }
}
