package io.github.mangi.eta.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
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
 * 独立成库之后：主库一行不动，记忆库从 v1 开始，FFS5 与 trigram 都能用。
 * 代价是跨库事务不支持——记忆写入本来就是独立的，不受影响。
 */
@Database(
    entities = [MemoryEntryEntity::class, MemoryAuditEntity::class],
    version = 1,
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
                .addCallback(
                    object : Callback() {
                        override fun onCreate(connection: SQLiteConnection) {
                            createFullTextSearch(connection)
                        }
                    },
                )
                .build()

        /**
         * FTS5 + trigram。中文按字切等于搜不了，所以必须用 trigram；
         * external content 表不会自动同步，三个触发器是必须的——
         * 漏了搜索永远是空的，而且不报错。
         */
        private fun createFullTextSearch(connection: SQLiteConnection) {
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
            connection.exec(
                "CREATE TRIGGER IF NOT EXISTS entries_au AFTER UPDATE ON memory_entries BEGIN " +
                    "INSERT INTO memory_fts(memory_fts, rowid, content) VALUES ('delete', old.rowid, old.content); " +
                    "INSERT INTO memory_fts(rowid, content) VALUES (new.rowid, new.content); END",
            )
        }

        private fun SQLiteConnection.exec(sql: String) {
            prepare(sql).use { statement -> statement.step() }
        }
    }
}
