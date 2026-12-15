package io.github.mangi.eta.data.repository

import androidx.room.withTransaction
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient.ConversationMessage
import io.github.mangi.eta.agent.roleplay.RoleplayHistoryProjection
import io.github.mangi.eta.agent.roleplay.RoleplayMessageState
import io.github.mangi.eta.data.db.ChunkedTextDao
import io.github.mangi.eta.data.db.ConversationDao
import io.github.mangi.eta.data.db.ConversationEntity
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.openTextStream
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 调用方将创建操作纳入会话保存队列，数据库事务保证前缀和上下文一起提交。 */
internal object ConversationBranchRepository {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private const val PAGE_SIZE = 128

    suspend fun create(
        database: EtaDatabase,
        sourceId: String,
        targetMessageId: String,
        branchId: String,
        title: String,
        now: Long,
    ) = database.withTransaction {
        val dao = database.conversationDao()
        val source = dao.conversation(sourceId) ?: throw ConversationBranchUnavailable()
        check(dao.conversationMetadataRow(branchId) == null) { "conversation_branch_id_exists" }
        val outline = dao.branchMessages(sourceId)
        val target = outline.firstOrNull { it.id == targetMessageId } ?: throw ConversationBranchUnavailable()
        val roleplay = source.revisionsJson.takeIf { it.isNotBlank() }
            ?.let { json.decodeFromString<RoleplayMessageState>(it) } ?: RoleplayMessageState()
        val checkpoint = dao.contextCheckpointRow(sourceId) ?: throw ConversationBranchUnavailable()
        val rawJournal = decodeCheckpoint(dao, sourceId, "journal", checkpoint.journalJson)
            .takeIf { it.isNotEmpty() } ?: throw ConversationBranchUnavailable()
        val journal = ConversationBranchBoundary.resolve(outline, rawJournal, roleplay, targetMessageId)
        val rawHistory = checkpoint.historyJson.takeIf { it.isNotBlank() }?.let { stored ->
            if (stored == checkpoint.journalJson && !stored.startsWith(ChunkedTextDao.REFERENCE_PREFIX)) {
                rawJournal
            } else {
                decodeCheckpoint(dao, sourceId, "history", stored)
            }
        }.orEmpty()
        // 分支点落在摘要之后时保留源对话已压缩的活跃上下文，避免把全量 journal 误恢复给新分支。
        val historyPrefix = rawHistory.takeIf { it.isNotEmpty() }?.let {
            ConversationBranchBoundary.resolveOrNull(outline, it, roleplay, targetMessageId)
        }
        val retainedIds = outline.asSequence().filter { it.sortIndex <= target.sortIndex }.map { it.id }.toSet()
        val transcriptIds = journal.mapTo(mutableSetOf()) { it.messageId }
        val links = roleplay.links.filterKeys { it in retainedIds }
        if (links.values.any { it.transcriptMessageId !in transcriptIds }) throw ConversationBranchUnavailable()
        val revisions = roleplay.revisions.filterKeys { it in links }
        val retainedRoleplay = RoleplayMessageState(links = links, revisions = revisions)
        val history = when {
            source.roleplayJson.isBlank() -> historyPrefix ?: journal
            historyPrefix != null && historyPrefix.any { it.contextSummary } -> historyPrefix
            else -> {
                val changedTranscripts = revisions.keys.mapNotNullTo(mutableSetOf()) { links[it]?.transcriptMessageId }
                val needed = links.filterValues { it.transcriptMessageId in changedTranscripts }.keys
                val contents = buildMap {
                    needed.toList().chunked(PAGE_SIZE).forEach { ids ->
                        dao.messageContents(sourceId, ids).forEach { row ->
                            put(row.id, dao.restoreText("conversation_messages", row.id, "content", row.content))
                        }
                    }
                }
                RoleplayHistoryProjection.project(journal, retainedRoleplay) { id -> revisions[id]?.content ?: contents[id] }
                    ?: throw ConversationBranchUnavailable()
            }
        }
        fun remap(id: String) = ConversationBranchBoundary.remapId(branchId, id)
        val remappedRoleplay = retainedRoleplay.copy(
            links = links.entries.associate { (id, link) -> remap(id) to link.copy(transcriptMessageId = remap(link.transcriptMessageId)) },
            revisions = revisions.entries.associate { (id, revision) -> remap(id) to revision },
        )
        dao.insertConversations(listOf(ConversationEntity(
            id = branchId, title = title, thinkingEnabled = source.thinkingEnabled,
            reasoningEffort = source.reasoningEffort, modelId = source.modelId,
            roleplayJson = source.roleplayJson,
            revisionsJson = if (source.roleplayJson.isBlank()) "" else json.encodeToString(remappedRoleplay),
            createdAt = now, updatedAt = now,
            projectId = source.projectId,
        )))
        dao.updateContextCheckpoint(
            branchId,
            AgentConversationCodec.encodeConversationCheckpoint(history.map { it.copy(messageId = remap(it.messageId)) }),
            AgentConversationCodec.encodeTranscriptForStorage(journal.map { it.copy(messageId = remap(it.messageId)) }),
        )
        var after = -1
        var index = 0
        while (true) {
            val page = dao.branchMessageRows(sourceId, after, target.sortIndex, PAGE_SIZE)
            if (page.isEmpty()) break
            val copies = page.map { stored ->
                val row = dao.restoreMessage(stored)
                row.copy(id = remap(row.id), conversationId = branchId, sortIndex = index++)
            }
            // restore/store 会为新 owner 重建长文本块，不能复制指向源消息的分块引用。
            dao.insertMessages(copies)
            after = page.last().sortIndex
        }
        copyContextArchive(database, sourceId, branchId, retainedIds, now)
    }

