package io.github.mangi.eta.agent.persona.life

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 它的一条命：所有「此刻」都收在这一个对象里，落成 `persona_life` 的一行 JSON。
 *
 * 为什么不摊成列：这一层字段会一直长（心情、关系、日程、预算、会话摘要、提出去的话），
 * 每加一个就写一条迁移，代价全花在管道上。JSON 里加字段只要给默认值，
 * 旧数据读出来自动补齐。真正的历史不靠这行，靠只追加的事件流。
 *
 * 命名对齐 dsh-nook 的 state.json，方便对着源码看。
 */
@Serializable
internal data class PersonaLife(
    val version: Int = VERSION,
    val mood: Mood = Mood(),
    val bond: Bond = Bond(),
    val settings: LifeSettings = LifeSettings(),
    val schedule: Schedule = Schedule(),
    val budget: Budget = Budget(),
    val outreach: Outreach = Outreach(),
    /** 每个会话最后一次说了什么，用来接上「上次聊到哪」。 */
    val sessions: Map<String, SessionBrief> = emptyMap(),
    val lastUserAt: Long = 0,
    /** 第一次打开的那天，用来算「相处了几天」。 */
    val firstSeenAt: Long = 0,
    /** 最近一次助理线对话；看门狗靠它判断「这个人在用助理」，没在用过就不做后台。 */
    val lastAssistantAt: Long = 0,
    /** 非助理会话最近的活动，用来判断「对方在忙」。 */
    val lastWorkActivityAt: Long = 0,
    /** 最近一次说话属于哪一天（按 5 点切日），用来算「今天说过话」。 */
    val lastTalkDay: String = "",
    /** 上一轮对话留下的、只生效一次的一句提醒。 */
    val reminder: String = "",

    /** 表达：八种回法的偏好与上一轮用过的那一种。 */
    val expression: Expression = Expression(),
) {
    companion object {
        const val VERSION = 1
    }
}

/** 此刻的心情。连续量内部算，对外只给一个词和一句原因。 */
@Serializable
internal data class Mood(
    val valence: Double = 0.2,
    val arousal: Double = 0.4,
    val energy: Double = 0.7,
    val label: String = "平静",
    val reason: String = "",
    val at: Long = 0,
)

/**
 * 关系不是一条线，是一堆带天数的修正项。
 *
 * 正项累加成亲密度，负项累加成心结；每项按自己的天数线性淡出。
 * 阶段只升不降——一次糟糕的对话不该把关系打回上一级。
 */
@Serializable
internal data class Bond(
    val mods: List<BondMod> = emptyList(),
    val stage: Int = 0,
    val stageAt: Long = 0,
    val intimacy: Double = 0.0,
)

@Serializable
internal data class BondMod(
    val kind: String,
    val value: Double,
    val days: Int,
    val at: Long,
    val reason: String = "",
    val forgiven: Boolean = false,
)

@Serializable
internal data class LifeSettings(
    val enabled: Boolean = true,
    /** low / medium / high */
    val outreach: String = "medium",
    val sleepStart: String = "00:30",
    val sleepEnd: String = "08:30",
    val respectWork: Boolean = true,
    val explore: Boolean = true,
    /** 每天后台模型调用的上限，超了只做纯代码的事。 */
    val dailyBudgetCalls: Int = 40,
)

@Serializable
internal data class Schedule(
    val explore: Long = 0,
    val consolidate: Long = 0,
    val growth: Long = 0,
)

@Serializable
internal data class Budget(
    val day: String = "",
    val calls: Int = 0,
)

@Serializable
internal data class Outreach(
    val tasks: List<OutreachTask> = emptyList(),
    val lastSentAt: Long = 0,
    val unanswered: Int = 0,
    val sentDay: String = "",
    val sentCount: Int = 0,
)

@Serializable
internal data class OutreachTask(
    val id: String,
    /** thread / promise / note / miss */
    val kind: String,
    val ref: String,
    val brief: String,
    /** planned / delivering / delivered / silent / skipped / withdrawn */
    val status: String,
    val createdAt: Long,
    val angle: String = "",
    val deliveredAt: Long = 0,
    val settledAt: Long = 0,
    val replied: Boolean = false,
    val reason: String = "",
)

@Serializable
internal data class SessionBrief(
    val lastAt: Long = 0,
    val lastUser: String = "",
    val lastReply: String = "",
    val previousReply: String = "",
    val previousStrategy: String? = null,
    val pendingUsers: List<PendingUser> = emptyList(),
    val phrasesUsed: List<String> = emptyList(),
)

@Serializable
internal data class PendingUser(val text: String, val eventId: Long)

/**
 * 表达偏好：哪种回法更像她。
 *
 * 只记分数与上一轮用过的那一种——具体说出来的话由模型现编，
 * 这里管的是「偏向同情、还是偏向调侃」。
 */
@Serializable
internal data class Expression(
    val prefs: Map<String, Double> = emptyMap(),
    val lastStrategy: String = "",
)

/** JSON 编解码。未知字段忽略，默认值全写，旧版本读新文件不会炸。 */
internal object PersonaLifeCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(life: PersonaLife): String = json.encodeToString(PersonaLife.serializer(), life)

    fun decode(raw: String): PersonaLife? = runCatching {
        json.decodeFromString(PersonaLife.serializer(), raw)
    }.getOrNull()
}
