package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.persona.life.Bond
import io.github.mangi.eta.agent.persona.life.Mood
import io.github.mangi.eta.agent.persona.life.PersonaLife
import io.github.mangi.eta.agent.persona.life.PersonaLifeCodec
import io.github.mangi.eta.agent.persona.life.PersonaLifeMath
import io.github.mangi.eta.data.db.PersonaDao
import io.github.mangi.eta.data.db.PersonaEventEntity
import io.github.mangi.eta.data.db.PersonaLifeEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 一条命的读写：读出来、改、写回去，全部串行。
 *
 * 写的顺序有讲究：**先写事件，再写状态**。这样状态永远不会引用一个不存在的事件；
 * 万一中途被杀，下次读到的是"事件比状态新一点"，可以按事件重算，而不是丢事。
 *
 * 状态是缓存、事件是历史。这条边界一破，就会退化成「参数表 + 一坨日志」。
 */
internal class PersonaLifeStore(
    private val dao: PersonaDao,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex = Mutex()

    /** 一次事务里攒的事件，提交时批量落库。 */
    class Sink internal constructor(val now: Long) {
        internal val events = mutableListOf<PersonaEventEntity>()

        fun log(kind: String, dataJson: String = "{}", reason: String = "", sessionId: String? = null) {
            events += PersonaEventEntity(
                kind = kind,
                dataJson = dataJson,
                reason = reason.take(160),
                sessionId = sessionId,
                createdAt = now,
            )
        }
    }

    suspend fun read(): PersonaLife = mutex.withLock { load() }

    /** 读-改-写。`block` 返回新状态；返回同一个对象表示没有变化，不写库。 */
    suspend fun update(
        sessionId: String? = null,
        block: (PersonaLife, Sink) -> PersonaLife,
    ): PersonaLife = mutex.withLock {
        val life = load()
        val sink = Sink(clock())
        val next = block(life, sink).copy()
        if (sink.events.isNotEmpty()) dao.insertEvents(sink.events)
        if (next != life || sink.events.isNotEmpty()) {
            dao.upsertLife(
                PersonaLifeEntity(json = PersonaLifeCodec.encode(next), updatedAt = sink.now),
            )
        }
        next
    }

    private suspend fun load(): PersonaLife {
        val row = dao.life()
        if (row != null) {
            PersonaLifeCodec.decode(row.json)?.let { life ->
                // 老库没有这一项：第一次读到就补上，往后「相处了几天」才不会一直是一天。
                if (life.firstSeenAt == 0L) {
                    val stamped = life.copy(firstSeenAt = clock())
                    dao.upsertLife(
                        PersonaLifeEntity(
                            json = PersonaLifeCodec.encode(stamped),
                            updatedAt = clock(),
                        ),
                    )
                    return stamped
                }
                return life
            }
        }
        val seeded = seed()
        dao.upsertLife(
            PersonaLifeEntity(json = PersonaLifeCodec.encode(seeded), updatedAt = clock()),
        )
        return seeded
    }

    /**
     * 首次启动：把 v2 的 `persona_state` 值搬进新状态，不丢心情。
     *
     * trust 换成亲密度点数：`trust × 40`（原来 trust=1 大致相当「好朋友」）。
     */
    private suspend fun seed(): PersonaLife {
        val base = PersonaLife()
        val legacy = dao.state() ?: return base
        val at = legacy.lastEventAt.takeIf { it > 0 } ?: clock()
        val intimacy = legacy.trust.coerceIn(0.0, 1.0) * 40.0
        return base.copy(
            mood = Mood(
                valence = legacy.valence.coerceIn(-1.0, 1.0),
                arousal = legacy.arousal.coerceIn(0.0, 1.0),
                energy = legacy.energy.coerceIn(0.0, 1.0),
                label = PersonaLifeMath.labelOf(legacy.valence),
                reason = legacy.lastReason,
                at = at,
            ),
            bond = Bond(
                stage = PersonaLifeMath.stageOf(intimacy),
                stageAt = at,
                intimacy = intimacy,
            ),
            lastUserAt = at,
            firstSeenAt = at,
        )
    }
}
