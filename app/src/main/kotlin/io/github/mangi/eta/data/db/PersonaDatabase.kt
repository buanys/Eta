package io.github.mangi.eta.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver

/**
 * 人格独立成库（`persona.db`）。
 *
 * 和 `memory.db` 一样用自带的 bundled SQLite：软件已经内置 FTS5，P1 的表达库
 * 如果需要检索可以直接上 FTS5，不必再换驱动；代价是后续迁移要写成
 * `Migration.migrate(SQLiteConnection)` 的新 API。
 *
 * 与 `eta.db`、`memory.db` 三库并列，互不设外键，跨库只用字符串软关联。
 */
@Database(
    entities = [
        PersonaProfileEntity::class,
        PersonaStateEntity::class,
        PersonaExpressionEntity::class,
        PersonaEventEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
internal abstract class PersonaDatabase : RoomDatabase() {
    abstract fun personaDao(): PersonaDao

    companion object {
        private const val DATABASE_NAME = "persona.db"

        @Volatile
        private var instance: PersonaDatabase? = null

        fun get(context: Context): PersonaDatabase = instance ?: synchronized(this) {
            instance ?: build(context.applicationContext).also { instance = it }
        }

        private fun build(context: Context): PersonaDatabase =
            Room.databaseBuilder(context, PersonaDatabase::class.java, DATABASE_NAME)
                .setDriver(BundledSQLiteDriver())
                .addMigrations(MIGRATION_1_2)
                .build()

        /**
         * v1 → v2：给 `persona_state` 补自主轴的记账字段。
         *
         * 模型里自主轴「不落库，每次算」指的是 want 分；但「已经开过口」「被忽略几次」
         * 「冷却到什么时候」必须跨进程活着，不然一关 App 就又开始吵。
         */
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) = migrateToV2(connection)
        }

        /** 迁移正文单独抽出来，方便在真机或 instrumented 测试里直接调。 */
        internal fun migrateToV2(connection: SQLiteConnection) {
            // 逐列判断，允许历史上已被手工补过列的库重跑。
            val existing = columnsOf(connection, "persona_state")
            if ("proactive_at" !in existing) {
                connection.exec("ALTER TABLE persona_state ADD COLUMN proactive_at INTEGER NOT NULL DEFAULT 0")
            }
            if ("ignored_streak" !in existing) {
                connection.exec("ALTER TABLE persona_state ADD COLUMN ignored_streak INTEGER NOT NULL DEFAULT 0")
            }
            if ("cooldown_until" !in existing) {
                connection.exec("ALTER TABLE persona_state ADD COLUMN cooldown_until INTEGER NOT NULL DEFAULT 0")
            }
            if ("proactive_count" !in existing) {
                connection.exec("ALTER TABLE persona_state ADD COLUMN proactive_count INTEGER NOT NULL DEFAULT 0")
            }
        }

        private fun columnsOf(connection: SQLiteConnection, table: String): Set<String> {
            val names = mutableSetOf<String>()
            connection.prepare("PRAGMA table_info($table)").use { statement ->
                while (statement.step()) names += statement.getText(1)
            }
            return names
        }

        private fun SQLiteConnection.exec(sql: String) {
            prepare(sql).use { statement -> statement.step() }
        }
    }
}
