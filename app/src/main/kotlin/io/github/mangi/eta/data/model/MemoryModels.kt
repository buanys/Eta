package io.github.mangi.eta.data.model

/** 记忆的六种类型。类型决定谁能写、置信度上限、以及读取时的用途。 */
enum class MemoryKind(val wire: String) {
    /** 客观事实，可验证 */
    FACT("fact"),

    /** 用户偏好 */
    PREFERENCE("preference"),

    /** 约束条件：时间、地点、能力 */
    CONSTRAINT("constraint"),

    /** 授权范围：可以做，但只到某边界 */
    AUTHORIZATION("authorization"),

    /** 永远不要做 / 提。不是知识，是闸 */
    TABOO("taboo"),

    /** 模型推断或暂时假设 */
    INFERENCE("inference"),

    /** 发生过的事 */
    EVENT("event"),

    /** 说好要做的事，带到期时间 */
    PROMISE("promise"),

    /** 共同回忆：值得回头提一句的片段 */
    MOMENT("moment"),

    /** 它自己的经历：读过的、做过的 */
    SELF("self"),

    /** 它自己的看法：对某件事的判断，允许被后来的事改变 */
    OPINION("opinion"),
    ;

    companion object {
        fun fromWire(value: String): MemoryKind =
            entries.firstOrNull { it.wire == value } ?: INFERENCE
    }
}

/** 凭据类型：决定衰减、失效与迁移规则。由 [MemoryKind] 派生，不单独落库，避免两份真相。 */
enum class MemoryClass(val wire: String) {
    /** 用户立的规矩：不衰减，只有用户能撤销 */
    RULE("rule"),

    /** 观察到的内容：会变淡，会被新观察取代 */
    OBSERVATION("observation"),

    /** 模型的猜测：寿命最短，必须被确认或过期 */
    GUESS("guess"),
}

/** 按 kind 取默认重要性：授权的都重要，推断的都是猜的。 */
val MemoryKind.defaultImportance: Double
    get() = when (this) {
        MemoryKind.AUTHORIZATION, MemoryKind.TABOO -> 1.0
        MemoryKind.CONSTRAINT, MemoryKind.PROMISE, MemoryKind.MOMENT -> 0.8
        MemoryKind.FACT, MemoryKind.PREFERENCE -> 0.7
        MemoryKind.EVENT, MemoryKind.SELF -> 0.6
        MemoryKind.OPINION -> 0.5
        MemoryKind.INFERENCE -> 0.4
    }

/** 按 kind 取凭据类型。 */
val MemoryKind.memoryClass: MemoryClass
    get() = when (this) {
        MemoryKind.AUTHORIZATION, MemoryKind.CONSTRAINT, MemoryKind.TABOO -> MemoryClass.RULE
        MemoryKind.FACT, MemoryKind.PREFERENCE, MemoryKind.EVENT, MemoryKind.PROMISE,
        MemoryKind.MOMENT, MemoryKind.SELF -> MemoryClass.OBSERVATION
        MemoryKind.OPINION, MemoryKind.INFERENCE -> MemoryClass.GUESS
    }

/** 记忆的来源。决定置信度上限，也是冲突时判断「谁该让步」的依据。 */
enum class MemorySource(val wire: String) {
    USER("user"),
    MODEL("model"),
    TOOL("tool"),
    IMPORT("import"),

    /** 它自己的经历与看法：读到的、做过的、想明白的。 */
    SELF("self"),
    ;

    companion object {
        fun fromWire(value: String): MemorySource =
            entries.firstOrNull { it.wire == value } ?: MODEL
    }
}

