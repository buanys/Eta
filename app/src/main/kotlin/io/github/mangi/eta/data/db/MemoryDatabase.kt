package io.github.mangi.eta.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.runBlocking

/**
 * 记忆独立成库。
 *
 * 不放在 `eta.db` 里，是因为记忆要用 FTS5，而系统 SQLite 不一定编了 fts5。
 * 自备 SQLite 需要给 Room 设 `BundledSQLiteDriver`，而那会让所有历史迁移
 * 必须改写（新 API 调 `Migration.migrate(SQLiteConnection)`）。主库有 29 个迁移，
 * 不该为了记忆付这个代价。
 *
 * 独立成库之后：主库一行不动，记忆库从 v1 开始，FTS5 与 trigram 都能用。
 * 代价是跨库事务不支持——记忆写入本来就是独立的，不受影响。
 */
@Database(
    entities = [MemoryEntryEntity::class, MemoryAuditEntity::class, MemoryEdgeEntity::class],
    version = 4,
    exportSchema = false,
)
internal abstract class MemoryDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao

    companion object {
        private const val DATABASE_NAME = "memory.db"

        @Volatile
        private var instance: MemoryDatabase? = null

        fun get(context: Context): MemoryDatabase = instance ?: synchronized(this) {
            instance ?: build(context.applicationContext).also { instance = it }
        }

        /**
         * 触发一次真实打开。
         *
         * Room 的 build() 只构造对象，不碰文件；数据库与 OnCreateCallback
         * 都在第一次查询时才落地。启动时调一次，保证 memory.db 与 FTS 表就位。
         */
        fun warmUp(context: Context) = runBlocking {
            get(context).memoryDao().entries(SCOPE_WARM_UP, 1)
        }

        private const val SCOPE_WARM_UP = "__warm_up__"

        private fun build(context: Context): MemoryDatabase =
            Room.databaseBuilder(context, MemoryDatabase::class.java, DATABASE_NAME)
                .setDriver(BundledSQLiteDriver())
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .addCallback(
                    object : Callback() {
                        override fun onCreate(connection: SQLiteConnection) {
                            createFullTextSearch(connection)
                        }
                    },
                )
                .build()

        /**
         * v1 → v2：补上重要性、基线强度、过期与锁定四个字段，并修正两处历史问题。
         *
         * - `last_hit_at` / `hit_count` 在 v1 里记的是「被注入」，语义不同。
         *   留着会让所有条目误进「最近使用」召回，也让衰减永远不触发，统一清零。
         * - 更新触发器从裸 `AFTER UPDATE` 收窄到 `OF content`：命中计数每轮都在写，
         *   裸更新会让索引每轮删了重建。
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) = migrateToV2(connection)
        }

        /**
         * 迁移正文，抽出来单独一个函数是为了能在纯 JVM 测试里直接跑——
         * 这台机器上 Robolectric 起不来，迁移又恰好是最需要验证的一段。
         */
        internal fun migrateToV2(connection: SQLiteConnection) {
            val columns = columnsOf(connection, "memory_entries")
            if ("importance" !in columns) {
                connection.exec("ALTER TABLE memory_entries ADD COLUMN importance REAL NOT NULL DEFAULT 0.5")
            }
            if ("strength" !in columns) {
                connection.exec("ALTER TABLE memory_entries ADD COLUMN strength REAL NOT NULL DEFAULT 1.0")
            }
            if ("expires_at" !in columns) {
                connection.exec("ALTER TABLE memory_entries ADD COLUMN expires_at INTEGER")
            }
            if ("pinned" !in columns) {
                connection.exec("ALTER TABLE memory_entries ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
            }
            connection.exec(
                "UPDATE memory_entries SET last_hit_at = NULL, hit_count = 0 " +
                    "WHERE last_hit_at IS NOT NULL OR hit_count > 0",
            )
            connection.exec("DROP TRIGGER IF EXISTS entries_au")
            connection.exec(UPDATE_TRIGGER)
        }

        /**
         * v2 → v3：新增联想边表。
         *
         * 只建表建索引，不碰 `memory_entries`——边是纯增量的，旧库升级后边表为空，
         * 召回退化为「词法 + 激活 + 画像」，不会因为缺边而报错。
         *
         * 全部 `IF NOT EXISTS`：早期开发版可能已经手工建过这张表，
         * 迁移再跑一遍要能平安通过。
         */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(connection: SQLiteConnection) = migrateToV3(connection)
        }

        /** 迁移正文，理由同 [migrateToV2]：要在纯 JVM 测试里直接调。 */
        internal fun migrateToV3(connection: SQLiteConnection) {
            connection.exec(
                "CREATE TABLE IF NOT EXISTS `memory_edges` (`a` TEXT NOT NULL, `b` TEXT NOT NULL, " +
                    "`w` REAL NOT NULL, `kind` TEXT NOT NULL, `last_fired` INTEGER NOT NULL, " +
                    "`fire_count` INTEGER NOT NULL, PRIMARY KEY(`a`, `b`))",
            )
            connection.exec(
                "CREATE INDEX IF NOT EXISTS `index_memory_edges_a` ON `memory_edges` (`a`)",
            )
            connection.exec(
                "CREATE INDEX IF NOT EXISTS `index_memory_edges_b` ON `memory_edges` (`b`)",
            )
        }

        /**
         * v3 → v4：约定类记忆的到期时间。
         *
         * 只是一列，老条目一律 `NULL`——没有到期时间的当作普通记忆，不参与「快到了」的提醒。
         */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(connection: SQLiteConnection) = migrateToV4(connection)
        }

        internal fun migrateToV4(connection: SQLiteConnection) {
            if ("due_at" !in columnsOf(connection, "memory_entries")) {
                connection.exec("ALTER TABLE memory_entries ADD COLUMN due_at INTEGER")
            }
        }

        private fun columnsOf(connection: SQLiteConnection, table: String): Set<String> {
            val names = mutableSetOf<String>()
            connection.prepare("PRAGMA table_info($table)").use { statement ->
                while (statement.step()) {
                    names += statement.getText(1)
                }
            }
            return names
        }

        /** 只盯 content：命中计数每轮都在更新，裸 AFTER UPDATE 会把索引删了重建。 */
        private const val UPDATE_TRIGGER =
            "CREATE TRIGGER IF NOT EXISTS entries_au AFTER UPDATE OF content ON memory_entries BEGIN " +
                "INSERT INTO memory_fts(memory_fts, rowid, content) VALUES ('delete', old.rowid, old.content); " +
                "INSERT INTO memory_fts(rowid, content) VALUES (new.rowid, new.content); END"

        /**
         * FTS5 + trigram。中文按字切等于搜不了，所以必须用 trigram；
         * external content 表不会自动同步，三个触发器是必须的——
         * 漏了搜索永远是空的，而且不报错。
         */
        internal fun createFullTextSearch(connection: SQLiteConnection) {
            connection.exec(
                "CREATE VIRTUAL TABLE IF NOT EXISTS memory_fts USING fts5(" +
                    "content, content='memory_entries', content_rowid='rowid', tokenize='trigram')",
            )
            connection.exec(
                "CREATE TRIGGER IF NOT EXISTS entries_ai AFTER INSERT ON memory_entries BEGIN " +
                    "INSERT INTO memory_fts(rowid, content) VALUES (new.rowid, new.content); END",
            )
            connection.exec(
                "CREATE TRIGGER IF NOT EXISTS entries_ad AFTER DELETE ON memory_entries BEGIN " +
                    "INSERT INTO memory_fts(memory_fts, rowid, content) VALUES ('delete', old.rowid, old.content); END",
            )
            connection.exec(UPDATE_TRIGGER)
        }

        private fun SQLiteConnection.exec(sql: String) {
            prepare(sql).use { statement -> statement.step() }
        }
    }
}
