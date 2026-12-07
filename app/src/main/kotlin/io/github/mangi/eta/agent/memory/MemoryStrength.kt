package io.github.mangi.eta.agent.memory

import io.github.mangi.eta.data.model.MemoryClass
import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.memoryClass
import kotlin.math.exp

/**
 * 记忆强度：读时衰减。
 *
 * `strength` 字段存的是基线 S0，不存当前值——否则每轮都要写一遍库。
 * 当前值 = S0 × e^(−Δt/τ)，Δt 取上次**实际使用**（没用过则取创建时间）。
 *
 * τ 按 kind 分：规矩不衰减。规矩的效力来自用户授权，不是来自被使用；
 * 三个月没提「不许动支付」不代表它失效了。衰减到阈值以下就不再参与过滤，
 * 等于让禁忌自己过期，那是安全边界塌了。
 */
internal object MemoryStrength {

    private const val DAY_MS = 86_400_000.0

    /** 低于这个强度且重要性不够，就不再主动注入（仍可检索）。 */
    const val FORGET_THRESHOLD = 0.2

    /** 重要性到这条线以上的，再淡也继续注入。 */
    const val IMPORTANCE_FLOOR = 0.5

    /** null = 不衰减。 */
    fun tauDays(kind: MemoryKind): Double? = when (kind) {
        MemoryKind.AUTHORIZATION, MemoryKind.CONSTRAINT, MemoryKind.TABOO -> null
        MemoryKind.PROMISE -> null
        MemoryKind.MOMENT -> 180.0
        MemoryKind.FACT -> 90.0
        MemoryKind.EVENT -> 60.0
        MemoryKind.SELF -> 60.0
        MemoryKind.PREFERENCE -> 45.0
        MemoryKind.OPINION -> 30.0
        MemoryKind.INFERENCE -> 14.0
    }

    fun current(entry: MemoryEntry, now: Long): Double {
        val tau = tauDays(entry.kind) ?: return entry.strength
        val base = entry.lastHitAt ?: entry.createdAt
        val days = (now - base).coerceAtLeast(0L) / DAY_MS
        return entry.strength * exp(-days / tau)
    }

    /** 实体投影版：维护任务只拿得到原始字段，用同一套公式算留存。 */
    fun current(kind: String, strength: Double, createdAt: Long, lastHitAt: Long?, now: Long): Double {
        val tau = tauDays(MemoryKind.fromWire(kind)) ?: return strength
        val base = lastHitAt ?: createdAt
        val days = (now - base).coerceAtLeast(0L) / DAY_MS
        return strength * exp(-days / tau)
    }

    /** 逻辑遗忘：不注入，但条目还在，问到仍能搜到。 */
    fun forgotten(entry: MemoryEntry, now: Long): Boolean {
        if (entry.pinned != 0) return false
        if (entry.kind.memoryClass == MemoryClass.RULE) return false
        return current(entry, now) < FORGET_THRESHOLD && entry.importance < IMPORTANCE_FLOOR
    }
}
