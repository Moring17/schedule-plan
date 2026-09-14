package com.scheduleplan.data.local

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.scheduleplan.di.DatabaseModule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseMigrationTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val createdDatabases = mutableListOf<String>()

    @After
    fun cleanUp() {
        createdDatabases.forEach(context::deleteDatabase)
    }

    @Test
    fun migratesVersion1To12AndPreservesPlanData() {
        migrateAndAssert("migration-1-12.db", 1)
    }

    @Test
    fun migratesVersion10To12AndPreservesPlanData() {
        migrateAndAssert("migration-10-12.db", 10)
    }

    @Test
    fun migratesVersion11To12AndPreservesPlanData() {
        migrateAndAssert("migration-11-12.db", 11)
    }

    private fun migrateAndAssert(name: String, legacyVersion: Int) {
        createLegacyDatabase(name, legacyVersion)
        val database = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*DatabaseModule.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val sqlite = database.openHelper.writableDatabase
            sqlite.query(
                "SELECT title, source, server_id FROM plans WHERE id = 1"
            ).use { cursor ->
                assertEquals(true, cursor.moveToFirst())
                assertEquals("historical plan", cursor.getString(0))
                assertEquals("user", cursor.getString(1))
                assertEquals(true, cursor.isNull(2))
            }
            sqlite.query("SELECT COUNT(*) FROM plan_tag_cross").use { cursor ->
                cursor.moveToFirst()
                assertEquals(1, cursor.getInt(0))
            }
            sqlite.query("SELECT COUNT(*) FROM gb_health_daily").use { cursor ->
                cursor.moveToFirst()
                assertEquals(0, cursor.getInt(0))
            }
            sqlite.query("SELECT COUNT(*) FROM focus_sessions").use { cursor ->
                cursor.moveToFirst()
                assertEquals(0, cursor.getInt(0))
            }
            sqlite.query("SELECT COUNT(*) FROM focus_events").use { cursor ->
                cursor.moveToFirst()
                assertEquals(0, cursor.getInt(0))
            }
            sqlite.execSQL(
                "INSERT INTO focus_sessions (" +
                    "id, plan_id, plan_title_snapshot, main_tag_id, main_tag_name_snapshot, " +
                    "planned_start_at, target_duration_sec, started_at, ended_at, status, result, " +
                    "active_slot, created_at, updated_at) VALUES (" +
                    "1, 1, 'historical plan', 1, 'historical tag', NULL, 1500, 1000, NULL, " +
                    "'FOCUSING', NULL, 1, 1000, 1000)"
            )
            sqlite.execSQL(
                "INSERT INTO focus_events (" +
                    "id, session_id, type, source, started_at, ended_at, reason, open_marker) " +
                    "VALUES (1, 1, 'SESSION_STARTED', 'USER', 1000, 1000, NULL, NULL)"
            )
            sqlite.execSQL("DELETE FROM tags WHERE id = 1")
            sqlite.execSQL("DELETE FROM plans WHERE id = 1")
            sqlite.query(
                "SELECT plan_id, plan_title_snapshot, main_tag_id, main_tag_name_snapshot " +
                    "FROM focus_sessions WHERE id = 1"
            ).use { cursor ->
                assertEquals(true, cursor.moveToFirst())
                assertEquals(true, cursor.isNull(0))
                assertEquals("historical plan", cursor.getString(1))
                assertEquals(true, cursor.isNull(2))
                assertEquals("historical tag", cursor.getString(3))
            }
            sqlite.query("SELECT COUNT(*) FROM focus_events WHERE session_id = 1").use { cursor ->
                cursor.moveToFirst()
                assertEquals(1, cursor.getInt(0))
            }
        } finally {
            database.close()
        }
    }

    private fun createLegacyDatabase(name: String, version: Int) {
        createdDatabases += name
        context.deleteDatabase(name)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    createVersion1Schema(db)
                    seedVersion1Data(db)
                    DatabaseModule.MIGRATIONS
                        .filter { it.endVersion <= version }
                        .forEach { it.migrate(db) }
                }

                override fun onUpgrade(
                    db: SupportSQLiteDatabase,
                    oldVersion: Int,
                    newVersion: Int
                ) = Unit
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(configuration).use { helper ->
            helper.writableDatabase
        }
    }

    private fun createVersion1Schema(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS plans (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "title TEXT NOT NULL, description TEXT NOT NULL, " +
                "start_time INTEGER, end_time INTEGER, priority INTEGER NOT NULL, " +
                "status TEXT NOT NULL, is_synced INTEGER NOT NULL, " +
                "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS tags (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "name TEXT NOT NULL, color TEXT NOT NULL, sort_order INTEGER NOT NULL, " +
                "is_synced INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS plan_tag_cross (" +
                "plan_id INTEGER NOT NULL, tag_id INTEGER NOT NULL, " +
                "PRIMARY KEY(plan_id, tag_id))"
        )
    }

    private fun seedVersion1Data(db: SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO plans " +
                "(id, title, description, priority, status, is_synced, created_at, updated_at) " +
                "VALUES (1, 'historical plan', '', 2, '待开始', 0, 100, 100)"
        )
        db.execSQL(
            "INSERT INTO tags (id, name, color, sort_order, is_synced) " +
                "VALUES (1, 'historical tag', '#6750A4', 0, 0)"
        )
        db.execSQL("INSERT INTO plan_tag_cross (plan_id, tag_id) VALUES (1, 1)")
    }
}