    /**
     * 分支把它覆盖到分支点的温层条目复制过去，覆盖了分支点之后轮次的条目整条丢弃——
     * 宁可少了温层，也不能让分支读到它没有执行过的折叠内容。
     */
    private suspend fun copyContextArchive(
        database: EtaDatabase,
        sourceId: String,
        branchId: String,
        retainedIds: Set<String>,
        now: Long,
    ) {
        val archiveDao = database.contextArchiveDao()
        val entries = archiveDao.entriesForConversation(sourceId)
        val keptEntries = entries.filter { entry ->
            val turnIds = entry.coveredTurnIds.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            turnIds.isNotEmpty() && turnIds.all { it in retainedIds }
        }
        val episodeById = archiveDao.allEpisodes()
            .filter { it.conversationId == sourceId }
            .associateBy { it.id }
        val keptEpisodes = keptEntries.mapNotNull { episodeById[it.episodeId] }.distinctBy { it.id }
        val episodeRemap = keptEpisodes.associate { it.id to "episode-$branchId-${it.id}" }
        if (keptEpisodes.isNotEmpty()) {
            archiveDao.insertEpisodes(
                keptEpisodes.map { episode ->
                    episode.copy(
                        id = episodeRemap.getValue(episode.id),
                        conversationId = branchId,
                        lastActivityAt = now,
                    )
                },
            )
        }
        if (keptEntries.isNotEmpty()) {
            fun remapped(id: String) = if (id.isBlank() || id !in retainedIds) "" else ConversationBranchBoundary.remapId(branchId, id)
            archiveDao.insertEntries(
                keptEntries.mapNotNull { entry ->
                    val newEpisodeId = episodeRemap[entry.episodeId] ?: return@mapNotNull null
                    entry.copy(
                        id = "$branchId:${entry.archiveId}",
                        conversationId = branchId,
                        episodeId = newEpisodeId,
                        sourceFirstMessageId = remapped(entry.sourceFirstMessageId),
                        sourceLastMessageId = remapped(entry.sourceLastMessageId),
                        coveredTurnIds = entry.coveredTurnIds.split(',').map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .joinToString(",") { ConversationBranchBoundary.remapId(branchId, it) },
                        hitCount = 0,
                        lastHitAt = null,
                        createdAt = now,
                    )
                },
            )
        }
        val activeConstraints = database.contextConstraintDao().activeFor(sourceId)
        if (activeConstraints.isNotEmpty()) {
            database.contextConstraintDao().insertAll(
                activeConstraints.map { constraint ->
                    constraint.copy(
                        id = "constraint-$branchId-${constraint.id}",
                        conversationId = branchId,
                        sourceMessageId = if (constraint.sourceMessageId in retainedIds) {
                            ConversationBranchBoundary.remapId(branchId, constraint.sourceMessageId)
                        } else {
                            constraint.sourceMessageId
                        },
                        createdAt = now,
                        updatedAt = now,
                    )
                },
            )
        }
    }

    private fun decodeCheckpoint(
        dao: ConversationDao,
        id: String,
        field: String,
        stored: String?,
    ): List<ConversationMessage> {
        if (stored.isNullOrBlank()) return emptyList()
        return dao.openTextStream("conversation_context_checkpoints", id, field, stored).use {
            AgentConversationCodec.decodeTranscript(it)
        }
    }
}
