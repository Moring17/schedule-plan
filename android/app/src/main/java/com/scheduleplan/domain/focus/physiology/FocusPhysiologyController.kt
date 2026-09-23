package com.scheduleplan.domain.focus.physiology

import kotlinx.coroutines.flow.Flow

interface FocusPhysiologyController {
    fun observe(sessionId: Long): Flow<FocusPhysiologySnapshot>

    suspend fun ensureRunning(sessionId: Long): FocusPhysiologyStartResult

    suspend fun stop(sessionId: Long)
}
