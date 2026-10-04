package com.scheduleplan.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.dao.AiCacheDao
import com.scheduleplan.data.local.dao.AiMessageDao
import com.scheduleplan.data.local.dao.GbHealthDailyDao
import com.scheduleplan.data.local.dao.FocusSessionDao
import com.scheduleplan.data.local.dao.FocusPhysiologyDao
import com.scheduleplan.data.local.dao.PlanDao
import com.scheduleplan.data.local.dao.PendingSyncDao
import com.scheduleplan.data.local.dao.SyncMetadataDao
import com.scheduleplan.data.local.dao.TagDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            "schedule_plan.db"
        )
            .addMigrations(*MIGRATIONS)
            .build()

    @Provides
    fun provideAiCacheDao(database: AppDatabase): AiCacheDao = database.aiCacheDao()

    @Provides
    fun provideAiMessageDao(database: AppDatabase): AiMessageDao = database.aiMessageDao()

    @Provides
    fun provideAiPendingWriteDao(database: AppDatabase): com.scheduleplan.data.local.dao.AiPendingWriteDao =
        database.aiPendingWriteDao()

    @Provides
    fun provideGbHealthDailyDao(database: AppDatabase): GbHealthDailyDao = database.gbHealthDailyDao()

    @Provides
    fun provideFocusSessionDao(database: AppDatabase): FocusSessionDao = database.focusSessionDao()

    @Provides
    fun provideFocusPhysiologyDao(database: AppDatabase): FocusPhysiologyDao =
        database.focusPhysiologyDao()

    @Provides
    fun providePlanDao(database: AppDatabase): PlanDao = database.planDao()

    @Provides
    fun provideTagDao(database: AppDatabase): TagDao = database.tagDao()

    @Provides
    fun provideSyncMetadataDao(database: AppDatabase): SyncMetadataDao = database.syncMetadataDao()

    @Provides
    fun providePendingSyncDao(database: AppDatabase): PendingSyncDao = database.pendingSyncDao()

    private val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE plans ADD COLUMN server_id INTEGER")
            db.execSQL("ALTER TABLE tags ADD COLUMN server_id INTEGER")
        }
    }

    private val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `sync_metadata` (" +
                    "`id` INTEGER NOT NULL, `last_sync_at` INTEGER, " +
                    "`status` TEXT NOT NULL, `message` TEXT, PRIMARY KEY(`id`))"
            )
        }
    }

    private val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `pending_syncs` (" +
                    "`id` INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, " +
                    "`entity_type` TEXT NOT NULL, `action` TEXT NOT NULL, " +
                    "`entity_id` INTEGER NOT NULL, `created_at` INTEGER NOT NULL)"
            )
        }
    }

    private val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE pending_syncs ADD COLUMN server_id INTEGER")
        }
    }

    private val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_plan_tag_cross_tag_id ON plan_tag_cross(tag_id)"
            )
        }
    }

    private val MIGRATION_6_7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `ai_messages` (" +
                    "`id` INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, " +
                    "`session_id` TEXT NOT NULL, `role` TEXT NOT NULL, " +
                    "`content` TEXT NOT NULL, `thinking` TEXT, " +
                    "`created_at` INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_ai_messages_session_id " +
                    "ON ai_messages(session_id)"
            )
        }
    }

    private val MIGRATION_7_8 = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE plans ADD COLUMN source TEXT NOT NULL DEFAULT 'user'")
        }
    }

    private val MIGRATION_8_9 = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `ai_cache` (" +
                    "`key` TEXT NOT NULL, `json` TEXT NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`key`))"
            )
        }
    }

    private val MIGRATION_9_10 = object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `ai_messages` ADD COLUMN `uploaded` INTEGER NOT NULL DEFAULT 1"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `ai_pending_writes` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`kind` TEXT NOT NULL, `payload` TEXT NOT NULL, " +
                    "`created_at` INTEGER NOT NULL)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_pending_writes_kind` ON `ai_pending_writes` (`kind`)")
        }
    }

    // 列名与 GbHealthDailyEntity 的 @ColumnInfo 一字不差（迁移校验红线，见排障 4.14/4.25）
    private val MIGRATION_10_11 = object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `gb_health_daily` (" +
                    "`epoch_day` INTEGER NOT NULL, " +
                    "`steps` INTEGER NOT NULL, " +
                    "`calories` INTEGER, `hr_resting` INTEGER, `hr_avg` INTEGER, `hr_max` INTEGER, " +
                    "`spo2_avg` INTEGER, `stress_avg` INTEGER, " +
                    "`sleep_total_min` INTEGER, `sleep_deep_min` INTEGER, `sleep_light_min` INTEGER, " +
                    "`sleep_rem_min` INTEGER, `sleep_start_ts` INTEGER, `sleep_end_ts` INTEGER, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`epoch_day`))"
            )
        }
    }

    private val MIGRATION_11_12 = object : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `focus_sessions` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`plan_id` INTEGER, `plan_title_snapshot` TEXT NOT NULL, " +
                    "`main_tag_id` INTEGER, `main_tag_name_snapshot` TEXT NOT NULL, " +
                    "`planned_start_at` INTEGER, `target_duration_sec` INTEGER NOT NULL, " +
                    "`started_at` INTEGER NOT NULL, `ended_at` INTEGER, " +
                    "`status` TEXT NOT NULL, `result` TEXT, `active_slot` INTEGER, " +
                    "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`plan_id`) REFERENCES `plans`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE SET NULL, " +
                    "FOREIGN KEY(`main_tag_id`) REFERENCES `tags`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE SET NULL)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_focus_sessions_plan_id` " +
                    "ON `focus_sessions` (`plan_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_focus_sessions_main_tag_id` " +
                    "ON `focus_sessions` (`main_tag_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_focus_sessions_status` " +
                    "ON `focus_sessions` (`status`)"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_focus_sessions_active_slot` " +
                    "ON `focus_sessions` (`active_slot`)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `focus_events` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`session_id` INTEGER NOT NULL, `type` TEXT NOT NULL, " +
                    "`source` TEXT NOT NULL, `started_at` INTEGER NOT NULL, " +
                    "`ended_at` INTEGER, `reason` TEXT, `open_marker` INTEGER, " +
                    "FOREIGN KEY(`session_id`) REFERENCES `focus_sessions`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_focus_events_session_id` " +
                    "ON `focus_events` (`session_id`)"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_focus_events_session_id_type_open_marker` " +
                    "ON `focus_events` (`session_id`, `type`, `open_marker`)"
            )
        }
    }

    private val MIGRATION_12_13 = object : Migration(12, 13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `focus_sensor_samples` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`session_id` INTEGER NOT NULL, `connection_generation` INTEGER NOT NULL, " +
                    "`sequence_no` INTEGER NOT NULL, `received_at` INTEGER NOT NULL, " +
                    "`heart_rate_bpm` INTEGER NOT NULL, `rr_source` TEXT NOT NULL, " +
                    "`rr_raw_json` TEXT NOT NULL, `energy_expended` INTEGER, " +
                    "`sensor_contact` TEXT NOT NULL, " +
                    "FOREIGN KEY(`session_id`) REFERENCES `focus_sessions`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS " +
                    "`index_focus_sensor_samples_session_id_connection_generation_sequence_no` " +
                    "ON `focus_sensor_samples` (`session_id`, `connection_generation`, `sequence_no`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_focus_sensor_samples_session_id_received_at` " +
                    "ON `focus_sensor_samples` (`session_id`, `received_at`)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `focus_sensor_gaps` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`session_id` INTEGER NOT NULL, `started_at` INTEGER NOT NULL, " +
                    "`ended_at` INTEGER, `reason` TEXT NOT NULL, `open_marker` INTEGER, " +
                    "FOREIGN KEY(`session_id`) REFERENCES `focus_sessions`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_focus_sensor_gaps_session_id_open_marker` " +
                    "ON `focus_sensor_gaps` (`session_id`, `open_marker`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_focus_sensor_gaps_session_id_started_at` " +
                    "ON `focus_sensor_gaps` (`session_id`, `started_at`)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `focus_hrv_windows` (" +
                    "`session_id` INTEGER NOT NULL, `window_started_at` INTEGER NOT NULL, " +
                    "`window_ended_at` INTEGER NOT NULL, `mean_heart_rate_bpm` REAL, " +
                    "`valid_rr_count` INTEGER NOT NULL, `total_rr_count` INTEGER NOT NULL, " +
                    "`coverage` REAL NOT NULL, `rejection_ratio` REAL, " +
                    "`quality` TEXT NOT NULL, `quality_reasons_json` TEXT NOT NULL, " +
                    "`rmssd_millis` REAL, `ln_rmssd` REAL, `sdnn_millis` REAL, " +
                    "`hrv_algorithm_version` TEXT NOT NULL, " +
                    "`baseline_mean_heart_rate_bpm` REAL, `baseline_ln_rmssd` REAL, " +
                    "`current_load_score` REAL, `trend` TEXT NOT NULL, " +
                    "`trend_reasons_json` TEXT NOT NULL, `trend_algorithm_version` TEXT NOT NULL, " +
                    "PRIMARY KEY(`session_id`, `window_ended_at`), " +
                    "FOREIGN KEY(`session_id`) REFERENCES `focus_sessions`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
        }
    }

    private val MIGRATION_13_14 = object : Migration(13, 14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `focus_hrv_windows` " +
                    "ADD COLUMN `suggestion_duration_minutes` INTEGER"
            )
            db.execSQL(
                "ALTER TABLE `focus_hrv_windows` " +
                    "ADD COLUMN `suggestion_generated_at` INTEGER"
            )
            db.execSQL(
                "ALTER TABLE `focus_hrv_windows` " +
                    "ADD COLUMN `suggestion_status` TEXT"
            )
            db.execSQL(
                "ALTER TABLE `focus_hrv_windows` " +
                    "ADD COLUMN `suggestion_responded_at` INTEGER"
            )
        }
    }

    private val MIGRATION_14_15 = object : Migration(14, 15) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE `focus_capture_finalizations` (`local_session_id` INTEGER NOT NULL, " +
                "`state` TEXT NOT NULL, PRIMARY KEY(`local_session_id`), " +
                "FOREIGN KEY(`local_session_id`) REFERENCES `focus_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            db.execSQL("CREATE TABLE `focus_session_sync_states` (" +
                "`local_session_id` INTEGER NOT NULL, `client_session_id` TEXT NOT NULL, " +
                "`client_updated_at` TEXT NOT NULL, `backend_identity` TEXT NOT NULL, `state` TEXT NOT NULL, " +
                "`codec_version` TEXT NOT NULL, `manifest_body` TEXT, `server_session_id` INTEGER, " +
                "`remote_status_json` TEXT, `attempt_count` INTEGER NOT NULL, `next_attempt_at` INTEGER NOT NULL, " +
                "`last_error_code` TEXT, `lease_token` TEXT, `lease_until` INTEGER NOT NULL, " +
                "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`local_session_id`), " +
                "FOREIGN KEY(`local_session_id`) REFERENCES `focus_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            db.execSQL("CREATE UNIQUE INDEX `index_focus_session_sync_states_client_session_id` " +
                "ON `focus_session_sync_states` (`client_session_id`)")
            db.execSQL("CREATE INDEX `index_focus_session_sync_states_state_next_attempt_at` " +
                "ON `focus_session_sync_states` (`state`, `next_attempt_at`)")
            db.execSQL("CREATE TABLE `focus_session_sync_chunks` (" +
                "`local_session_id` INTEGER NOT NULL, `client_updated_at` TEXT NOT NULL, `data_type` TEXT NOT NULL, " +
                "`chunk_index` INTEGER NOT NULL, `total_chunks` INTEGER NOT NULL, `record_count` INTEGER NOT NULL, " +
                "`records_sha256` TEXT NOT NULL, `records_json` TEXT NOT NULL, `body` TEXT NOT NULL, " +
                "PRIMARY KEY(`local_session_id`, `data_type`, `chunk_index`), " +
                "FOREIGN KEY(`local_session_id`) REFERENCES `focus_session_sync_states`(`local_session_id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)")
        }
    }

    private val MIGRATION_15_16 = object : Migration(15, 16) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE `focus_plan_outcomes` (`local_session_id` INTEGER NOT NULL, " +
                "`plan_server_id` INTEGER, `observed_at` INTEGER NOT NULL, `client_updated_at` TEXT NOT NULL, " +
                "`result` TEXT NOT NULL, `unavailable_reason` TEXT, `backend_identity` TEXT NOT NULL, " +
                "`state` TEXT NOT NULL, `body` TEXT, `next_attempt_at` INTEGER NOT NULL, " +
                "`attempt_count` INTEGER NOT NULL, `last_error_code` TEXT, `lease_token` TEXT, " +
                "`lease_until` INTEGER NOT NULL, PRIMARY KEY(`local_session_id`), " +
                "FOREIGN KEY(`local_session_id`) REFERENCES `focus_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
        }
    }

    private val MIGRATION_16_17 = object : Migration(16, 17) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE `focus_advice_local` (`backend_identity` TEXT NOT NULL, `advice_id` INTEGER NOT NULL, " +
                "`json` TEXT NOT NULL, PRIMARY KEY(`backend_identity`, `advice_id`))")
            db.execSQL("CREATE TABLE `focus_advice_actions` (`backend_identity` TEXT NOT NULL, `intent_key` TEXT NOT NULL, " +
                "`operation` TEXT NOT NULL, `advice_id` INTEGER, `body` TEXT NOT NULL, `receipt_json` TEXT, " +
                "PRIMARY KEY(`backend_identity`, `intent_key`))")
            db.execSQL("CREATE TABLE `focus_advice_applications` (`backend_identity` TEXT NOT NULL, " +
                "`local_session_id` INTEGER NOT NULL, `advice_id` INTEGER NOT NULL, `request_id` TEXT NOT NULL, " +
                "`body` TEXT, `state` TEXT NOT NULL, `last_error` TEXT, PRIMARY KEY(`backend_identity`, `local_session_id`), " +
                "FOREIGN KEY(`local_session_id`) REFERENCES `focus_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            db.execSQL("CREATE INDEX `index_focus_advice_applications_local_session_id` ON `focus_advice_applications` (`local_session_id`)")
        }
    }

    internal val MIGRATIONS: Array<Migration> by lazy {
        arrayOf(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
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
            MIGRATION_16_17
        )
    }
}
