package com.scheduleplan.data.health

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.DocumentsContract
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Gadgetbridge Intent API 动作（GB 侧需开启 设置→开发者选项→Intent API）。 */
object GbIntents {
    /** 正式版包名；nightly 构建的包名多 .nightly 后缀，两处都要兼容。 */
    const val GB_PACKAGE = "nodomain.freeyourgadget.gadgetbridge"
    const val GB_PACKAGE_NIGHTLY = "nodomain.freeyourgadget.gadgetbridge.nightly"

    val GB_PACKAGES = listOf(GB_PACKAGE, GB_PACKAGE_NIGHTLY)

    /** 触发手环数据同步（完成时 GB 会广播 ACTIVITY_SYNC_FINISH）。 */
    const val ACTION_ACTIVITY_SYNC = "$GB_PACKAGE.command.ACTIVITY_SYNC"

    /** 触发数据库导出（文档正文写 TRIGGER_EXPORT，示例用 TRIGGER_DATABASE_EXPORT，两个都发以保兼容）。 */
    const val ACTION_TRIGGER_DB_EXPORT = "$GB_PACKAGE.command.TRIGGER_DATABASE_EXPORT"
    const val ACTION_TRIGGER_DB_EXPORT_ALT = "$GB_PACKAGE.command.TRIGGER_EXPORT"

    /** 导出成功/失败广播。 */
    const val ACTION_DATABASE_EXPORT_SUCCESS = "$GB_PACKAGE.action.DATABASE_EXPORT_SUCCESS"
    const val ACTION_DATABASE_EXPORT_FAIL = "$GB_PACKAGE.action.DATABASE_EXPORT_FAIL"
}

data class GbSleepSession(
    /** 入睡时间（毫秒）。 */
    val startTs: Long,
    /** 醒来时间（毫秒）。 */
    val endTs: Long,
    val totalMin: Int,
    val deepMin: Int,
    val lightMin: Int,
    val remMin: Int,
    val awakeMin: Int
)

/** 从 Gadgetbridge 导出库解析出的一次健康快照。 */
data class GbHealthSnapshot(
    val steps: Int = 0,
    val calories: Int? = null,
    val hrResting: Int? = null,
    val hrAvg: Int? = null,
    val hrMax: Int? = null,
    val spo2: Int? = null,
    val stress: Int? = null,
    val lastNightSleep: GbSleepSession? = null,
    /** 步数/心率所属日期（epoch day），用于提示数据新旧。 */
    val dataDay: Long = 0L,
    /** 本快照解析时间（毫秒）。 */
    val updatedAt: Long = 0L
) {
    fun dataDateText(): String =
        LocalDate.ofEpochDay(dataDay).let { "${it.monthValue}月${it.dayOfMonth}日" }
}

private val Context.gbHealthDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "gb_health_preferences"
)

/** Gadgetbridge 健康数据持久化：导出目录 URI + 最新快照 JSON。 */
@Singleton
class GbHealthPreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val gson = Gson()

    data class GbState(
        val exportTreeUri: String = "",
        val snapshot: GbHealthSnapshot? = null,
        val lastImportAt: Long = 0L
    )

    val state: Flow<GbState> = context.gbHealthDataStore.data.map { prefs ->
        val json = prefs[KEY_SNAPSHOT]
        GbState(
            exportTreeUri = prefs[KEY_TREE_URI] ?: "",
            snapshot = json?.let {
                runCatching { gson.fromJson(it, GbHealthSnapshot::class.java) }.getOrNull()
            },
            lastImportAt = prefs[KEY_LAST_IMPORT] ?: 0L
        )
    }

    suspend fun setExportTreeUri(uri: String) {
        context.gbHealthDataStore.edit { it[KEY_TREE_URI] = uri }
    }

    suspend fun saveSnapshot(snapshot: GbHealthSnapshot) {
        context.gbHealthDataStore.edit {
            it[KEY_SNAPSHOT] = gson.toJson(snapshot)
            it[KEY_LAST_IMPORT] = System.currentTimeMillis()
        }
    }

    suspend fun snapshotOnce(): GbHealthSnapshot? = state.first().snapshot

    private companion object {
        val KEY_TREE_URI = stringPreferencesKey("export_tree_uri")
        val KEY_SNAPSHOT = stringPreferencesKey("snapshot_json")
        val KEY_LAST_IMPORT = longPreferencesKey("last_import_at")
    }
}

