package com.scheduleplan.domain.focus.physiology

import com.scheduleplan.domain.focus.FocusEventType
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import javax.inject.Inject

interface FocusPhysiologyAnalysisStore {
    suspend fun session(sessionId: Long): FocusSessionSnapshot?

    suspend fun samples(
        sessionId: Long,
        range: PhysiologyWindowRange
    ): List<HeartRatePacket>

    suspend fun blocks(
        sessionId: Long,
        range: PhysiologyWindowRange
    ): List<PhysiologyWindowBlock>

    suspend fun windowsThrough(
        sessionId: Long,
        throughMillis: Long
    ): List<HrvWindowResult>

    suspend fun save(
        sessionId: Long,
        window: HrvWindowResult,
        evaluation: PhysiologyTrendEvaluation
    )
}

data class FocusPhysiologyWindowProcessResult(
    val processedWindowCount: Int,
    val latestWindow: HrvWindowResult?,
    val latestTrendEvaluation: PhysiologyTrendEvaluation?
)

class FocusPhysiologyWindowProcessor @Inject constructor(
    private val store: FocusPhysiologyAnalysisStore
) {
    suspend fun processDueWindows(
        sessionId: Long,
        throughMillis: Long
    ): FocusPhysiologyWindowProcessResult {
        val snapshot = store.session(sessionId)
            ?: return FocusPhysiologyWindowProcessResult(0, null, null)
        val windows = store.windowsThrough(sessionId, throughMillis).toMutableList()
        val storedEnds = windows.mapTo(mutableSetOf(), HrvWindowResult::windowEndedAtMillis)
        var processedCount = 0
        var latestEvaluation: PhysiologyTrendEvaluation? = null

        RrTimeline.candidateWindows(snapshot.session.startedAt, throughMillis)
            .filterNot { it.endedAtMillis in storedEnds }
            .forEach { range ->
                val window = HrvWindowCalculator.calculate(
                    range = range,
                    packets = store.samples(sessionId, range),
                    blocks = store.blocks(sessionId, range)
                )
                val evaluation = PhysiologyTrendPolicy.evaluate(
                    windows = windows + window,
                    context = PhysiologyTrendContext(
                        effectiveFocusDurationMillis = snapshot.effectiveFocusDurationMillis(
                            range.endedAtMillis
                        ),
                        focusState = snapshot.session.status,
                        hasOpenExclusion = snapshot.events.any {
                            it.isOpen && it.type.excludesFocusTime
                        },
                        priorSuggestionCount = snapshot.events.count {
                            it.type == FocusEventType.SUGGESTED_BREAK
                        },
                        lastSuggestionAtMillis = snapshot.events
                            .filter { it.type == FocusEventType.SUGGESTED_BREAK }
                            .maxOfOrNull { it.startedAt },
                        evaluatedAtMillis = range.endedAtMillis
                    )
                )
                store.save(sessionId, window, evaluation)
                windows += window
                storedEnds += range.endedAtMillis
                processedCount += 1
                latestEvaluation = evaluation
            }

        return FocusPhysiologyWindowProcessResult(
            processedWindowCount = processedCount,
            latestWindow = windows.maxByOrNull(HrvWindowResult::windowEndedAtMillis),
            latestTrendEvaluation = latestEvaluation
        )
    }
}
