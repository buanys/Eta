package io.github.mangi.eta.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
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
 * 进行中的事：对方生活里那些有「后来呢」的事，以及它自己在追的事。
 *
 * 这是「接得上」的全部来源——记住事实很容易，记住「面试在下周三」「猫的事还没定」
 * 才是活人。`nextCheckAt` 到期才会被拿出来问，问过就推到下一个窗口，不会反复念叨。
 */
@Entity(
    tableName = "persona_threads",
    indices = [Index(value = ["status", "next_check_at"]), Index(value = ["owner"])],
)
internal data class PersonaThreadEntity(
    @PrimaryKey val id: String,
    val title: String,
    /** 当前进展的一句话；空表示刚开。 */
    val stage: String = "",
    /** user：对方的事；self：它自己在追的事。 */
    val owner: String = "user",
    /** 到期才值得问一句；0 表示不问。 */
    @ColumnInfo(name = "next_check_at") val nextCheckAt: Long = 0,
    @ColumnInfo(name = "last_asked_at") val lastAskedAt: Long = 0,
    /** open | done | dropped */
    val status: String = "open",
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * 一天一张卡片：晚上整理出来的日记。
 *
 * 标题 + 两三句第一人称 + 一句感受 + 值得回头的片段。
 * 生活区首页就是它——不是"今天数据多少"，是"这一天发生了什么"。
 */
@Entity(tableName = "persona_days")
internal data class PersonaDayEntity(
    /** 按 5 点切日：2026-12-07 */
    @PrimaryKey val day: String,
    val title: String,
    val summary: String,
    val feeling: String = "",
    /** 共同回忆，JSON 数组 */
    @ColumnInfo(name = "moments_json") val momentsJson: String = "[]",
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/** 每周的性格微调。每一步都能查到原因、能撤销。 */
@Entity(tableName = "persona_growth", indices = [Index(value = ["created_at"])])
internal data class PersonaGrowthEntity(
    @PrimaryKey val id: String,
    /** o / c / e / a / n */
    val trait: String,
    @ColumnInfo(name = "before_value") val beforeValue: Double,
    @ColumnInfo(name = "after_value") val afterValue: Double,
    val because: String,
    /** 卡里被加/删的那一条内容；五维变化时为空。 */
    val detail: String = "",
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val undone: Int = 0,
)

/** 它自己读的东西。失败也记一条，`ok = 0`——这是它不编的证据。 */
@Entity(tableName = "persona_notes", indices = [Index(value = ["created_at"])])
internal data class PersonaNoteEntity(
    @PrimaryKey val id: String,
    val topic: String,
    val title: String,
    val url: String = "",
    /** 一句自己的感受 */
    val feeling: String = "",
    /** 值不值得跟对方说，0..1 */
    val share: Double = 0.0,
    val why: String = "",
    /** 1 = 真读到了；0 = 搜索或抓取失败 */
    val ok: Int = 1,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/** 一条命的状态：整块 JSON 一行。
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
