package io.github.mangi.eta.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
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
    version = 1,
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
                .build()
    }
}
