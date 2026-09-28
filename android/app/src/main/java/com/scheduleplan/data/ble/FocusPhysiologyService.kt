package com.scheduleplan.data.ble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.scheduleplan.MainActivity
import com.scheduleplan.data.notification.NotificationNavigation
import com.scheduleplan.domain.focus.physiology.FocusPhysiologySnapshot
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

@AndroidEntryPoint
class FocusPhysiologyService : Service() {
    @Inject lateinit var controller: AndroidFocusPhysiologyController
    @Inject lateinit var preferences: HeartRateDevicePreferences
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null
    private var latestStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (work?.isActive == true) return START_STICKY
        val requested = intent?.getLongExtra(SESSION_ID, 0) ?: 0L
        try {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "专注心率采集", NotificationManager.IMPORTANCE_LOW))
            val notification = notification(requested, "正在准备心率采集")
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else startForeground(NOTIFICATION_ID, notification)
        } catch (_: RuntimeException) {
            scope.launch { controller.serviceFailed(requested); stopSelfResult(latestStartId) }
            return START_NOT_STICKY
        }
        work = scope.launch {
          try {
            val id = if (requested > 0) requested else preferences.captureSession.first()
            if (id == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelfResult(latestStartId); return@launch }
            val notifications = launch {
                controller.observe(id).collect { state ->
                    try { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID,
                        notification(id, physiologyLabel(state))) }
                    catch (_: SecurityException) { /* Notification denial does not revoke BLE permission. */ }
                }
            }
            try { withContext(Dispatchers.IO) { controller.runSession(id) } }
            finally {
                notifications.cancel()
                withContext(NonCancellable) { controller.serviceFailed(id) }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelfResult(latestStartId)
            }
          } catch (error: CancellationException) { throw error }
          catch (_: Exception) {
              controller.serviceFailed(requested)
              stopForeground(STOP_FOREGROUND_REMOVE)
              stopSelfResult(latestStartId)
          }
        }
        return START_STICKY
    }

    private fun notification(id: Long, text: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
            .setAction("com.scheduleplan.focus.capture.$id")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(NotificationNavigation.EXTRA_ROUTE, "focus_run/$id")
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("专注心率采集")
            .setContentText(text)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, NOTIFICATION_ID, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        internal const val SESSION_ID = "focus_session_id"
        private const val CHANNEL = "focus_heart_rate"
        private const val NOTIFICATION_ID = 83_701
    }
}

fun physiologyLabel(snapshot: FocusPhysiologySnapshot): String = when (snapshot.state) {
    FocusPhysiologyState.NOT_CONFIGURED -> "本次未启用心率采集"
    FocusPhysiologyState.PERMISSION_REQUIRED -> "蓝牙权限不足，行为计时继续"
    FocusPhysiologyState.BLUETOOTH_OFF -> "蓝牙已关闭，行为计时继续"
    FocusPhysiologyState.CONNECTING -> "正在连接心率设备"
    FocusPhysiologyState.RECONNECTING -> "心率连接中断，正在重试"
    FocusPhysiologyState.UNAVAILABLE -> "心率暂不可用，可恢复采集；行为计时继续"
    FocusPhysiologyState.STREAMING_BPM_ONLY -> "心率 ${snapshot.latestHeartRateBpm} BPM · 无原生 RR"
    FocusPhysiologyState.WARMING_UP_RR -> "心率 ${snapshot.latestHeartRateBpm} BPM · 正在记录原生 RR"
    FocusPhysiologyState.STREAMING_RR -> "心率 ${snapshot.latestHeartRateBpm} BPM"
}
