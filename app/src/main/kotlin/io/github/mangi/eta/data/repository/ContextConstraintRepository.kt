package io.github.mangi.eta.data.repository

import io.github.mangi.eta.data.db.ContextConstraintDao
import io.github.mangi.eta.data.db.ContextConstraintEntity
import java.util.UUID

/**
 * 显式约束账本。只接受显式写入：来源消息 id 必须给，version 由撤销递增。
 * 不提供任何从文本猜约束的入口。
 */
internal class ContextConstraintRepository(
    private val dao: ContextConstraintDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun add(
        conversationId: String,
        text: String,
        sourceMessageId: String,
        sourceKind: String = SOURCE_USER_MESSAGE,
    ): String? {
        val trimmed = text.trim()
        if (conversationId.isBlank() || trimmed.isEmpty()) return null
        if (sourceMessageId.isBlank()) return null
        val timestamp = now()
        val existing = dao.activeFor(conversationId).firstOrNull { it.text == trimmed }
        val entity = existing?.copy(updatedAt = timestamp) ?: ContextConstraintEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            text = trimmed,
            sourceMessageId = sourceMessageId,
            sourceKind = sourceKind,
            version = 1,
            active = true,
            createdAt = timestamp,
            updatedAt = timestamp,
        )
        dao.upsert(entity)
        return entity.id
    }

    suspend fun remove(conversationId: String, id: String): Boolean =
        dao.deactivate(id, conversationId, now()) > 0

    suspend fun active(conversationId: String): List<ContextConstraintEntity> =
        dao.activeFor(conversationId)

    suspend fun activeTexts(conversationId: String): List<String> =
        dao.activeFor(conversationId).map { it.text }

    companion object {
        const val SOURCE_USER_MESSAGE = "user_message"
    }
}
