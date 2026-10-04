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
import org.json.JSONObject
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
    fun migratesVersion1To17AndPreservesPlanData() {
        migrateAndAssert("migration-1-17.db", 1)
    }

    @Test
    fun migratesVersion10To17AndPreservesPlanData() {
        migrateAndAssert("migration-10-17.db", 10)
    }

    @Test
    fun migratesVersion11To17AndPreservesPlanData() {
        migrateAndAssert("migration-11-17.db", 11)
    }

    @Test
    fun migratesRealVersion12SchemaTo17WithoutLosingExistingRows() {
        val name = "migration-12-17.db"
        createDatabaseFromExport(name, 12).use { helper ->
            val legacy = helper.writableDatabase
            legacy.execSQL(
                "INSERT INTO plans (id, title, description, priority, status, is_synced, " +
                    "created_at, updated_at, source) VALUES " +
                    "(1, 'historical plan', '', 2, '待开始', 0, 100, 100, 'user')"
            )
            legacy.execSQL(
                "INSERT INTO tags (id, name, color, sort_order, is_synced) " +
                    "VALUES (1, 'historical tag', '#6750A4', 0, 0)"
            )
            legacy.execSQL("INSERT INTO plan_tag_cross (plan_id, tag_id) VALUES (1, 1)")
            legacy.execSQL(
                "INSERT INTO gb_health_daily (epoch_day, steps, updated_at) " +
                    "VALUES (20000, 8123, 2000)"
            )
            legacy.execSQL(
                "INSERT INTO focus_sessions (id, plan_id, plan_title_snapshot, main_tag_id, " +
                    "main_tag_name_snapshot, target_duration_sec, started_at, status, " +
                    "active_slot, created_at, updated_at) VALUES " +
                    "(1, 1, 'historical plan', 1, 'historical tag', 1500, 1000, " +
                    "'FOCUSING', 1, 1000, 1000)"
            )
            legacy.execSQL(
                "INSERT INTO focus_events (id, session_id, type, source, started_at, ended_at) " +
                    "VALUES (1, 1, 'SESSION_STARTED', 'USER', 1000, 1000)"
            )
        }

        val database = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*DatabaseModule.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = database.openHelper.writableDatabase
            migrated.query("SELECT title FROM plans WHERE id = 1").use { cursor ->
                assertEquals(true, cursor.moveToFirst())
                assertEquals("historical plan", cursor.getString(0))
            }
            migrated.query("SELECT steps FROM gb_health_daily WHERE epoch_day = 20000").use { cursor ->
                assertEquals(true, cursor.moveToFirst())
                assertEquals(8123, cursor.getInt(0))
            }
            migrated.query("SELECT COUNT(*) FROM plan_tag_cross").use { cursor ->
                cursor.moveToFirst()
                assertEquals(1, cursor.getInt(0))
            }
            migrated.query("SELECT plan_id, main_tag_id FROM focus_sessions WHERE id = 1").use { cursor ->
                assertEquals(true, cursor.moveToFirst())
                assertEquals(1L, cursor.getLong(0))
                assertEquals(1L, cursor.getLong(1))
            }
            migrated.query("SELECT type FROM focus_events WHERE id = 1").use { cursor ->
                assertEquals(true, cursor.moveToFirst())
                assertEquals("SESSION_STARTED", cursor.getString(0))
            }
            listOf("focus_sensor_samples", "focus_sensor_gaps", "focus_hrv_windows")
                .forEach { table ->
                    migrated.query("SELECT COUNT(*) FROM $table").use { cursor ->
                        cursor.moveToFirst()
                        assertEquals(0, cursor.getInt(0))
                    }
                }
        } finally {
            database.close()
        }
    }

    @Test
    fun migratesRealVersion13SchemaTo17AndKeepsExistingWindow() {
        val name = "migration-13-17.db"
        createDatabaseFromExport(name, 13).use { helper ->
            val legacy = helper.writableDatabase
            legacy.execSQL(
                "INSERT INTO focus_sessions (id, plan_id, plan_title_snapshot, main_tag_id, " +
                    "main_tag_name_snapshot, planned_start_at, target_duration_sec, started_at, " +
                    "ended_at, status, result, active_slot, created_at, updated_at) VALUES " +
                    "(1, NULL, 'historical focus', NULL, 'Study', NULL, 1500, 1000, NULL, " +
                    "'FOCUSING', NULL, 1, 1000, 1000)"
            )
            legacy.execSQL(
                "INSERT INTO focus_hrv_windows (session_id, window_started_at, window_ended_at, " +
                    "mean_heart_rate_bpm, valid_rr_count, total_rr_count, coverage, rejection_ratio, " +
                    "quality, quality_reasons_json, rmssd_millis, ln_rmssd, sdnn_millis, " +
                    "hrv_algorithm_version, baseline_mean_heart_rate_bpm, baseline_ln_rmssd, " +
                    "current_load_score, trend, trend_reasons_json, trend_algorithm_version) VALUES " +
                    "(1, 1000, 61000, 72.0, 60, 60, 1.0, 0.0, 'SUFFICIENT', '[]', " +
                    "40.0, 3.68, 45.0, 'hrv-v1', 70.0, 3.8, 20.0, 'BASELINE_RANGE', '[]', 'load-v1')"
            )
        }

        val database = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*DatabaseModule.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = database.openHelper.writableDatabase
            migrated.query(
                "SELECT current_load_score, suggestion_duration_minutes, suggestion_generated_at, " +
                    "suggestion_status, suggestion_responded_at FROM focus_hrv_windows " +
                    "WHERE session_id = 1 AND window_ended_at = 61000"
            ).use { cursor ->
                assertEquals(true, cursor.moveToFirst())
                assertEquals(20.0, cursor.getDouble(0), 0.000_001)
                assertEquals(true, cursor.isNull(1))
                assertEquals(true, cursor.isNull(2))
                assertEquals(true, cursor.isNull(3))
                assertEquals(true, cursor.isNull(4))
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun migratesRealVersion14To17WithoutEnqueuingHistoricalSession() {
        val name = "migration-14-17.db"
        createDatabaseFromExport(name, 14).use { helper ->
            helper.writableDatabase.execSQL(
                "INSERT INTO focus_sessions (id, plan_title_snapshot, main_tag_name_snapshot, " +
                    "target_duration_sec, started_at, ended_at, status, result, created_at, updated_at) " +
                    "VALUES (1, 'historical focus', 'Study', 1500, 1000, 1501000, " +
                    "'COMPLETED', 'COMPLETED', 1000, 1501000)"
            )
        }
        val database = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*DatabaseModule.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val migrated = database.openHelper.writableDatabase
            assertEquals(17, migrated.version)
            migrated.query("SELECT plan_title_snapshot, updated_at FROM focus_sessions WHERE id = 1").use {
                assertEquals(true, it.moveToFirst())
                assertEquals("historical focus", it.getString(0))
                assertEquals(1501000L, it.getLong(1))
            }
            listOf("focus_session_sync_states", "focus_session_sync_chunks", "focus_capture_finalizations").forEach { table ->
                migrated.query("SELECT COUNT(*) FROM $table").use {
                    it.moveToFirst(); assertEquals(0, it.getInt(0))
                }
            }
        } finally { database.close() }
    }

    @Test
    fun migratesRealVersion15To17KeepsFrozenManifestAndDoesNotInventOutcome() {
        val name = "migration-15-17.db"
        createDatabaseFromExport(name, 15).use { helper ->
            val legacy = helper.writableDatabase
            legacy.execSQL("INSERT INTO focus_sessions (id, plan_title_snapshot, main_tag_name_snapshot, " +
                "target_duration_sec, started_at, ended_at, status, result, created_at, updated_at) " +
                "VALUES (1, 'historical focus', 'Study', 1500, 1000, 1501000, 'COMPLETED', 'COMPLETED', 1000, 1501000)")
            legacy.execSQL("INSERT INTO focus_session_sync_states (local_session_id, client_session_id, client_updated_at, " +
                "backend_identity, state, codec_version, manifest_body, server_session_id, attempt_count, next_attempt_at, " +
                "lease_until, created_at, updated_at) VALUES (1, '018f0000-0000-7000-8000-000000000001', " +
                "'1970-01-01T00:25:01.000Z', 'https://backend.invalid/api/v1/', 'COMPLETE', 'focus-compact.v1', " +
                "'frozen synthetic bytes', 901, 0, 0, 0, 1000, 1501000)")
        }
        val database = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*DatabaseModule.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val migrated = database.openHelper.writableDatabase
            assertEquals(17, migrated.version)
            migrated.query("SELECT state, manifest_body, server_session_id FROM focus_session_sync_states WHERE local_session_id = 1").use {
                assertEquals(true, it.moveToFirst())
                assertEquals("COMPLETE", it.getString(0))
                assertEquals("frozen synthetic bytes", it.getString(1))
                assertEquals(901L, it.getLong(2))
            }
            migrated.query("SELECT COUNT(*) FROM focus_plan_outcomes").use {
                it.moveToFirst(); assertEquals(0, it.getInt(0))
            }
        } finally { database.close() }
    }

    @Test
    fun migratesRealVersion16To17KeepsOldRowsAndDoesNotInventAdvice() {
        val name = "migration-16-17.db"
        createDatabaseFromExport(name, 16).use { helper ->
            helper.writableDatabase.execSQL("INSERT INTO ai_cache (`key`, json, updated_at) VALUES ('old-fact', '{\"value\":1}', 42)")
        }
        val database = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*DatabaseModule.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val migrated = database.openHelper.writableDatabase
            assertEquals(17, migrated.version)
            migrated.query("SELECT json, updated_at FROM ai_cache WHERE `key` = 'old-fact'").use {
                assertEquals(true, it.moveToFirst()); assertEquals("{\"value\":1}", it.getString(0)); assertEquals(42L, it.getLong(1))
            }
            listOf("focus_advice_local", "focus_advice_actions", "focus_advice_applications").forEach { table ->
                migrated.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
            }
        } finally { database.close() }
    }

    private fun createDatabaseFromExport(
        name: String,
        version: Int
    ): SupportSQLiteOpenHelper {
        createdDatabases += name
        context.deleteDatabase(name)
        val schema = InstrumentationRegistry.getInstrumentation().context.assets
            .open("com.scheduleplan.data.local.AppDatabase/$version.json")
            .bufferedReader().use { reader -> JSONObject(reader.readText()).getJSONObject("database") }
        val entities = schema.getJSONArray("entities")
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    val placeholder = '$' + "{TABLE_NAME}"
                    for (index in 0 until entities.length()) {
                        val entity = entities.getJSONObject(index)
                        val table = entity.getString("tableName")
                        db.execSQL(entity.getString("createSql").replace(placeholder, table))
                    }
                    for (index in 0 until entities.length()) {
                        val entity = entities.getJSONObject(index)
                        val table = entity.getString("tableName")
                        val indices = entity.getJSONArray("indices")
                        for (indexInTable in 0 until indices.length()) {
                            db.execSQL(
                                indices.getJSONObject(indexInTable).getString("createSql")
                                    .replace(placeholder, table)
                            )
                        }
                    }
                    val setupQueries = schema.getJSONArray("setupQueries")
                    for (index in 0 until setupQueries.length()) {
                        db.execSQL(setupQueries.getString(index))
                    }
                }

                override fun onUpgrade(
                    db: SupportSQLiteDatabase,
                    oldVersion: Int,
                    newVersion: Int
                ) = Unit
            })
            .build()
        return FrameworkSQLiteOpenHelperFactory().create(configuration)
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
            listOf("focus_sensor_samples", "focus_sensor_gaps", "focus_hrv_windows")
                .forEach { table ->
                    sqlite.query("SELECT COUNT(*) FROM $table").use { cursor ->
                        cursor.moveToFirst()
                        assertEquals(0, cursor.getInt(0))
                    }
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
