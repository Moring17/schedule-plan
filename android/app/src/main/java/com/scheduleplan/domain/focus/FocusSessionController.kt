package com.scheduleplan.domain.focus

import kotlinx.coroutines.flow.Flow

interface FocusSessionController {
    fun observeActiveSession(): Flow<FocusSessionSnapshot?>
    fun observeSession(sessionId: Long): Flow<FocusSessionSnapshot?>

    suspend fun execute(command: FocusCommand): FocusCommandResult
}

fun interface FocusClock {
    fun nowMillis(): Long
}
