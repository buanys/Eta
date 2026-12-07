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
        PersonaLifeEntity::class,
        PersonaThreadEntity::class,
        PersonaDayEntity::class,
        PersonaNoteEntity::class,
        PersonaGrowthEntity::class,
    ],
    version = 7,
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
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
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

        /**
         * v6 → v7：成长记录补 `detail`。
         *
         * 五维变化用它存空；卡里加/删的喜欢、讨厌、在意用它存那一条原文，撤销时照它删。
         */
        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(connection: SQLiteConnection) = migrateToV7(connection)
        }

        internal fun migrateToV7(connection: SQLiteConnection) {
            if ("detail" !in columnsOf(connection, "persona_growth")) {
                connection.exec("ALTER TABLE persona_growth ADD COLUMN detail TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * v5 → v6：每周成长记录。
         *
         * 只追加，撤销是打标记不是删除——「她为什么变成现在这样」要能一路查回去。
         */
        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(connection: SQLiteConnection) = migrateToV6(connection)
        }

        internal fun migrateToV6(connection: SQLiteConnection) {
            connection.exec(
                "CREATE TABLE IF NOT EXISTS `persona_growth` (" +
                    "`id` TEXT NOT NULL, `trait` TEXT NOT NULL, " +
                    "`before_value` REAL NOT NULL, `after_value` REAL NOT NULL, " +
                    "`because` TEXT NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "`undone` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))",
            )
            connection.exec(
                "CREATE INDEX IF NOT EXISTS `index_persona_growth_created_at` " +
                    "ON `persona_growth` (`created_at`)",
            )
        }

        /**
         * v4 → v5：日记卡片与读过的。
         *
         * 两张表都是"历史"，只追加；日记按天一张（同一天重写就覆盖），
         * 读过的连失败记录一起留——那是它不编的证据。
         */
        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(connection: SQLiteConnection) = migrateToV5(connection)
        }

        internal fun migrateToV5(connection: SQLiteConnection) {
            connection.exec(
                "CREATE TABLE IF NOT EXISTS `persona_days` (" +
                    "`day` TEXT NOT NULL, `title` TEXT NOT NULL, `summary` TEXT NOT NULL, " +
                    "`feeling` TEXT NOT NULL DEFAULT '', `moments_json` TEXT NOT NULL DEFAULT '[]', " +
                    "`created_at` INTEGER NOT NULL, PRIMARY KEY(`day`))",
            )
            connection.exec(
                "CREATE TABLE IF NOT EXISTS `persona_notes` (" +
                    "`id` TEXT NOT NULL, `topic` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                    "`url` TEXT NOT NULL DEFAULT '', `feeling` TEXT NOT NULL DEFAULT '', " +
                    "`share` REAL NOT NULL DEFAULT 0, `why` TEXT NOT NULL DEFAULT '', " +
                    "`ok` INTEGER NOT NULL DEFAULT 1, `created_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))",
            )
            connection.exec(
                "CREATE INDEX IF NOT EXISTS `index_persona_notes_created_at` " +
                    "ON `persona_notes` (`created_at`)",
            )
        }

        /**
         * v3 → v4：进行中的事。
         *
         * 单独一张表而不是塞进 life JSON：这些条目会被单独查询（到期、按 owner），
         * 也需要单独的索引；JSON 里翻找是给自己找麻烦。
         */
        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(connection: SQLiteConnection) = migrateToV4(connection)
        }

        internal fun migrateToV4(connection: SQLiteConnection) {
            connection.exec(
                "CREATE TABLE IF NOT EXISTS `persona_threads` (" +
                    "`id` TEXT NOT NULL, `title` TEXT NOT NULL, `stage` TEXT NOT NULL DEFAULT '', " +
                    "`owner` TEXT NOT NULL DEFAULT 'user', `next_check_at` INTEGER NOT NULL DEFAULT 0, " +
                    "`last_asked_at` INTEGER NOT NULL DEFAULT 0, `status` TEXT NOT NULL DEFAULT 'open', " +
                    "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            )
            connection.exec(
                "CREATE INDEX IF NOT EXISTS `index_persona_threads_status_next_check_at` " +
                    "ON `persona_threads` (`status`, `next_check_at`)",
            )
            connection.exec(
                "CREATE INDEX IF NOT EXISTS `index_persona_threads_owner` ON `persona_threads` (`owner`)",
            )
        }

        /**
         * v2 → v3：一条命。新增 `persona_life`（整块 JSON 一行），事件流补 `session_id` 与索引。
         *
         * 旧 `persona_state` 不删：首次读取时用它给新状态做种子（见 `PersonaLifeStore.seed`），
         * 之后它只是历史。事件表不加条数上限，只有老数据会被裁掉。
         */
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(connection: SQLiteConnection) = migrateToV3(connection)
        }

        internal fun migrateToV3(connection: SQLiteConnection) {
            connection.exec(
                "CREATE TABLE IF NOT EXISTS `persona_life` (" +
                    "`id` INTEGER NOT NULL, `json` TEXT NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))",
            )
            val events = columnsOf(connection, "persona_events")
            if ("session_id" !in events) {
                connection.exec("ALTER TABLE persona_events ADD COLUMN session_id TEXT")
            }
            connection.exec(
                "CREATE INDEX IF NOT EXISTS `index_persona_events_created_at` " +
                    "ON `persona_events` (`created_at`)",
            )
            connection.exec(
                "CREATE INDEX IF NOT EXISTS `index_persona_events_kind` ON `persona_events` (`kind`)",
            )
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
