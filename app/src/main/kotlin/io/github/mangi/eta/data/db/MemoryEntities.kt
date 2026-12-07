package io.github.mangi.eta.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 一条带资格的记忆。
 *
 * 资格 = 谁说的（source）+ 多可信（confidence）+ 何时有效（valid_from/to）
 * + 被谁推翻（superseded_by）。
 */
@Entity(
    tableName = "memory_entries",
    indices = [
        Index(value = ["scope", "status"]),
        Index(value = ["scope", "subject"]),
        Index(value = ["valid_to"]),
    ],
)
internal data class MemoryEntryEntity(
    @PrimaryKey val id: String,
    /** main | assistant | roleplay:<id> */
    val scope: String,
    /** fact | preference | constraint | authorization | taboo | inference */
    val kind: String,
    /** 受控词表：user / device / app:x / place:x / topic:x / person:x */
    val subject: String,
    val content: String,
    @ColumnInfo(name = "payload_json") val payloadJson: String = "{}",
    /** 0.0 – 1.0：这条对不对 */
    val confidence: Double,
    /** 0.0 – 1.0：这条要不要紧。与 confidence 分开问 */
    val importance: Double = 0.5,
    /** 基线强度 S0，衰减在读取时算，不落当前值 */
    val strength: Double = 1.0,
    /** 自动失效时间，null = 不自动失效 */
    @ColumnInfo(name = "expires_at") val expiresAt: Long? = null,
    /** 约定类记忆的到期时间；到点时会被拿出来问一句。 */
    @ColumnInfo(name = "due_at") val dueAt: Long? = null,
    /** 1 = 用户锁定：不衰减、不归档、模型不能改 */
    val pinned: Int = 0,
    /** user | model | tool | import */
    val source: String,
    @ColumnInfo(name = "evidence_id") val evidenceId: String? = null,
    /** active | superseded | archived | deleted */
    val status: String,
    @ColumnInfo(name = "valid_from") val validFrom: Long,
    @ColumnInfo(name = "valid_to") val validTo: Long? = null,
    @ColumnInfo(name = "superseded_by") val supersededBy: String? = null,
    /** 乐观锁，每次更新 +1 */
    val revision: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "last_hit_at") val lastHitAt: Long? = null,
    @ColumnInfo(name = "hit_count") val hitCount: Long = 0,
)

/**
 * 记忆的变更事件。
 *
 * 只记「谁在什么时候对哪条做了什么」，不记内容——
 * 删内容时链上只剩事件，这是「可审计」与「可删除」不打架的唯一办法。
 */
@Entity(
    tableName = "memory_audit",
    indices = [Index(value = ["entry_id", "at"])],
)
internal data class MemoryAuditEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "entry_id") val entryId: String,
    /** created | updated | superseded | deleted | confirmed */
    val action: String,
    /** user | model | system */
    val actor: String,
    val at: Long,
    /** 只记原因，不记内容 */
    val note: String? = null,
)

/**
 * 两条记忆之间的联想边。
 *
 * 无向，单行：写入前强制 `a < b`，主键 `(a, b)` 才能去重——两个方向各存一行
 * 会让同一对记忆长出两条独立的边，权重各走各的。
 *
 * 三种来源：`semantic` 同批写入的关联、`hebbian` 共激活强化、`explicit` 显式连边。
 */
@Entity(
    tableName = "memory_edges",
    primaryKeys = ["a", "b"],
    indices = [Index(value = ["a"]), Index(value = ["b"])],
)
internal data class MemoryEdgeEntity(
    val a: String,
    val b: String,
    /** 0.0 – 1.0，赫布强化封顶 1 */
    val w: Double,
    /** semantic | hebbian | explicit */
    val kind: String,
    /** 最近一次触发时间，剪枝按它算「多久没走过」 */
    @ColumnInfo(name = "last_fired") val lastFired: Long,
    @ColumnInfo(name = "fire_count") val fireCount: Long = 0,
) {
    companion object {
        const val KIND_SEMANTIC = "semantic"
        const val KIND_HEBBIAN = "hebbian"
        const val KIND_EXPLICIT = "explicit"
    }
}

/**
 * 剪枝一条边需要的三列：行内定位、权重、触发次数。
 *
 * 单节点赫布边上限要按 `w × log2(1 + fire_count)` 排序，而复合主键 `(a, b)`
 * 没法在一条 DELETE 里按对删除——所以定位改用 rowid。
 */
internal data class MemoryEdgeRank(
    @ColumnInfo(name = "rowid") val rowid: Long,
    val w: Double,
    @ColumnInfo(name = "fire_count") val fireCount: Long,
)

/** 按状态的条目计数。不是实体，只是查询结果的投影。 */
internal data class StatusCount(
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "cnt") val cnt: Int,
)
