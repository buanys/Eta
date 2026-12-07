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

    /** 每晚让不用的口头禅慢慢退场。 */
    @Query("UPDATE persona_expressions SET weight = weight * :factor")
    suspend fun scaleExpressionWeights(factor: Double)

    // ---- 进行中的事 ----

    @Query("SELECT * FROM persona_threads WHERE status = 'open' AND owner = :owner ORDER BY next_check_at ASC")
    suspend fun openThreads(owner: String): List<PersonaThreadEntity>

    @Query("SELECT * FROM persona_threads WHERE status = 'open' ORDER BY updated_at DESC LIMIT :limit")
    suspend fun activeThreads(limit: Int): List<PersonaThreadEntity>

    @Query("SELECT * FROM persona_threads ORDER BY updated_at DESC LIMIT :limit")
    suspend fun threads(limit: Int): List<PersonaThreadEntity>

    @Query("SELECT * FROM persona_threads WHERE id = :id")
    suspend fun thread(id: String): PersonaThreadEntity?

    @Upsert
    suspend fun upsertThread(thread: PersonaThreadEntity)

    @Query("UPDATE persona_threads SET last_asked_at = :now, next_check_at = :next WHERE id = :id")
    suspend fun markThreadAsked(id: String, now: Long, next: Long)

    @Query("UPDATE persona_threads SET status = :status, updated_at = :now WHERE id = :id")
    suspend fun setThreadStatus(id: String, status: String, now: Long)

    // ---- 日记卡片与读过的 ----

    @Upsert
    suspend fun upsertDay(day: PersonaDayEntity)

    @Query("SELECT * FROM persona_days ORDER BY day DESC LIMIT :limit")
    suspend fun days(limit: Int): List<PersonaDayEntity>

    @Query("SELECT * FROM persona_days WHERE day = :day")
    suspend fun day(day: String): PersonaDayEntity?

    @Upsert
    suspend fun upsertNote(note: PersonaNoteEntity)

    @Query("SELECT * FROM persona_notes ORDER BY created_at DESC LIMIT :limit")
    suspend fun notes(limit: Int): List<PersonaNoteEntity>

    @Query("SELECT * FROM persona_notes WHERE ok = 1 ORDER BY created_at DESC LIMIT :limit")
    suspend fun readNotes(limit: Int): List<PersonaNoteEntity>

    @Query("SELECT COUNT(*) FROM persona_notes WHERE created_at >= :since AND ok = 1")
    suspend fun countNotesSince(since: Long): Int

    // ---- 成长 ----

    @Upsert
    suspend fun upsertGrowth(growth: PersonaGrowthEntity)

    @Query("SELECT * FROM persona_growth ORDER BY created_at DESC LIMIT :limit")
    suspend fun growth(limit: Int): List<PersonaGrowthEntity>

    @Query("SELECT * FROM persona_growth WHERE id = :id")
    suspend fun growthRecord(id: String): PersonaGrowthEntity?

    @Query("UPDATE persona_growth SET undone = 1 WHERE id = :id")
    suspend fun markGrowthUndone(id: String)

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
