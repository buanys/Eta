package io.github.mangi.eta.data.db

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

@Database(
    entities = [
        AgentTextChunkEntity::class,
        ConversationEntity::class,
        ConversationContextCheckpointEntity::class,
        ConversationMessageEntity::class,
        ConversationStateEntity::class,
        ProviderEntity::class,
        ProviderModelEntity::class,
        RuntimeResultEntity::class,
        RuntimeArchiveRunEntity::class,
        RuntimeArchiveEventEntity::class,
        RuntimeInFlightRunEntity::class,
        RuntimeInFlightEventEntity::class,
        SkillRegistryEntity::class,
        McpServerEntity::class,
        CharacterEntity::class,
        UserPersonaEntity::class,
        ScheduledTaskEntity::class,
        ScheduledTaskRunEntity::class,
        ProjectEntity::class,
        SubagentSessionEntity::class,
        UsageEventEntity::class,
        TokenUsageEntity::class,
        TraceSpanEntity::class,
        TraceGoldenPathEntity::class,
        ContextEpisodeEntity::class,
        ContextArchiveEntryEntity::class,
        ContextConstraintEntity::class,
    ],
    version = 44,
    exportSchema = false,
)
internal abstract class EtaDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun providerDao(): ProviderDao
    abstract fun runtimeRunDao(): RuntimeRunDao
    abstract fun skillDao(): SkillDao
    abstract fun mcpServerDao(): McpServerDao
    abstract fun characterDao(): CharacterDao
    abstract fun scheduledTaskDao(): ScheduledTaskDao
    abstract fun projectDao(): ProjectDao
    abstract fun subagentSessionDao(): SubagentSessionDao
    abstract fun usageEventDao(): UsageEventDao
    abstract fun tokenUsageDao(): TokenUsageDao
    abstract fun traceDao(): TraceDao
    abstract fun contextArchiveDao(): ContextArchiveDao
    abstract fun contextConstraintDao(): ContextConstraintDao

    companion object {
        @Volatile
        private var instance: EtaDatabase? = null

        fun get(context: Context): EtaDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    EtaDatabase::class.java,
                    "eta.db",
                )
                    .addMigrations(
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13,
                        MIGRATION_13_14,
                        MIGRATION_14_15,
                        MIGRATION_15_16,
                        MIGRATION_16_17,
                        MIGRATION_17_18,
                        MIGRATION_18_19,
                        MIGRATION_19_20,
                        MIGRATION_20_21,
                        MIGRATION_21_22,
                        MIGRATION_22_23,
                        MIGRATION_23_24,
                        MIGRATION_24_25,
                        MIGRATION_25_26,
                        MIGRATION_26_27,
                        MIGRATION_27_28,
                        MIGRATION_28_29,
                        MIGRATION_29_30,
                        MIGRATION_30_31,
                        MIGRATION_31_32,
                        MIGRATION_32_33,
                        MIGRATION_33_34,
                        MIGRATION_34_35,
                        MIGRATION_35_36,
                        MIGRATION_36_37,
                        MIGRATION_37_38,
                        MIGRATION_38_39,
                        MIGRATION_39_40,
                        MIGRATION_40_41,
                        MIGRATION_41_42,
                        MIGRATION_42_43,
                        MIGRATION_43_44,
                    )
                    .addCallback(object : Callback() {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            createTextChunkCleanup(db)
                            createSubagentCleanup(db)
                        }
                        override fun onOpen(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            createTextChunkCleanup(db)
                            createSubagentCleanup(db)
                        }
                    })
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }

        @VisibleForTesting
        internal fun closeForTests() {
            synchronized(this) {
                instance?.close()
                instance = null
            }
        }

        internal val MIGRATION_19_20 = Migration(19, 20) { database ->
            database.execSQL("ALTER TABLE conversation_context_checkpoints ADD COLUMN journal_json TEXT NOT NULL DEFAULT ''")
            database.execSQL("ALTER TABLE runtime_inflight_runs ADD COLUMN transcript_json TEXT NOT NULL DEFAULT '[]'")
            database.execSQL("CREATE TABLE IF NOT EXISTS agent_text_chunks (" +
                "owner_table TEXT NOT NULL, owner_id TEXT NOT NULL, field TEXT NOT NULL, " +
                "chunk_index INTEGER NOT NULL, content TEXT NOT NULL, " +
                "PRIMARY KEY(owner_table, owner_id, field, chunk_index))")
            database.execSQL("UPDATE conversation_context_checkpoints SET journal_json = history_json")
            HistoryPayloadMigration.migrate(database)
            createTextChunkCleanup(database)
        }

        internal val MIGRATION_20_21 = Migration(20, 21) { database ->
            database.execSQL("ALTER TABLE conversations ADD COLUMN roleplay_json TEXT NOT NULL DEFAULT ''")
            database.execSQL("ALTER TABLE conversations ADD COLUMN revisions_json TEXT NOT NULL DEFAULT ''")
            listOf("runtime_results", "runtime_archive_runs", "runtime_inflight_runs").forEach { table ->
                database.execSQL("ALTER TABLE $table ADD COLUMN rewrite_target_message_id TEXT")
            }
            database.execSQL("CREATE TABLE IF NOT EXISTS roleplay_characters (" +
                "id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, card_json TEXT NOT NULL, " +
                "avatar_path TEXT, archived INTEGER NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
            database.execSQL("CREATE TABLE IF NOT EXISTS roleplay_user_persona (" +
                "id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, description TEXT NOT NULL)")
            createTextChunkCleanup(database)
        }

        internal val MIGRATION_21_22 = Migration(21, 22) { database ->
            database.execSQL("ALTER TABLE conversations ADD COLUMN model_id TEXT")
        }

        internal val MIGRATION_22_23 = Migration(22, 23) { database ->
            database.execSQL("ALTER TABLE model_providers ADD COLUMN auth_mode TEXT NOT NULL DEFAULT 'api_key'")
        }

        internal val MIGRATION_23_24 = Migration(23, 24) { database ->
            database.execSQL("ALTER TABLE conversations ADD COLUMN is_pinned INTEGER NOT NULL DEFAULT 0")
        }

        internal val MIGRATION_24_25 = Migration(24, 25) { database ->
            database.execSQL("ALTER TABLE conversation_messages ADD COLUMN step_count INTEGER")
            database.execSQL("ALTER TABLE conversation_messages ADD COLUMN llm_ms INTEGER")
            database.execSQL("ALTER TABLE conversation_messages ADD COLUMN tool_ms INTEGER")
            database.execSQL("ALTER TABLE conversation_messages ADD COLUMN ttft_ms INTEGER")
            database.execSQL("ALTER TABLE conversation_messages ADD COLUMN ttft_steps INTEGER")
            database.execSQL("ALTER TABLE conversation_messages ADD COLUMN decode_ms INTEGER")
            database.execSQL("ALTER TABLE conversation_messages ADD COLUMN decode_tokens INTEGER")
        }

        internal val MIGRATION_25_26 = Migration(25, 26) { database ->
            database.execSQL("ALTER TABLE conversation_messages ADD COLUMN cache_write_tokens INTEGER")
            database.execSQL("ALTER TABLE conversation_messages ADD COLUMN compaction_archive_id TEXT")
        }

        internal val MIGRATION_26_27 = Migration(26, 27) { database ->
            database.execSQL("ALTER TABLE mcp_servers ADD COLUMN tools_truncation_reason TEXT")
        }

        internal val MIGRATION_27_28 = Migration(27, 28) { database ->
            database.execSQL("ALTER TABLE model_providers ADD COLUMN vertex_project TEXT NOT NULL DEFAULT ''")
            database.execSQL("ALTER TABLE model_providers ADD COLUMN vertex_location TEXT NOT NULL DEFAULT 'global'")
        }

        internal val MIGRATION_28_29 = Migration(28, 29) { database ->
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS scheduled_tasks (" +
                    "id TEXT NOT NULL PRIMARY KEY, " +
                    "name TEXT NOT NULL, " +
                    "prompt TEXT NOT NULL, " +
                    "enabled INTEGER NOT NULL, " +
                    "trigger_kind TEXT NOT NULL, " +
                    "schedule_json TEXT NOT NULL, " +
                    "misfire_policy TEXT NOT NULL, " +
                    "misfire_window_minutes INTEGER NOT NULL, " +
                    "quiet_hours_json TEXT NOT NULL, " +
                    "delivery_mode TEXT NOT NULL, " +
                    "session_mode TEXT NOT NULL, " +
                    "dedicated_conversation_key TEXT, " +
                    "model_id TEXT, " +
                    "reasoning_effort TEXT, " +
                    "capabilities_json TEXT NOT NULL, " +
                    "timeout_seconds INTEGER NOT NULL, " +
                    "memo TEXT NOT NULL, " +
                    "memo_updated_at INTEGER NOT NULL, " +
                    "next_run_at INTEGER, " +
                    "last_run_at INTEGER, " +
                    "last_status TEXT, " +
                    "last_summary TEXT NOT NULL, " +
                    "consecutive_failures INTEGER NOT NULL, " +
                    "auto_disabled_reason TEXT, " +
                    "created_at INTEGER NOT NULL, " +
                    "updated_at INTEGER NOT NULL)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_scheduled_tasks_enabled_next_run_at " +
                    "ON scheduled_tasks (enabled, next_run_at)"
            )
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS scheduled_task_runs (" +
                    "id TEXT NOT NULL PRIMARY KEY, " +
                    "task_id TEXT NOT NULL, " +
                    "trigger_source TEXT NOT NULL, " +
                    "scheduled_for_at INTEGER, " +
                    "started_at INTEGER NOT NULL, " +
                    "finished_at INTEGER, " +
                    "status TEXT NOT NULL, " +
                    "summary TEXT NOT NULL, " +
                    "notified INTEGER NOT NULL, " +
                    "archive_conversation_key TEXT, " +
                    "model_label TEXT NOT NULL, " +
                    "FOREIGN KEY(task_id) REFERENCES scheduled_tasks(id) ON DELETE CASCADE)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_scheduled_task_runs_task_id_started_at " +
                    "ON scheduled_task_runs (task_id, started_at)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_scheduled_task_runs_status " +
                    "ON scheduled_task_runs (status)"
            )
        }

        internal val MIGRATION_29_30 = Migration(29, 30) { database ->
            database.execSQL(
                "ALTER TABLE scheduled_tasks ADD COLUMN show_running_notification INTEGER NOT NULL DEFAULT 0"
            )
        }

        internal val MIGRATION_30_31 = Migration(30, 31) { database ->
            database.execSQL(
                "ALTER TABLE conversation_messages ADD COLUMN sources_json TEXT NOT NULL DEFAULT '[]'"
            )
        }

        internal val MIGRATION_31_32 = Migration(31, 32) { database ->
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS projects (" +
                    "id TEXT NOT NULL PRIMARY KEY, " +
                    "name TEXT NOT NULL, " +
                    "instructions TEXT NOT NULL, " +
                    "working_dir_kind TEXT NOT NULL DEFAULT 'none', " +
                    "working_dir_path TEXT, " +
                    "created_at INTEGER NOT NULL, " +
                    "updated_at INTEGER NOT NULL)"
            )
            database.execSQL("ALTER TABLE conversations ADD COLUMN project_id TEXT")
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_conversations_project_id ON conversations (project_id)"
            )
        }

        internal val MIGRATION_32_33 = Migration(32, 33) { database ->
            database.execSQL("ALTER TABLE provider_models ADD COLUMN api_protocol_override TEXT")
            database.execSQL("ALTER TABLE provider_models ADD COLUMN base_url_override TEXT")
        }

        internal val MIGRATION_33_34 = Migration(33, 34) { database ->
            database.execSQL("ALTER TABLE provider_models ADD COLUMN max_output_tokens INTEGER")
        }

        internal val MIGRATION_34_35 = Migration(34, 35) { database ->
            database.execSQL("ALTER TABLE provider_models ADD COLUMN reasoning_field TEXT")
        }

        internal val MIGRATION_35_36 = Migration(35, 36) { database ->
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS subagent_sessions (" +
                    "id TEXT NOT NULL, " +
                    "session_scope_key TEXT NOT NULL, " +
                    "subagent_id TEXT NOT NULL, " +
                    "conversation_id TEXT, " +
                    "parent_tool_call_id TEXT NOT NULL, " +
                    "description TEXT NOT NULL, " +
                    "prompt TEXT NOT NULL, " +
                    "readonly_mode INTEGER NOT NULL, " +
                    "forked_context INTEGER NOT NULL, " +
                    "model_id TEXT NOT NULL, " +
                    "model_display_name TEXT NOT NULL, " +
                    "status TEXT NOT NULL, " +
                    "stop_reason TEXT NOT NULL, " +
                    "transcript_json TEXT NOT NULL, " +
                    "steps_json TEXT NOT NULL, " +
                    "output_text TEXT NOT NULL, " +
                    "error_text TEXT, " +
                    "usage_json TEXT NOT NULL, " +
                    "total_tool_steps INTEGER NOT NULL, " +
                    "has_sensitive_reads INTEGER NOT NULL, " +
                    "created_at INTEGER NOT NULL, " +
                    "updated_at INTEGER NOT NULL, " +
                    "PRIMARY KEY(id))"
            )
            database.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS index_subagent_sessions_session_scope_key_subagent_id " +
                    "ON subagent_sessions(session_scope_key, subagent_id)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_subagent_sessions_conversation_id " +
                    "ON subagent_sessions(conversation_id)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_subagent_sessions_updated_at " +
                    "ON subagent_sessions(updated_at)"
            )
            createTextChunkCleanup(database)
            createSubagentCleanup(database)
        }

        /**
         * 合并上游后的收口迁移。
         *
         * 两条版本链各自占到 v36，缺的正是对方那半张图：本地链在旧 v32/v33 建过
         * usage_events 与 trace_*，上游链在 v32–v36 建了 projects、conversations 的
         * project_id 与 provider_models 的新列。所以这里按"缺什么补什么"一次补齐：
         * 建表建索引全部幂等，加列先查 PRAGMA 再补，已有数据的库一行都不会被动。
         */
        internal val MIGRATION_36_37 = Migration(36, 37) { database ->
            // 上游 v31→32：项目表与对话的项目归属
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS projects (" +
                    "id TEXT NOT NULL PRIMARY KEY, " +
                    "name TEXT NOT NULL, " +
                    "instructions TEXT NOT NULL, " +
                    "working_dir_kind TEXT NOT NULL DEFAULT 'none', " +
                    "working_dir_path TEXT, " +
                    "created_at INTEGER NOT NULL, " +
                    "updated_at INTEGER NOT NULL)"
            )
            database.addColumnIfMissing("conversations", "project_id", "TEXT")
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_conversations_project_id ON conversations (project_id)"
            )

            // 上游 v32→33 / v33→34 / v34→35：provider_models 的协议与推理覆盖列
            database.addColumnIfMissing("provider_models", "api_protocol_override", "TEXT")
            database.addColumnIfMissing("provider_models", "base_url_override", "TEXT")
            database.addColumnIfMissing("provider_models", "max_output_tokens", "INTEGER")
            database.addColumnIfMissing("provider_models", "max_output_tokens_override", "INTEGER")
            database.addColumnIfMissing("provider_models", "reasoning_field", "TEXT")

            // 本地旧 v31/v32：用量与轨迹三张表
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS usage_events (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "time_ms INTEGER NOT NULL, " +
                    "conversation_id TEXT NOT NULL, " +
                    "message_id TEXT NOT NULL, " +
                    "provider_id TEXT, " +
                    "model_id TEXT, " +
                    "model_label TEXT, " +
                    "request_kind TEXT NOT NULL, " +
                    "input_tokens INTEGER NOT NULL, " +
                    "cached_tokens INTEGER NOT NULL, " +
                    "cache_write_tokens INTEGER NOT NULL, " +
                    "output_tokens INTEGER NOT NULL, " +
                    "reasoning_tokens INTEGER NOT NULL, " +
                    "step_count INTEGER NOT NULL, " +
                    "llm_ms INTEGER NOT NULL)"
            )
            database.execSQL("CREATE INDEX IF NOT EXISTS index_usage_events_time_ms ON usage_events (time_ms)")
            database.execSQL("CREATE INDEX IF NOT EXISTS index_usage_events_model_id ON usage_events (model_id)")
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_usage_events_conversation_id ON usage_events (conversation_id)"
            )
            database.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS index_usage_events_message_id_request_kind " +
                    "ON usage_events (message_id, request_kind)"
            )
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS trace_spans (" +
                    "span_id TEXT NOT NULL PRIMARY KEY, " +
                    "trace_id TEXT NOT NULL, " +
                    "parent_span_id TEXT, " +
                    "name TEXT NOT NULL, " +
                    "feature TEXT NOT NULL, " +
                    "started_at_ms INTEGER NOT NULL, " +
                    "ended_at_ms INTEGER, " +
                    "status TEXT NOT NULL, " +
                    "attributes_json TEXT NOT NULL)"
            )
            database.execSQL("CREATE INDEX IF NOT EXISTS index_trace_spans_trace_id ON trace_spans (trace_id)")
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_trace_spans_started_at_ms ON trace_spans (started_at_ms)"
            )
            database.execSQL("CREATE INDEX IF NOT EXISTS index_trace_spans_feature ON trace_spans (feature)")
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS trace_golden_paths (" +
                    "feature TEXT NOT NULL PRIMARY KEY, " +
                    "span_names_json TEXT NOT NULL, " +
                    "updated_at_ms INTEGER NOT NULL)"
            )
        }

        /**
         * v37 → v38：上下文温层归档。
         *
         * 两张表都挂在 conversations 的 FK CASCADE 下，删会话连归档一起删；另外仓储层会显式再清一遍，
         * 防止旧库外键没启用时留残。索引名必须与 Room 生成的一致，否则打开库时会校验失败。
         */
        internal val MIGRATION_37_38 = Migration(37, 38) { database ->
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS context_episodes (" +
                    "id TEXT NOT NULL PRIMARY KEY, " +
                    "conversation_id TEXT NOT NULL, " +
                    "status TEXT NOT NULL, " +
                    "opened_at INTEGER NOT NULL, " +
                    "last_activity_at INTEGER NOT NULL, " +
                    "closed_at INTEGER, " +
                    "close_reason TEXT, " +
                    "FOREIGN KEY(conversation_id) REFERENCES conversations(id) ON DELETE CASCADE)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_context_episodes_conversation_id " +
                    "ON context_episodes (conversation_id)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_context_episodes_conversation_id_status " +
                    "ON context_episodes (conversation_id, status)"
            )
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS context_archive_entries (" +
                    "id TEXT NOT NULL PRIMARY KEY, " +
                    "conversation_id TEXT NOT NULL, " +
                    "episode_id TEXT NOT NULL, " +
                    "archive_id TEXT NOT NULL, " +
                    "summary TEXT NOT NULL, " +
                    "cursor_start INTEGER NOT NULL, " +
                    "cursor_end INTEGER NOT NULL, " +
                    "covered_user_turns INTEGER NOT NULL, " +
                    "source_message_count INTEGER NOT NULL, " +
                    "created_at INTEGER NOT NULL, " +
                    "last_hit_at INTEGER, " +
                    "hit_count INTEGER NOT NULL, " +
                    "strength REAL NOT NULL, " +
                    "status TEXT NOT NULL, " +
                    "pinned INTEGER NOT NULL, " +
                    "retention_until INTEGER, " +
                    "FOREIGN KEY(conversation_id) REFERENCES conversations(id) ON DELETE CASCADE, " +
                    "FOREIGN KEY(episode_id) REFERENCES context_episodes(id) ON DELETE CASCADE)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_context_archive_entries_conversation_id " +
                    "ON context_archive_entries (conversation_id)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_context_archive_entries_episode_id " +
                    "ON context_archive_entries (episode_id)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_context_archive_entries_archive_id " +
                    "ON context_archive_entries (archive_id)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_context_archive_entries_status " +
                    "ON context_archive_entries (status)"
            )
        }

        /** v38 → v39：显式约束账本。FK 挂在 conversations 上，删会话一并清。 */
        internal val MIGRATION_38_39 = Migration(38, 39) { database ->
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS context_constraints (" +
                    "id TEXT NOT NULL PRIMARY KEY, " +
                    "conversation_id TEXT NOT NULL, " +
                    "text TEXT NOT NULL, " +
                    "source_message_id TEXT NOT NULL, " +
                    "source_kind TEXT NOT NULL, " +
                    "version INTEGER NOT NULL, " +
                    "active INTEGER NOT NULL, " +
                    "created_at INTEGER NOT NULL, " +
                    "updated_at INTEGER NOT NULL, " +
                    "FOREIGN KEY(conversation_id) REFERENCES conversations(id) ON DELETE CASCADE)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_context_constraints_conversation_id " +
                    "ON context_constraints (conversation_id)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_context_constraints_conversation_id_active " +
                    "ON context_constraints (conversation_id, active)"
            )
        }

        /** v39 → v40：温层条目补来源消息 id 与生成器版本；旧条目取默认值。 */
        internal val MIGRATION_39_40 = Migration(39, 40) { database ->
            database.execSQL(
                "ALTER TABLE context_archive_entries ADD COLUMN source_first_message_id TEXT NOT NULL DEFAULT ''",
            )
            database.execSQL(
                "ALTER TABLE context_archive_entries ADD COLUMN source_last_message_id TEXT NOT NULL DEFAULT ''",
            )
            database.execSQL(
                "ALTER TABLE context_archive_entries ADD COLUMN generator_version INTEGER NOT NULL DEFAULT 1",
            )
        }

        /** v40 → v41：turn 身份（折叠覆盖的用户轮次消息 id）。 */
        internal val MIGRATION_42_43 = Migration(42, 43) { database ->
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS token_usage_ledger (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "entry_key TEXT NOT NULL, " +
                    "conversation_id TEXT NOT NULL, " +
                    "conversation_title TEXT NOT NULL, " +
                    "message_id TEXT NOT NULL, " +
                    "provider_id TEXT NOT NULL, " +
                    "provider_name TEXT NOT NULL, " +
                    "model_id TEXT NOT NULL, " +
                    "model_name TEXT NOT NULL, " +
                    "request_kind TEXT NOT NULL, " +
                    "input_tokens INTEGER NOT NULL, " +
                    "output_tokens INTEGER NOT NULL, " +
                    "reasoning_tokens INTEGER NOT NULL, " +
                    "cached_tokens INTEGER NOT NULL, " +
                    "cache_write_tokens INTEGER NOT NULL, " +
                    "context_tokens INTEGER NOT NULL, " +
                    "step_count INTEGER NOT NULL, " +
                    "llm_ms INTEGER NOT NULL, " +
                    "tool_ms INTEGER NOT NULL, " +
                    "ttft_ms INTEGER NOT NULL, " +
                    "ttft_steps INTEGER NOT NULL, " +
                    "decode_ms INTEGER NOT NULL, " +
                    "decode_tokens INTEGER NOT NULL, " +
                    "timestamp_ms INTEGER NOT NULL, " +
                    "day_key TEXT NOT NULL)"
            )
            database.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS index_token_usage_ledger_entry_key " +
                    "ON token_usage_ledger(entry_key)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_token_usage_ledger_timestamp_ms " +
                    "ON token_usage_ledger(timestamp_ms)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_token_usage_ledger_day_key " +
                    "ON token_usage_ledger(day_key)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_token_usage_ledger_conversation_id " +
                    "ON token_usage_ledger(conversation_id)"
            )
            // 把旧 usage_events 历史记录一次性迁入新账本，entry_key 以原文行 id 幂等去重。
            database.execSQL(
                "INSERT OR IGNORE INTO token_usage_ledger(" +
                    "entry_key, conversation_id, conversation_title, message_id, " +
                    "provider_id, provider_name, model_id, model_name, request_kind, " +
                    "input_tokens, output_tokens, reasoning_tokens, cached_tokens, " +
                    "cache_write_tokens, context_tokens, step_count, llm_ms, tool_ms, " +
                    "ttft_ms, ttft_steps, decode_ms, decode_tokens, timestamp_ms, day_key" +
                    ") SELECT " +
                    "'usage-event-' || u.id, " +
                    "u.conversation_id, COALESCE(c.title, ''), u.message_id, " +
                    "COALESCE(u.provider_id, ''), '', " +
                    "COALESCE(u.model_id, ''), COALESCE(u.model_label, u.model_id, ''), " +
                    "u.request_kind, u.input_tokens, u.output_tokens, u.reasoning_tokens, " +
                    "u.cached_tokens, u.cache_write_tokens, 0, u.step_count, u.llm_ms, " +
                    "0, 0, 0, 0, 0, u.time_ms, " +
                    "strftime('%Y-%m-%d', u.time_ms / 1000, 'unixepoch', 'localtime') " +
                    "FROM usage_events u " +
                    "LEFT JOIN conversations c ON c.id = u.conversation_id"
            )
        }

        internal val MIGRATION_41_42 = Migration(41, 42) { database ->
            database.execSQL(
                "ALTER TABLE conversation_messages ADD COLUMN " +
                    "created_at INTEGER NOT NULL DEFAULT 0"
            )
        }

        internal val MIGRATION_40_41 = Migration(40, 41) { database ->
            database.execSQL(
                "ALTER TABLE context_archive_entries ADD COLUMN covered_turn_ids TEXT NOT NULL DEFAULT ''",
            )
        }

        /** SQLite 的 ADD COLUMN 没有 IF NOT EXISTS，只能查一遍表结构自己判断。 */
        private fun androidx.sqlite.db.SupportSQLiteDatabase.addColumnIfMissing(
            table: String,
            column: String,
            type: String,
        ) {
            if (!hasTable(this, table)) return
            val exists = query("PRAGMA table_info($table)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                var found = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIndex) == column) {
                        found = true
                        break
                    }
                }
                found
            }
            if (!exists) execSQL("ALTER TABLE $table ADD COLUMN $column $type")
        }

        internal val MIGRATION_43_44 = Migration(43, 44) { database ->
            database.addColumnIfMissing(
                "provider_models",
                "max_output_tokens_override",
                "INTEGER",
            )
        }

        private fun createSubagentCleanup(database: androidx.sqlite.db.SupportSQLiteDatabase) {
            if (!hasTable(database, "subagent_sessions")) return
            database.execSQL(
                "CREATE TRIGGER IF NOT EXISTS conversations_subagent_cleanup AFTER DELETE ON conversations " +
                    "BEGIN DELETE FROM subagent_sessions WHERE conversation_id = OLD.id OR session_scope_key = OLD.id; END"
            )
        }

        private fun hasTable(database: androidx.sqlite.db.SupportSQLiteDatabase, name: String): Boolean =
            database.query(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?",
                arrayOf(name),
            ).use { it.moveToFirst() }

        private fun createTextChunkCleanup(database: androidx.sqlite.db.SupportSQLiteDatabase) {
            mapOf("runtime_results" to "run_id", "runtime_archive_runs" to "archive_run_id",
                "runtime_inflight_runs" to "run_id", "conversation_context_checkpoints" to "conversation_id",
                "conversation_messages" to "id", "conversations" to "id",
                "mcp_servers" to "id")
                .plus(if (database.version >= 21 || hasTable(database, "roleplay_characters")) {
                    mapOf("roleplay_characters" to "id", "roleplay_user_persona" to "id")
                } else emptyMap())
                .plus(if (database.version >= 36 || hasTable(database, "subagent_sessions")) {
                    mapOf("subagent_sessions" to "id")
                } else emptyMap())
                .forEach { (table, key) ->
                    database.execSQL("CREATE TRIGGER IF NOT EXISTS ${table}_text_cleanup AFTER DELETE ON $table " +
                        "BEGIN DELETE FROM agent_text_chunks WHERE owner_table = '$table' AND owner_id = OLD.$key; END")
                }
        }

        internal val MIGRATION_18_19 = Migration(18, 19) { database ->
            listOf("runtime_results", "runtime_archive_runs", "runtime_inflight_runs").forEach { table ->
                database.execSQL("ALTER TABLE $table ADD COLUMN context_snapshot_json TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE $table ADD COLUMN operation TEXT NOT NULL DEFAULT 'chat'")
            }
        }

        internal val MIGRATION_6_7 = Migration(6, 7) { database ->
            database.execSQL(
                "ALTER TABLE runtime_results ADD COLUMN transcript_json TEXT NOT NULL DEFAULT '[]'"
            )
            database.execSQL(
                "ALTER TABLE runtime_archive_runs ADD COLUMN transcript_json TEXT NOT NULL DEFAULT '[]'"
            )
        }

        internal val MIGRATION_16_17 = Migration(16, 17) { database ->
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS mcp_servers (" +
                    "id TEXT NOT NULL, " +
                    "name TEXT NOT NULL, " +
                    "url TEXT NOT NULL, " +
                    "enabled INTEGER NOT NULL, " +
                    "protocol_mode TEXT NOT NULL, " +
                    "authorization_type TEXT NOT NULL, " +
                    "tools_json TEXT NOT NULL, " +
                    "enabled_tool_names_json TEXT NOT NULL, " +
                    "created_at INTEGER NOT NULL, " +
                    "sort_order INTEGER NOT NULL, " +
                    "last_refreshed_at INTEGER, " +
                    "last_protocol_version TEXT, " +
                    "PRIMARY KEY(id))"
            )
        }

        internal val MIGRATION_17_18 = Migration(17, 18) { database ->
            database.execSQL("ALTER TABLE mcp_servers ADD COLUMN tools_expire_at INTEGER")
        }

        internal val MIGRATION_7_8 = Migration(7, 8) { database ->
            database.execSQL(
                "ALTER TABLE conversations ADD COLUMN " +
                    "applied_runtime_run_ids_json TEXT NOT NULL DEFAULT '[]'"
            )
        }

        internal val MIGRATION_8_9 = Migration(8, 9) { database ->
            database.execSQL(
                "ALTER TABLE provider_models ADD COLUMN source TEXT NOT NULL DEFAULT 'manual'"
            )
            database.execSQL(
                "UPDATE provider_models SET source = 'catalog' WHERE is_built_in = 1"
            )
            // 旧版“添加自定义模型”会在打开编辑框时提前落下一条空记录。
            database.execSQL("DELETE FROM provider_models WHERE TRIM(model_id) = ''")
            // 只清理由旧版“新建对话”产生、且用户从未真正使用或命名过的占位记录。
            database.execSQL(
                "DELETE FROM conversations " +
                    "WHERE title = '新对话' " +
                    "AND TRIM(history_json) = '[]' " +
                    "AND TRIM(applied_runtime_run_ids_json) = '[]' " +
                    "AND NOT EXISTS (" +
                    "SELECT 1 FROM conversation_messages " +
                    "WHERE conversation_messages.conversation_id = conversations.id)"
            )
            database.execSQL(
                "DELETE FROM conversation_state WHERE selected_conversation_id NOT IN " +
                    "(SELECT id FROM conversations)"
            )
        }

        internal val MIGRATION_9_10 = Migration(9, 10) { database ->
            database.execSQL(
                "ALTER TABLE conversations ADD COLUMN " +
                    "reasoning_effort TEXT NOT NULL DEFAULT 'default'"
            )
            database.execSQL(
                "UPDATE conversations SET reasoning_effort = " +
                    "CASE WHEN thinking_enabled = 1 THEN 'default' ELSE 'off' END"
            )
            database.execSQL(
                "ALTER TABLE provider_models ADD COLUMN " +
                    "reasoning_capabilities_json TEXT NOT NULL DEFAULT 'null'"
            )
        }

        internal val MIGRATION_10_11 = Migration(10, 11) { database ->
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS conversation_context_checkpoints (" +
                    "conversation_id TEXT NOT NULL, " +
                    "history_json TEXT NOT NULL, " +
                    "PRIMARY KEY(conversation_id), " +
                    "FOREIGN KEY(conversation_id) REFERENCES conversations(id) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            database.execSQL(
                "INSERT INTO conversation_context_checkpoints (conversation_id, history_json) " +
                    "SELECT id, history_json FROM conversations"
            )
            // SQL 内搬移完整正文；后续分块迁移负责行大小，不能因旧字段过大丢弃历史。
            database.execSQL("UPDATE conversations SET history_json = '[]'")
        }

        internal val MIGRATION_11_12 = Migration(11, 12) { database ->
            database.execSQL(
                "ALTER TABLE conversation_messages ADD COLUMN " +
                    "is_edited INTEGER NOT NULL DEFAULT 0"
            )
        }

        internal val MIGRATION_12_13 = Migration(12, 13) { database ->
            database.execSQL(
                "ALTER TABLE model_providers ADD COLUMN " +
                    "hosted_web_search_enabled INTEGER NOT NULL DEFAULT 0"
            )
        }

        internal val MIGRATION_13_14 = Migration(13, 14) { database ->
            database.execSQL(
                "ALTER TABLE runtime_archive_runs ADD COLUMN " +
                    "user_image_previews_json TEXT NOT NULL DEFAULT '[]'"
            )
        }

        internal val MIGRATION_14_15 = Migration(14, 15) { database ->
            database.execSQL(
                "ALTER TABLE provider_models ADD COLUMN context_window_override INTEGER"
            )
            database.execSQL(
                "ALTER TABLE provider_models ADD COLUMN reasoning_override INTEGER"
            )
            database.execSQL(
                "ALTER TABLE provider_models ADD COLUMN " +
                    "reasoning_capabilities_override_json TEXT NOT NULL DEFAULT 'null'"
            )
        }

        internal val MIGRATION_15_16 = Migration(15, 16) { database ->
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS runtime_inflight_runs (" +
                    "run_id TEXT NOT NULL, " +
                    "owner_instance_id TEXT NOT NULL, " +
                    "handoff_id TEXT NOT NULL, " +
                    "handoff_source TEXT NOT NULL, " +
                    "handoff_payload TEXT NOT NULL, " +
                    "dismiss_entry_surface INTEGER NOT NULL, " +
                    "created_at INTEGER NOT NULL, " +
                    "updated_at INTEGER NOT NULL, " +
                    "PRIMARY KEY(run_id))"
            )
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS runtime_inflight_events (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "run_id TEXT NOT NULL, " +
                    "sort_index INTEGER NOT NULL, " +
                    "event_json TEXT NOT NULL, " +
                    "FOREIGN KEY(run_id) REFERENCES runtime_inflight_runs(run_id) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS index_runtime_inflight_events_run_id " +
                    "ON runtime_inflight_events(run_id)"
            )
            database.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS " +
                    "index_runtime_inflight_events_run_id_sort_index " +
                    "ON runtime_inflight_events(run_id, sort_index)"
            )
        }
    }
}
