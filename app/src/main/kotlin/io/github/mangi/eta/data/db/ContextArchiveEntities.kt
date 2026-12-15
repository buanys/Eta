package io.github.mangi.eta.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * 一段任务的持久身份。跨 turn、跨 run，不持有消息本体。
 *
 * 状态只由显式事件推进：首次归档打开、用户明确结束才关闭、取消/失败标 interrupted。
 * 不按沉默时长或前台应用变化自动关门——那些阈值还没定。
 */
@Serializable
@Entity(
    tableName = "context_episodes",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("conversation_id"),
        Index(value = ["conversation_id", "status"]),
    ],
)
internal data class ContextEpisodeEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    val status: String,
    @ColumnInfo(name = "opened_at") val openedAt: Long,
    @ColumnInfo(name = "last_activity_at") val lastActivityAt: Long,
    @ColumnInfo(name = "closed_at") val closedAt: Long? = null,
    @ColumnInfo(name = "close_reason") val closeReason: String? = null,
)

/**
 * 一次压缩折叠出来的温层条目：只存摘要与来源指针，不复制原文。
 *
 * 原文权威仍在 conversation_messages / transcript。这里存在的前提是：会话被截断或跨会话
 * 检索时，折进摘要的结论还能按来源指针找回，并且衰减/遗忘有可操作的对象。
 */
@Serializable
@Entity(
    tableName = "context_archive_entries",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ContextEpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episode_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("conversation_id"),
        Index("episode_id"),
        Index("archive_id"),
        Index("status"),
    ],
)
internal data class ContextArchiveEntryEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    @ColumnInfo(name = "episode_id") val episodeId: String,
    /** 压缩归档号（fold-N），与摘要消息里的 archiveId 对应。 */
    @ColumnInfo(name = "archive_id") val archiveId: String,
    val summary: String,
    /** 折叠前缀在原活动历史里的起止下标（不含 system 前缀）。 */
    @ColumnInfo(name = "cursor_start") val cursorStart: Int,
    @ColumnInfo(name = "cursor_end") val cursorEnd: Int,
    @ColumnInfo(name = "covered_user_turns") val coveredUserTurns: Int,
    @ColumnInfo(name = "source_message_count") val sourceMessageCount: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "last_hit_at") val lastHitAt: Long? = null,
    @ColumnInfo(name = "hit_count") val hitCount: Int = 0,
    /** 记忆强度，1.0 为刚记录；随久未命中衰减。 */
    val strength: Double = 1.0,
    /** active / dormant / pruned；只有 pruned 的正文会被清空。 */
    val status: String = STATUS_ACTIVE,
    val pinned: Boolean = false,
    @ColumnInfo(name = "retention_until") val retentionUntil: Long? = null,
    /** 折叠源首尾两条带 messageId 的消息；旧条目没有就留空。 */
    @ColumnInfo(name = "source_first_message_id", defaultValue = "''")
    val sourceFirstMessageId: String = "",
    @ColumnInfo(name = "source_last_message_id", defaultValue = "''")
    val sourceLastMessageId: String = "",
    /** 摘要格式/生成器版本。 */
    @ColumnInfo(name = "generator_version", defaultValue = "1")
    val generatorVersion: Int = 1,
    /** 折叠覆盖的真实用户轮次消息 id（逗号分隔），turn 身份。 */
    @ColumnInfo(name = "covered_turn_ids", defaultValue = "''")
    val coveredTurnIds: String = "",
) {
    companion object {
        const val STATUS_ACTIVE = "active"
        const val STATUS_DORMANT = "dormant"
        const val STATUS_PRUNED = "pruned"
    }
}
