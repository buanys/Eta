package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.persona.PersonaDigest
import io.github.mangi.eta.agent.persona.PersonaHints
import io.github.mangi.eta.data.model.MemoryDraft
import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource

/**
 * 把每轮抽取出来的记忆操作落到 `memory.db` 的助理作用域。
 *
 * 三条规矩：
 * 1. 它自己的经历与看法只能由它自己写（`source = self`），别的来源写这两类一定是在编。
 * 2. 「不成立了」不是删除，是把状态改成 invalid；「别提了」是 sealed。历史要留着。
 * 3. 任何一条失败都不影响其他条，也不影响本轮回复——记忆是加分项。
 */
internal class PersonaMemoryBridge(
    private val memories: MemoryRepository,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    suspend fun apply(ops: List<PersonaDigest.MemoryOp>) {
        for (op in ops) {
            runCatching { applyOne(op) }
        }
    }

    private suspend fun applyOne(op: PersonaDigest.MemoryOp) {
        when (op.op) {
            "add" -> memories.add(draftFor(op))
            "update" -> findTarget(op.content)?.let { target ->
                memories.update(
                    id = target.id,
                    expectedRevision = target.revision,
                    content = op.content,
                    confidence = confidenceOf(op),
                    importance = op.importance,
                    actor = sourceOf(op),
                )
            }
            "invalidate" -> findTarget(op.content)?.let {
                memories.setStatus(it.id, MemoryEntry.STATUS_INVALID, sourceOf(op))
            }
            "seal" -> findTarget(op.content)?.let {
                memories.setStatus(it.id, MemoryEntry.STATUS_SEALED, sourceOf(op))
            }
        }
    }

    private fun draftFor(op: PersonaDigest.MemoryOp) = MemoryDraft(
        kind = MemoryKind.fromWire(op.kind),
        subject = "user",
        content = op.content,
        confidence = confidenceOf(op),
        source = sourceOf(op),
        importance = op.importance,
    )

    private fun sourceOf(op: PersonaDigest.MemoryOp): MemorySource = when (op.source) {
        "self" -> MemorySource.SELF
        "inferred" -> MemorySource.MODEL
        else -> MemorySource.USER
    }

    private fun confidenceOf(op: PersonaDigest.MemoryOp): Double = when (op.source) {
        "self" -> 0.85
        "inferred" -> 0.5
        else -> 0.9
    }

    /** 用内容找回原条目：真的不成句就放弃，不猜。 */
    private suspend fun findTarget(content: String): MemoryEntry? {
        val candidates = runCatching { memories.search(content, limit = 8) }.getOrDefault(emptyList())
        return candidates.firstOrNull {
            PersonaHints.similarTitle(it.content, content) || it.content in content || content in it.content
        }
    }
}
