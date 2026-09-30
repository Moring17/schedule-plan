package com.scheduleplan.domain.focus.analysis

import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.physiology.HrvWindowQuality
import com.scheduleplan.domain.focus.physiology.HrvWindowQualityReason
import com.scheduleplan.domain.focus.physiology.HrvWindowResult
import com.scheduleplan.domain.focus.physiology.PhysiologicalLoadTrend
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendEvaluation

enum class FocusRestSuggestionStatus {
    PENDING,
    ACCEPTED,
    IGNORED
}

data class FocusRestSuggestionRecord(
    val windowEndedAtMillis: Long,
    val durationMinutes: Int,
    val generatedAtMillis: Long,
    val status: FocusRestSuggestionStatus,
    val respondedAtMillis: Long?
)

data class FocusPhysiologyAnalysisWindow(
    val window: HrvWindowResult,
    val evaluation: PhysiologyTrendEvaluation
)

data class FocusSessionAnalysisInput(
    val snapshot: FocusSessionSnapshot,
    val physiologyWindows: List<FocusPhysiologyAnalysisWindow>,
    val suggestions: List<FocusRestSuggestionRecord>,
    val evaluatedAtMillis: Long
)

data class FocusSessionAnalysisFacts(
    val scheduledStartAtMillis: Long?,
    val actualStartAtMillis: Long,
    val endedAtMillis: Long?,
    val targetDurationMillis: Long,
    val targetAchieved: Boolean,
    val startDeviationMillis: Long?
)

data class FocusPhysiologyAnalysisSummary(
    val latestQuality: HrvWindowQuality?,
    val latestQualityReasons: Set<HrvWindowQualityReason>,
    val latestMeanHeartRateBpm: Double?,
    val latestRmssdMillis: Double?,
    val latestLoadScore: Double?,
    val latestTrend: PhysiologicalLoadTrend?,
    val baselineAvailable: Boolean
)

data class FocusSessionAnalysisResult(
    val session: FocusSessionAnalysisFacts,
    val behaviorScore: FocusBehaviorScoreResult,
    val physiology: FocusPhysiologyAnalysisSummary,
    val suggestions: List<FocusRestSuggestionRecord>
)

/** 从持久化事实装配会话结束页与 M8-E 共用结果，不向 UI 暴露 DAO。 */
interface FocusSessionAnalysisProvider {
    suspend fun analyze(snapshot: FocusSessionSnapshot): FocusSessionAnalysisResult
}

/** 会话结束页与 M8-E 共用的确定性分析入口。 */
object FocusSessionAnalysisAssembler {
    fun assemble(input: FocusSessionAnalysisInput): FocusSessionAnalysisResult {
        val behavior = FocusBehaviorScore.calculate(
            snapshot = input.snapshot,
            atMillis = input.evaluatedAtMillis
        )
        val session = input.snapshot.session
        val latestPhysiology = input.physiologyWindows
            .maxByOrNull { it.window.windowEndedAtMillis }
        return FocusSessionAnalysisResult(
            session = FocusSessionAnalysisFacts(
                scheduledStartAtMillis = session.plannedStartAt,
                actualStartAtMillis = session.startedAt,
                endedAtMillis = session.endedAt,
                targetDurationMillis = session.targetDurationSec.coerceAtLeast(0L) * 1_000L,
                targetAchieved = (behavior.targetAchievementRate ?: 0.0) >= 1.0,
                startDeviationMillis = behavior.startDeviationMillis
            ),
            behaviorScore = behavior,
            physiology = FocusPhysiologyAnalysisSummary(
                latestQuality = latestPhysiology?.window?.quality,
                latestQualityReasons = latestPhysiology?.window?.qualityReasons.orEmpty(),
                latestMeanHeartRateBpm = latestPhysiology?.window?.meanHeartRateBpm,
                latestRmssdMillis = latestPhysiology?.window?.rmssdMillis,
                latestLoadScore = latestPhysiology?.evaluation?.currentLoadScore,
                latestTrend = latestPhysiology?.evaluation?.trend,
                baselineAvailable = latestPhysiology?.evaluation?.let {
                    it.baselineMeanHeartRateBpm != null && it.baselineLnRmssd != null
                } == true
            ),
            suggestions = input.suggestions.sortedBy(FocusRestSuggestionRecord::generatedAtMillis)
        )
    }
}