/** 一条记忆。 */
internal data class MemoryEntry(
    val id: String,
    val scope: String,
    val kind: MemoryKind,
    val subject: String,
    val content: String,
    val payloadJson: String,
    val confidence: Double,
    val importance: Double = 0.5,
    val strength: Double = 1.0,
    val expiresAt: Long? = null,
    /** 约定类记忆的到期时间。 */
    val dueAt: Long? = null,
    val pinned: Int = 0,
    val source: MemorySource,
    val evidenceId: String?,
    val status: String,
    val validFrom: Long,
    val validTo: Long?,
    val supersededBy: String?,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val lastHitAt: Long?,
    val hitCount: Long,
) {
    val isActive: Boolean get() = status == STATUS_ACTIVE

    /** 到点失效：与 status 无关，由读取时判定。 */
    fun expiredAt(now: Long): Boolean = expiresAt != null && expiresAt <= now

    companion object {
        const val STATUS_ACTIVE = "active"
        const val STATUS_SUPERSEDED = "superseded"
        const val STATUS_ARCHIVED = "archived"
        const val STATUS_DELETED = "deleted"

        /** 不再成立：对方改主意了。历史要留着，但不再注入。 */
        const val STATUS_INVALID = "invalid"

        /** 封存：对方说过不想再提；除非对方先开口，否则不主动碰。 */
        const val STATUS_SEALED = "sealed"
    }
}

/** 待写入的记忆。还没有资格，要先过闸门。 */
internal data class MemoryDraft(
    val kind: MemoryKind,
    val subject: String,
    val content: String,
    val confidence: Double,
    val source: MemorySource,
    val evidenceId: String? = null,
    val payloadJson: String = "{}",
    /** 未传时按 kind 取默认（[defaultImportance]），范围外的值直接被拒。 */
    val importance: Double? = null,
    /** 自动失效时间。推断未指定时由写入方补 now + 30 天。 */
    val expiresAt: Long? = null,
    /** 约定类记忆的到期时间。 */
    val dueAt: Long? = null,
    /** 用户明确要求长期保留。模型不能给自己上锁以外的用途。 */
    val pinned: Boolean = false,
    /**
     * 要被本条取代的旧条目。
     *
     * 只有新内容让旧条目不再成立时才传。代码不做语义判断——
     * subject 的粒度是 `user` 这种级别，判断不了两句关于用户的话矛不矛盾。
     */
    val supersedes: List<String> = emptyList(),
)

/** 写入结果。被拒绝时必须说明原因，否则调用方无法修正。 */
internal sealed interface MemoryWriteResult {
    data class Added(val entry: MemoryEntry) : MemoryWriteResult
    data class Updated(val entry: MemoryEntry) : MemoryWriteResult
    data class Rejected(val reason: String) : MemoryWriteResult
}

/** 更新结果。冲突方是谁决定模型该不该重试。 */
internal sealed interface MemoryUpdateResult {
    data class Ok(val entry: MemoryEntry) : MemoryUpdateResult
    data class Conflict(val current: MemoryEntry, val lastActor: String) : MemoryUpdateResult
    data class Missing(val id: String) : MemoryUpdateResult

    /** 条目被用户锁定，模型改不动。 */
    data class Locked(val entry: MemoryEntry) : MemoryUpdateResult
}

/** 删除结果。「不存在」与「被锁定」要分开报，模型才知道下一步怎么办。 */
internal sealed interface MemoryForgetResult {
    data object Ok : MemoryForgetResult
    data class Missing(val id: String) : MemoryForgetResult
    data class Locked(val id: String) : MemoryForgetResult
}

/**
 * 记忆库体检：各状态计数 + 检索索引行数。
 *
 * 它只做一件事——让「迁移跑没跑通、触发器漏没漏」变成一眼能看见的东西。
 * 正常情况下 `ftsRows` 应该等于非 deleted 的条目数；对不上就说明触发器掉了一条，
 * 检索会静默变少，而那是看回答看不出来的。
 */
internal data class MemoryDiagnostics(
    val active: Int = 0,
    val superseded: Int = 0,
    val archived: Int = 0,
    val ftsRows: Int = -1,
) {
    val total: Int get() = active + superseded + archived

    val summary: String
        get() = buildString {
            append("条目 ").append(total)
            append("（有效 ").append(active)
            append(" / 失效 ").append(superseded)
            append(" / 归档 ").append(archived).append("）")
            append(" · 检索索引 ").append(if (ftsRows < 0) "读取失败" else "$ftsRows 行")
        }
}
