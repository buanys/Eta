package io.github.mangi.eta.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 个人助理的人格独立成库（`persona.db`），和 `eta.db`、`memory.db` 并列。
 *
 * 理由：人格是「它是谁」，角色卡是「它演谁」，生命周期不同；混表迟早分不清。
 * 独立成库也让损坏隔离成立——人格库打不开时整层降级为默认人格，不阻断对话。
 *
 * 单行表用固定主键 0，避免「多条状态谁是当前」这种问题。
 */
@Entity(tableName = "persona_profile")
internal data class PersonaProfileEntity(
    @PrimaryKey val id: Int = SINGLETON,
    /** 人格卡 JSON，结构见设计文档第二节。 */
    val json: String,
    val version: Int = 1,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    companion object {
        const val SINGLETON = 0
    }
}

@Entity(tableName = "persona_state")
internal data class PersonaStateEntity(
    @PrimaryKey val id: Int = SINGLETON,
    /** −1..1 */
    val valence: Double,
    /** 0..1 */
    val arousal: Double,
    /** 0..1 */
    val energy: Double,
    /** 0..1，慢变量：对数增长 + 每日衰减 */
    val trust: Double,
    /** 0..1，慢变量：随交互饱和 */
    val familiarity: Double,
    /** 状态的原因，逐字保留，例如「用户说我死板」。 */
    @ColumnInfo(name = "last_reason") val lastReason: String = "",
    @ColumnInfo(name = "last_event_at") val lastEventAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** 上次顺带主动开口的时间；0 表示还没开过口。 */
    @ColumnInfo(name = "proactive_at") val proactiveAt: Long = 0,
    /** 主动之后被忽略的连续次数，满两次进冷却。 */
    @ColumnInfo(name = "ignored_streak") val ignoredStreak: Int = 0,
    /** 冷却截止时间；冷却期内自主轴直接沉默。 */
    @ColumnInfo(name = "cooldown_until") val cooldownUntil: Long = 0,
    /** 累计主动开口次数，只用来自省，不参与打分。 */
    @ColumnInfo(name = "proactive_count") val proactiveCount: Int = 0,
) {
    companion object {
        const val SINGLETON = 0
    }
}

@Entity(tableName = "persona_expressions", indices = [androidx.room.Index("scope")])
internal data class PersonaExpressionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    /** user / assistant / shared */
    val kind: String,
    /** main / assistant / roleplay:<id> */
    val scope: String,
    val weight: Double,
    val hits: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "last_hit_at") val lastHitAt: Long? = null,
)

/** 最近若干条状态变化，用来解释「它为什么现在这样」。只追加，不改写。 */
@Entity(
    tableName = "persona_events",
    indices = [
        androidx.room.Index("created_at"),
        androidx.room.Index("kind"),
    ],
)
internal data class PersonaEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** chat.user / chat.assistant / explore.read / outreach.delivered / affect / memory.add … */
    val kind: String,
    /** 事件内容，JSON；解释状态时要用到原文。 */
    @ColumnInfo(name = "delta_json") val dataJson: String = "{}",
    /** 一句话摘要，便于人看。 */
    val reason: String = "",
    @ColumnInfo(name = "session_id") val sessionId: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * 一条命的状态：整块 JSON 一行。
 *
 * 不摊成列，是因为这一层会一直长（心情、关系、日程、预算、会话摘要、提出去的话）；
 * JSON 里加字段只要给默认值，旧数据读出来自动补齐。历史不靠这行，靠事件流。
 */
@Entity(tableName = "persona_life")
internal data class PersonaLifeEntity(
    @PrimaryKey val id: Int = SINGLETON,
    val json: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    companion object {
        const val SINGLETON = 0
    }
}