/**
 * Gadgetbridge 健康数据导入器：不依赖 Shizuku/root。
 * 数据通路：GB「自动导出」把 SQLite 库写到用户选的目录 → 本 App 用 SAF 读同一目录
 * → 拷到缓存后用 SQLite 只读查询（红米 Watch 5 等小米系设备用 XIAOMI_* 表）。
 */
@Singleton
class GadgetbridgeImporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: GbHealthPreferences
) {

    /** 广播让 GB 立即同步手环并导出数据库（需 GB 开启 Intent API，同步还需设备级开启）。 */
    fun sendSyncAndExportIntents() {
        sendToGb(Intent(GbIntents.ACTION_ACTIVITY_SYNC))
        sendToGb(Intent(GbIntents.ACTION_TRIGGER_DB_EXPORT))
        sendToGb(Intent(GbIntents.ACTION_TRIGGER_DB_EXPORT_ALT))
    }

    private fun sendToGb(intent: Intent) {
        for (pkg in GbIntents.GB_PACKAGES) {
            runCatching {
                intent.`package` = pkg
                context.sendBroadcast(intent)
            }
        }
    }

    /** 从已保存的导出目录刷新快照；失败抛异常（含未选目录）。 */
    suspend fun refresh(): GbHealthSnapshot? = withContext(Dispatchers.IO) {
        val uri = preferences.state.first().exportTreeUri
        if (uri.isBlank()) throw IllegalStateException("还没选择 Gadgetbridge 导出目录")
        refreshFromTree(Uri.parse(uri))
    }

    /** 从 SAF 目录树里找 GB 导出的 SQLite 库并解析、落盘。 */
    suspend fun refreshFromTree(treeUri: Uri): GbHealthSnapshot? = withContext(Dispatchers.IO) {
        val dbDocId = findDatabaseDocument(treeUri)
            ?: throw IllegalStateException("目录里没有 Gadgetbridge 数据库文件（先在 GB 里导出一次）")
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, dbDocId)
        val cacheFile = java.io.File(context.cacheDir, "gb_read.sqlite")
        try {
            context.contentResolver.openInputStream(docUri)?.use { input ->
                cacheFile.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("无法读取导出文件")
            val snapshot = parseDatabase(cacheFile)
            preferences.saveSnapshot(snapshot)
            snapshot
        } finally {
            cacheFile.delete()
            java.io.File(cacheFile.path + "-wal").delete()
            java.io.File(cacheFile.path + "-shm").delete()
        }
    }

    /** 在目录树里找导出的库：标准名 Gadgetbridge（无扩展名）或 Gadgetbridge.db。 */
    private fun findDatabaseDocument(treeUri: Uri): String? {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        var exact: String? = null
        var fuzzy: String? = null
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
            val idIdx = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (c.moveToNext()) {
                val name = c.getString(nameIdx) ?: continue
                val id = c.getString(idIdx)
                when {
                    name.equals("Gadgetbridge", ignoreCase = true) -> if (exact == null) exact = id
                    name.equals("Gadgetbridge.db", ignoreCase = true) -> if (exact == null) exact = id
                    name.startsWith("Gadgetbridge", ignoreCase = true) -> if (fuzzy == null) fuzzy = id
                }
            }
        }
        return exact ?: fuzzy
    }

    /** 打开拷贝出的库并解析快照；小米系设备查 XIAOMI_* 表，其它设备回退通用表（仅步数/心率）。 */
    internal fun parseDatabase(file: java.io.File): GbHealthSnapshot {
        val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val tables = hashSetOf<String>()
            db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
                while (c.moveToNext()) tables.add(c.getString(0).uppercase())
            }
            return if (tables.contains("XIAOMI_ACTIVITY_SAMPLE") || tables.contains("XIAOMI_DAILY_SUMMARY_SAMPLE")) {
                parseXiaomi(db)
            } else {
                parseGeneric(db)
            }
        } finally {
            db.close()
        }
    }

    /** 红米 Watch 5 / 小米系：汇总表 + 明细表 + 睡眠表。 */
    private fun parseXiaomi(db: SQLiteDatabase): GbHealthSnapshot {
        val zone = ZoneId.systemDefault()
        val todayStartMs = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()

        // 汇总表取最近两条（今天优先，今天还没出数则用昨天的），时间戳兼容秒/毫秒
        var steps = 0
        var calories: Int? = null
        var hrResting: Int? = null
        var hrAvg: Int? = null
        var hrMax: Int? = null
        var spo2: Int? = null
        var stress: Int? = null
        var dataDay = LocalDate.now().toEpochDay()
        runCatching {
            db.query(
                "XIAOMI_DAILY_SUMMARY_SAMPLE",
                arrayOf("TIMESTAMP", "STEPS", "CALORIES", "HR_RESTING", "HR_MAX", "HR_MIN", "HR_AVG", "SPO2_AVG", "STRESS_AVG"),
                "TIMESTAMP >= ?",
                arrayOf((todayStartMs - 2 * DAY_MS).toString()),
                null, null, "TIMESTAMP DESC"
            )
        }.getOrNull()?.use { c ->
            while (c.moveToNext()) {
                val ts = normalizeMs(c.getLong(0))
                val day = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
                val daySteps = c.getInt(1)
                val daySpo2 = intOrNull(c, 7)?.takeIf { it in 50..100 }
                val dayStress = intOrNull(c, 8)?.takeIf { it in 0..100 }
                if (day == LocalDate.now() && daySteps > 0) {
                    steps = daySteps
                    calories = intOrNull(c, 2)
                    hrResting = intOrNull(c, 3)
                    hrMax = intOrNull(c, 4)
                    hrAvg = intOrNull(c, 6)
                    spo2 = daySpo2
                    stress = dayStress
                    dataDay = day.toEpochDay()
                    break
                }
                if (daySteps > 0 && steps == 0) {
                    // 今天还没同步到汇总时，退而取最近一天
                    steps = daySteps
                    calories = intOrNull(c, 2)
                    hrResting = intOrNull(c, 3)
                    hrMax = intOrNull(c, 4)
                    hrAvg = intOrNull(c, 6)
                    spo2 = daySpo2
                    stress = dayStress
                    dataDay = day.toEpochDay()
                }
            }
        }

        // 明细表兜底补步数/心率，并在汇总表没给出血氧/压力时用最新瞬时值补
        runCatching {
            db.query(
                "XIAOMI_ACTIVITY_SAMPLE",
                arrayOf("TIMESTAMP", "HEART_RATE", "STEPS", "SPO2", "STRESS"),
                "TIMESTAMP >= ?",
                arrayOf(((todayStartMs - 2 * DAY_MS) / 1000).toString()),
                null, null, "TIMESTAMP DESC"
            )
        }.getOrNull()?.use { c ->
            var fallbackSteps = 0
            var fallbackHrSum = 0L
            var fallbackHrCount = 0
            var fallbackHrMax = 0
            while (c.moveToNext()) {
                val ts = normalizeMs(c.getLong(0))
                if (ts >= todayStartMs) {
                    val s = c.getInt(2)
                    if (s > fallbackSteps) fallbackSteps = s
                    val hr = intOrNull(c, 1)
                    if (hr != null && hr > 0) {
                        fallbackHrSum += hr
                        fallbackHrCount++
                        if (hr > fallbackHrMax) fallbackHrMax = hr
                    }
                }
                if (spo2 == null) spo2 = intOrNull(c, 3)?.takeIf { it in 50..100 }
                // 压力瞬时值 0 表示未测量，不能当有效值放行（见排障 4.37）
                if (stress == null) stress = intOrNull(c, 4)?.takeIf { it in 1..100 }
            }
            if (steps == 0 && fallbackSteps > 0) {
                steps = fallbackSteps
                dataDay = LocalDate.now().toEpochDay()
            }
            if (hrAvg == null && fallbackHrCount > 0) {
                hrAvg = (fallbackHrSum / fallbackHrCount).toInt()
                hrMax = fallbackHrMax
                dataDay = LocalDate.now().toEpochDay()
            }
        }

        return GbHealthSnapshot(
            steps = steps,
            calories = calories,
            hrResting = hrResting,
            hrAvg = hrAvg,
            hrMax = hrMax,
            spo2 = spo2,
            stress = stress,
            lastNightSleep = readLastSleep(db, zone),
            dataDay = dataDay,
            updatedAt = System.currentTimeMillis()
        )
    }

    /** 最近一段夜间睡眠：取窗口内时长最长的一段。
     *  不能按 IS_AWAKE 过滤——红米 Watch 6 上夜间主睡眠段重同步后也会带 IS_AWAKE=1
     *  （曾据此误判为小睡导致睡眠数据消失，见排障 4.36）；时长 ≤0 的退化段跳过。 */
    private fun readLastSleep(db: SQLiteDatabase, zone: ZoneId): GbSleepSession? {
        val since = System.currentTimeMillis() - 40 * 60 * 60 * 1000L
        return runCatching {
            db.query(
                "XIAOMI_SLEEP_TIME_SAMPLE",
                arrayOf(
                    "TIMESTAMP", "WAKEUP_TIME", "TOTAL_DURATION", "DEEP_SLEEP_DURATION",
                    "LIGHT_SLEEP_DURATION", "REM_SLEEP_DURATION", "AWAKE_DURATION"
                ),
                "TIMESTAMP >= ?",
                arrayOf(since.toString()),
                null, null, "TIMESTAMP DESC"
            )
        }.getOrNull()?.use { c ->
            var best: GbSleepSession? = null
            while (c.moveToNext()) {
                val totalMin = c.getInt(2)
                if (totalMin <= 0) continue
                val session = GbSleepSession(
                    startTs = normalizeMs(c.getLong(0)),
                    endTs = normalizeMs(c.getLong(1)),
                    totalMin = totalMin,
                    deepMin = c.getInt(3),
                    lightMin = c.getInt(4),
                    remMin = c.getInt(5),
                    awakeMin = c.getInt(6)
                )
                if (best == null || session.totalMin > best.totalMin) best = session
            }
            best
        }
    }

    /** 非小米设备回退：通用 ACTIVITY_SAMPLE 只算今日步数与心率。 */
    private fun parseGeneric(db: SQLiteDatabase): GbHealthSnapshot {
        val zone = ZoneId.systemDefault()
        val todayStartSec = LocalDate.now().atStartOfDay(zone).toInstant().epochSecond
        var steps = 0
        var hrSum = 0L
        var hrCount = 0
        var hrMax = 0
        runCatching {
            db.query(
                "ACTIVITY_SAMPLE",
                arrayOf("TIMESTAMP", "STEP_COUNT", "HEART_RATE"),
                "TIMESTAMP >= ? AND TIMESTAMP < ?",
                arrayOf(todayStartSec.toString(), (todayStartSec + 86400).toString()),
                null, null, null
            )
        }.getOrNull()?.use { c ->
            while (c.moveToNext()) {
                steps = maxOf(steps, c.getInt(1))
                val hr = intOrNull(c, 2)
                if (hr != null && hr > 0) {
                    hrSum += hr
                    hrCount++
                    if (hr > hrMax) hrMax = hr
                }
            }
        }
        return GbHealthSnapshot(
            steps = steps,
            hrAvg = if (hrCount > 0) (hrSum / hrCount).toInt() else null,
            hrMax = hrMax.takeIf { it > 0 },
            dataDay = LocalDate.now().toEpochDay(),
            updatedAt = System.currentTimeMillis()
        )
    }

    companion object {
        private const val DAY_MS = 24 * 60 * 60 * 1000L

        private fun intOrNull(c: android.database.Cursor, idx: Int): Int? =
            if (c.isNull(idx)) null else c.getInt(idx)

        /** GB 不同表的时间戳有秒/毫秒两种，按量级归一成毫秒。 */
        private fun normalizeMs(raw: Long): Long =
            if (raw in 1 until 100_000_000_000L) raw * 1000 else raw
    }
}
