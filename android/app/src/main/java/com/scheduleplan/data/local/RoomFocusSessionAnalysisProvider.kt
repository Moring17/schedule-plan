package com.scheduleplan.data.local

import com.scheduleplan.data.local.FocusPhysiologyMapper.toHrvWindowResult
import com.scheduleplan.data.local.FocusPhysiologyMapper.toSuggestionRecord
import com.scheduleplan.data.local.FocusPhysiologyMapper.toTrendEvaluation
import com.scheduleplan.data.local.dao.FocusPhysiologyDao
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.analysis.FocusPhysiologyAnalysisWindow
import com.scheduleplan.domain.focus.analysis.FocusSessionAnalysisAssembler
import com.scheduleplan.domain.focus.analysis.FocusSessionAnalysisInput
import com.scheduleplan.domain.focus.analysis.FocusSessionAnalysisProvider
import com.scheduleplan.domain.focus.analysis.FocusSessionAnalysisResult
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomFocusSessionAnalysisProvider @Inject constructor(
    private val physiology: FocusPhysiologyDao
) : FocusSessionAnalysisProvider {
    override suspend fun analyze(
        snapshot: FocusSessionSnapshot
    ): FocusSessionAnalysisResult {
        val evaluatedAt = snapshot.session.endedAt ?: snapshot.session.updatedAt
        val rows = physiology.getWindows(
            sessionId = snapshot.session.id,
            startExclusive = Long.MIN_VALUE,
            endInclusive = evaluatedAt
        )
        return FocusSessionAnalysisAssembler.assemble(
            FocusSessionAnalysisInput(
                snapshot = snapshot,
                physiologyWindows = rows.map { row ->
                    FocusPhysiologyAnalysisWindow(
                        window = row.toHrvWindowResult(),
                        evaluation = row.toTrendEvaluation()
                    )
                },
                suggestions = rows.mapNotNull { it.toSuggestionRecord() },
                evaluatedAtMillis = evaluatedAt
            )
        )
    }
}
