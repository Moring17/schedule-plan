package com.scheduleplan.data.ble

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Android foreground-start boundary, independently replaceable in controller tests. */
interface CaptureServiceLauncher {
    fun start(sessionId: Long)
}

class AndroidCaptureServiceLauncher @Inject constructor(@ApplicationContext private val context: Context) : CaptureServiceLauncher {
    override fun start(sessionId: Long) {
        ContextCompat.startForegroundService(context, Intent(context, FocusPhysiologyService::class.java)
            .putExtra(FocusPhysiologyService.SESSION_ID, sessionId))
    }
}
