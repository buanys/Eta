package io.github.mangi.eta.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * 用户显式约束账本：与有损摘要分离的受信任投影来源。
 *
 * 不是关键词抽取的产物——只由显式动作写入（工具调用或用户操作），每条带原始来源消息与版本。
 * 投影进当前请求时按版本取 active 条目，压缩候选提交前要核对它们仍在。
 */
@Serializable
@Entity(
    tableName = "context_constraints",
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
        Index(value = ["conversation_id", "active"]),
    ],
)
internal data class ContextConstraintEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    val text: String,
    @ColumnInfo(name = "source_message_id") val sourceMessageId: String,
    @ColumnInfo(name = "source_kind") val sourceKind: String,
    /** 每次撤销/重写递增；投影记录版本以便追溯。 */
    val version: Int = 1,
    val active: Boolean = true,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
