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
import com.scheduleplan.data.local.entity.GbHealthDailyEntity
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

/** 当日活动采样点；各指标独立可空，避免一项无效时丢掉同一时刻的其它测量。 */
data class GbActivitySample(
    val timestampMs: Long,
    val heartRate: Int? = null,
    val spo2: Int? = null,
    val stress: Int? = null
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
    private val preferences: GbHealthPreferences,
    private val dailyDao: com.scheduleplan.data.local.dao.GbHealthDailyDao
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

    /** 从 SAF 目录树里找 GB 导出的 SQLite 库并解析、落盘（快照 + 最近 8 天历史聚合）。 */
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
            // 历史聚合与快照共用同一次拷库；聚合失败不影响快照落盘
            val history = runCatching { parseDailyHistory(cacheFile) }.getOrNull().orEmpty()
            preferences.saveSnapshot(snapshot)
            if (history.isNotEmpty()) {
                // 睡眠按醒来日归档；只清理最近窗口，避免同一晚在两天重复。
                dailyDao.clearSleepFieldsFrom(LocalDate.now(ZoneId.systemDefault()).minusDays(HISTORY_DAYS.toLong()).toEpochDay())
                dailyDao.upsertAll(history)
            }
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

    /** 解析最近 N 天的每日健康聚合：汇总表为主、明细表兜底步数/心率；
     *  夜间睡眠按醒来日前一晚归档，与 Home 睡眠卡的日期规则一致。 */
    internal fun parseDailyHistory(
        file: java.io.File,
        days: Int = HISTORY_DAYS
    ): List<GbHealthDailyEntity> {
        val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val windowStartMs = today.atStartOfDay(zone).toInstant().toEpochMilli() - (days - 1) * DAY_MS

            class DayAcc {
                var steps = 0
                var calories: Int? = null
                var hrResting: Int? = null
                var hrAvgSum = 0L
                var hrAvgCount = 0
                var hrMax = 0
                var spo2Sum = 0L
                var spo2Count = 0
                var stressSum = 0L
                var stressCount = 0
            }

            class ActivityAcc {
                var steps = 0
                var hrSum = 0L
                var hrCount = 0
                var hrMax = 0
            }

            val summary = HashMap<Long, DayAcc>()
            val activity = HashMap<Long, ActivityAcc>()
            val sleepByDay = HashMap<Long, GbSleepSession>()

            // 汇总表（毫秒窗口）：一天可能多条，步数/卡路里取最大、均值类累加、静息取最新
            runCatching {
                db.query(
                    "XIAOMI_DAILY_SUMMARY_SAMPLE",
                    arrayOf("TIMESTAMP", "STEPS", "CALORIES", "HR_RESTING", "HR_MAX", "HR_AVG", "SPO2_AVG", "STRESS_AVG"),
                    "TIMESTAMP >= ?",
                    arrayOf(windowStartMs.toString()),
                    null, null, "TIMESTAMP ASC"
                )
            }.getOrNull()?.use { c ->
                while (c.moveToNext()) {
                    val day = Instant.ofEpochMilli(normalizeMs(c.getLong(0))).atZone(zone).toLocalDate()
                    if (day.isAfter(today)) continue
                    val a = summary.getOrPut(day.toEpochDay()) { DayAcc() }
                    c.getInt(1).takeIf { it > 0 }?.let { a.steps = maxOf(a.steps, it) }
                    intOrNull(c, 2)?.let { a.calories = maxOf(a.calories ?: 0, it) }
                    intOrNull(c, 3)?.let { a.hrResting = it }
                    intOrNull(c, 4)?.takeIf { it > a.hrMax }?.let { a.hrMax = it }
                    intOrNull(c, 5)?.let { a.hrAvgSum += it; a.hrAvgCount++ }
                    intOrNull(c, 6)?.takeIf { it in 50..100 }?.let { a.spo2Sum += it; a.spo2Count++ }
                    intOrNull(c, 7)?.takeIf { it in 0..100 }?.let { a.stressSum += it; a.stressCount++ }
                }
            }

            // 明细表（秒窗口，注意查询单位与汇总表不同）：按天兜底步数与心率
            runCatching {
                db.query(
                    "XIAOMI_ACTIVITY_SAMPLE",
                    arrayOf("TIMESTAMP", "HEART_RATE", "STEPS"),
                    "TIMESTAMP >= ?",
                    arrayOf((windowStartMs / 1000).toString()),
                    null, null, "TIMESTAMP ASC"
                )
            }.getOrNull()?.use { c ->
                while (c.moveToNext()) {
                    val day = Instant.ofEpochMilli(normalizeMs(c.getLong(0))).atZone(zone).toLocalDate()
                    if (day.isAfter(today)) continue
                    val a = activity.getOrPut(day.toEpochDay()) { ActivityAcc() }
                    c.getInt(2).takeIf { it > a.steps }?.let { a.steps = it }
                    intOrNull(c, 1)?.takeIf { it > 0 }?.let {
                        a.hrSum += it; a.hrCount++
                        if (it > a.hrMax) a.hrMax = it
                    }
                }
            }

            // 睡眠表：按醒来日前一晚挂靠取最长夜间段（不用 IS_AWAKE 过滤，见排障 4.36）。
            // Watch 6 的 TIMESTAMP 语义在不同导出版本并不稳定，以 WAKEUP_TIME - 1 天归属。
            runCatching {
                db.query(
                    "XIAOMI_SLEEP_TIME_SAMPLE",
                    arrayOf(
                        "TIMESTAMP", "WAKEUP_TIME", "TOTAL_DURATION", "DEEP_SLEEP_DURATION",
                        "LIGHT_SLEEP_DURATION", "REM_SLEEP_DURATION", "AWAKE_DURATION"
                    ),
                    "TIMESTAMP >= ?",
                    arrayOf(windowStartMs.toString()),
                    null, null, "TIMESTAMP ASC"
                )
            }.getOrNull()?.use { c ->
                while (c.moveToNext()) {
                    val totalMin = c.getInt(2)
                    if (totalMin <= 0) continue
                    val day = Instant.ofEpochMilli(normalizeMs(c.getLong(1))).atZone(zone).toLocalDate().minusDays(1)
                    // 趋势的当天保留为空：睡眠只展示截至昨天已经完整结束的一晚。
                    if (!day.isBefore(today)) continue
                    val session = GbSleepSession(
                        startTs = normalizeMs(c.getLong(0)),
                        endTs = normalizeMs(c.getLong(1)),
                        totalMin = totalMin,
                        deepMin = c.getInt(3),
                        lightMin = c.getInt(4),
                        remMin = c.getInt(5),
                        awakeMin = c.getInt(6)
                    )
                    val old = sleepByDay[day.toEpochDay()]
                    if (old == null || session.totalMin > old.totalMin) sleepByDay[day.toEpochDay()] = session
                }
            }

            val dayKeys = (summary.keys + activity.keys + sleepByDay.keys).distinct().sorted()
            return dayKeys.mapNotNull { day ->
                val s = summary[day]
                val act = activity[day]
                val sleep = sleepByDay[day]
                val steps = s?.steps?.takeIf { it > 0 } ?: act?.steps?.takeIf { it > 0 } ?: 0
                val hrAvg = s?.let { if (it.hrAvgCount > 0) (it.hrAvgSum / it.hrAvgCount).toInt() else null }
                    ?: act?.let { if (it.hrCount > 0) (it.hrSum / it.hrCount).toInt() else null }
                val hrMax = s?.hrMax?.takeIf { it > 0 } ?: act?.hrMax?.takeIf { it > 0 }
                val hasData = steps > 0 || sleep != null || hrAvg != null || hrMax != null ||
                    s?.calories != null || s?.hrResting != null ||
                    (s?.spo2Count ?: 0) > 0 || (s?.stressCount ?: 0) > 0
                if (!hasData) return@mapNotNull null
                GbHealthDailyEntity(
                    epochDay = day,
                    steps = steps,
                    calories = s?.calories,
                    hrResting = s?.hrResting,
                    hrAvg = hrAvg,
                    hrMax = hrMax,
                    spo2Avg = s?.let { if (it.spo2Count > 0) (it.spo2Sum / it.spo2Count).toInt() else null },
                    stressAvg = s?.let { if (it.stressCount > 0) (it.stressSum / it.stressCount).toInt() else null },
                    sleepTotalMin = sleep?.totalMin,
                    sleepDeepMin = sleep?.deepMin,
                    sleepLightMin = sleep?.lightMin,
                    sleepRemMin = sleep?.remMin,
                    sleepStartTs = sleep?.startTs,
                    sleepEndTs = sleep?.endTs,
                    updatedAt = System.currentTimeMillis()
                )
            }
        } finally {
            db.close()
        }
    }

    /**
     * 读取今天的活动明细，用于日内曲线。
     *
     * 明细表的 TIMESTAMP 是秒，返回前统一复用 [normalizeMs] 转为毫秒；查询始终基于
     * GB 导出库的缓存副本并以只读方式打开，约 1440 行只在内存中保留，不写入 Room。
     */
    internal fun parseTodayActivitySamples(file: java.io.File): List<GbActivitySample> {
        val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val startMs = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val endMs = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            return runCatching {
                db.query(
                    "XIAOMI_ACTIVITY_SAMPLE",
                    arrayOf("TIMESTAMP", "HEART_RATE", "SPO2", "STRESS"),
                    "TIMESTAMP >= ? AND TIMESTAMP < ?",
                    arrayOf((startMs / 1000).toString(), (endMs / 1000).toString()),
                    null, null, "TIMESTAMP ASC"
                )
            }.getOrNull()?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val ts = normalizeMs(c.getLong(0))
                        val hr = intOrNull(c, 1)?.takeIf { it > 0 }
                        val spo2 = intOrNull(c, 2)?.takeIf { it in 50..100 }
                        val stress = intOrNull(c, 3)?.takeIf { it in 0..100 }
                        if (hr != null || spo2 != null || stress != null) {
                            add(GbActivitySample(ts, hr, spo2, stress))
                        }
                    }
                }
            } ?: emptyList()
        } finally {
            db.close()
        }
    }

    /** 从已配置目录拷库并读取当日明细；不改变快照或历史聚合。 */
    suspend fun loadTodayActivitySamples(): List<GbActivitySample> = withContext(Dispatchers.IO) {
        val uri = preferences.state.first().exportTreeUri
        if (uri.isBlank()) return@withContext emptyList()
        val treeUri = Uri.parse(uri)
        val dbDocId = findDatabaseDocument(treeUri) ?: return@withContext emptyList()
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, dbDocId)
        val cacheFile = java.io.File(context.cacheDir, "gb_activity_read.sqlite")
        try {
            context.contentResolver.openInputStream(docUri)?.use { input ->
                cacheFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext emptyList()
            parseTodayActivitySamples(cacheFile)
        } finally {
            cacheFile.delete()
            java.io.File(cacheFile.path + "-wal").delete()
            java.io.File(cacheFile.path + "-shm").delete()
        }
    }

    /** 小米系：汇总表 + 明细表 + 睡眠表。 */
    private fun parseXiaomi(db: SQLiteDatabase): GbHealthSnapshot {
        val zone = ZoneId.systemDefault()
        val todayStartMs = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()

        // 汇总表今天优先：不能以步数作为整行有效性的唯一条件。Watch 6 当天同步早期
        // 常出现 STEPS=NULL、但 HR_AVG/STRESS_AVG 已有值；若整行跳过会把健康页卡在昨天。
        var steps = 0
        var calories: Int? = null
        var hrResting: Int? = null
        var hrAvg: Int? = null
        var hrMax: Int? = null
        var spo2: Int? = null
        var stress: Int? = null
        var dataDay = LocalDate.now().toEpochDay()
        data class SummaryRow(
            val day: LocalDate,
            val steps: Int?,
            val calories: Int?,
            val hrResting: Int?,
            val hrMax: Int?,
            val hrAvg: Int?,
            val spo2: Int?,
            val stress: Int?
        ) {
            val hasUsableValue: Boolean
                get() = listOfNotNull(steps, calories, hrResting, hrMax, hrAvg, spo2, stress).isNotEmpty()
        }
        var todaySummary: SummaryRow? = null
        var previousSummary: SummaryRow? = null
        runCatching {
            db.query(
                "XIAOMI_DAILY_SUMMARY_SAMPLE",
                arrayOf("TIMESTAMP", "STEPS", "CALORIES", "HR_RESTING", "HR_MAX", "HR_AVG", "SPO2_AVG", "STRESS_AVG"),
                "TIMESTAMP >= ?",
                arrayOf((todayStartMs - 2 * DAY_MS).toString()),
                null, null, "TIMESTAMP DESC"
            )
        }.getOrNull()?.use { c ->
            while (c.moveToNext()) {
                val ts = normalizeMs(c.getLong(0))
                val day = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
                val row = SummaryRow(
                    day = day,
                    steps = intOrNull(c, 1)?.takeIf { it > 0 },
                    calories = intOrNull(c, 2),
                    hrResting = intOrNull(c, 3),
                    hrMax = intOrNull(c, 4)?.takeIf { it > 0 },
                    hrAvg = intOrNull(c, 5)?.takeIf { it > 0 },
                    spo2 = intOrNull(c, 6)?.takeIf { it in 50..100 },
                    stress = intOrNull(c, 7)?.takeIf { it in 0..100 }
                )
                if (day == LocalDate.now() && row.hasUsableValue) {
                    todaySummary = row
                    break
                }
                if (previousSummary == null && row.hasUsableValue) {
                    previousSummary = row
                }
            }
        }
        // 当天行只要任一指标可用就整体优先；没有当天记录才完整回退最近一天。
        val summary = todaySummary ?: previousSummary
        if (summary != null) {
            steps = summary.steps ?: 0
            calories = summary.calories
            hrResting = summary.hrResting
            hrMax = summary.hrMax
            hrAvg = summary.hrAvg
            spo2 = summary.spo2
            stress = summary.stress
            dataDay = summary.day.toEpochDay()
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
            lastNightSleep = readLastSleep(db),
            dataDay = dataDay,
            updatedAt = System.currentTimeMillis()
        )
    }

    /** 最近一段夜间睡眠：仅在最近 24 小时窗口内取时长最长的一段。
     *  不能按 IS_AWAKE 过滤——红米 Watch 6 上夜间主睡眠段重同步后也会带 IS_AWAKE=1
     *  （曾据此误判为小睡导致睡眠数据消失，见排障 4.36）；时长 ≤0 的退化段跳过。 */
    private fun readLastSleep(db: SQLiteDatabase): GbSleepSession? {
        val since = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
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

        /** 历史聚合窗口（天）：趋势页展示 8 天。 */
        const val HISTORY_DAYS = 8

        private fun intOrNull(c: android.database.Cursor, idx: Int): Int? =
            if (c.isNull(idx)) null else c.getInt(idx)

        /** GB 不同表的时间戳有秒/毫秒两种，按量级归一成毫秒。 */
        private fun normalizeMs(raw: Long): Long =
            if (raw in 1 until 100_000_000_000L) raw * 1000 else raw
    }
}
