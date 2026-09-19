package com.scheduleplan.ui.focus

import com.scheduleplan.domain.focus.FocusProtectionState
import kotlinx.coroutines.flow.StateFlow

interface FocusProtectionController {
    val state: StateFlow<FocusProtectionState>

    fun requestEnter()
    fun release()
    fun refresh()
    fun onHostResumed()
    fun setImmersive(enabled: Boolean)
}
