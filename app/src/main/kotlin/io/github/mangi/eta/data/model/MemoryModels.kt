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
    ;

    companion object {
        fun fromWire(value: String): MemoryKind =
            entries.firstOrNull { it.wire == value } ?: INFERENCE
    }
}

/** 记忆的来源。决定置信度上限，也是冲突时判断「谁该让步」的依据。 */
enum class MemorySource(val wire: String) {
    USER("user"),
    MODEL("model"),
    TOOL("tool"),
    IMPORT("import"),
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
    val isExpired: Boolean get() = validTo != null

    companion object {
        const val STATUS_ACTIVE = "active"
        const val STATUS_SUPERSEDED = "superseded"
        const val STATUS_ARCHIVED = "archived"
        const val STATUS_DELETED = "deleted"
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
}
