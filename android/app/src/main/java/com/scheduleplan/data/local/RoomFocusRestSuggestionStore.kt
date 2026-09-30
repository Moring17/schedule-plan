package com.scheduleplan.data.local

import com.scheduleplan.data.local.FocusPhysiologyMapper.toSuggestionRecord
import com.scheduleplan.data.local.dao.FocusPhysiologyDao
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionRecord
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionStatus
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomFocusRestSuggestionStore @Inject constructor(
    private val physiology: FocusPhysiologyDao
) : FocusRestSuggestionStore {
    override fun observeHistory(
        sessionId: Long
    ): Flow<List<FocusRestSuggestionRecord>> = physiology.observeSuggestionHistory(sessionId)
        .map { rows -> rows.mapNotNull { it.toSuggestionRecord() } }

    override suspend fun history(
        sessionId: Long
    ): List<FocusRestSuggestionRecord> = physiology.getSuggestionHistory(sessionId)
        .mapNotNull { it.toSuggestionRecord() }

    override suspend fun updatePending(
        sessionId: Long,
        windowEndedAtMillis: Long,
        status: FocusRestSuggestionStatus,
        respondedAtMillis: Long
    ): Boolean = physiology.updatePendingSuggestionStatus(
        sessionId = sessionId,
        windowEndedAt = windowEndedAtMillis,
        status = status.name,
        respondedAt = respondedAtMillis
    ) == 1
}
