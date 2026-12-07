package io.github.mangi.eta.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert

@Dao
internal interface PersonaDao {
    @Query("SELECT * FROM persona_profile WHERE id = 0")
    suspend fun profile(): PersonaProfileEntity?

    @Upsert
    suspend fun upsertProfile(profile: PersonaProfileEntity)

    @Query("SELECT * FROM persona_state WHERE id = 0")
    suspend fun state(): PersonaStateEntity?

    @Upsert
    suspend fun upsertState(state: PersonaStateEntity)

    @Insert
    suspend fun insertEvent(event: PersonaEventEntity)

    @Insert
    suspend fun insertEvents(events: List<PersonaEventEntity>)

    @Query("SELECT COUNT(*) FROM persona_events WHERE kind = :kind")
    suspend fun countEvents(kind: String): Int

    @Query("SELECT * FROM persona_events ORDER BY created_at DESC LIMIT :limit")
    suspend fun recentEvents(limit: Int): List<PersonaEventEntity>

    @Query("SELECT * FROM persona_events WHERE created_at >= :since ORDER BY created_at ASC")
    suspend fun eventsSince(since: Long): List<PersonaEventEntity>

    /** 事件流只追加，只有很老的才裁掉；上限按条数兜底，避免无限长。 */
    @Query("DELETE FROM persona_events WHERE created_at < :before")
    suspend fun pruneEventsBefore(before: Long): Int

    // ---- 一条命（整块 JSON 一行） ----

    @Query("SELECT * FROM persona_life WHERE id = 0")
    suspend fun life(): PersonaLifeEntity?

    @Upsert
    suspend fun upsertLife(life: PersonaLifeEntity)

    // ---- 表达库（P1 使用，表在 v1 就位，避免再加一次迁移） ----

    @Insert
    suspend fun insertExpression(expression: PersonaExpressionEntity): Long

    @Query("SELECT * FROM persona_expressions WHERE scope = :scope")
    suspend fun expressions(scope: String): List<PersonaExpressionEntity>

    @Query("SELECT * FROM persona_expressions WHERE id = :id")
    suspend fun expression(id: Long): PersonaExpressionEntity?

    @Query("UPDATE persona_expressions SET weight = :weight, hits = hits + 1, last_hit_at = :at WHERE id = :id")
    suspend fun touchExpression(id: Long, weight: Double, at: Long)

    @Query("DELETE FROM persona_expressions WHERE id = :id")
    suspend fun deleteExpression(id: Long)

    @Query("DELETE FROM persona_expressions WHERE weight < :minWeight AND (last_hit_at IS NULL OR last_hit_at < :before)")
    suspend fun pruneExpressions(minWeight: Double, before: Long): Int
}
