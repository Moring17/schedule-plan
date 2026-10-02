package com.scheduleplan.data.ble

import android.content.Context
import android.os.SystemClock
import com.scheduleplan.data.local.dao.FocusPhysiologyDao
import com.scheduleplan.data.local.dao.FocusSessionDao
import com.scheduleplan.data.local.FocusPhysiologyMapper.toHrvWindowResult
import com.scheduleplan.data.local.FocusPhysiologyMapper.toTrendEvaluation
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyController
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyFailure
import com.scheduleplan.domain.focus.physiology.FocusPhysiologySnapshot
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyStartResult
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyState
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyWindowProcessor
import com.scheduleplan.domain.focus.physiology.HrvWindowQuality
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidFocusPhysiologyController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: HeartRateDevicePreferences,
    private val availability: HeartRateAvailability,
    private val sessions: FocusSessionDao,
    private val samples: FocusPhysiologyDao,
    private val windowProcessor: FocusPhysiologyWindowProcessor,
    private val launcher: CaptureServiceLauncher,
    private val syncReadiness: com.scheduleplan.data.sync.focus.FocusCaptureReadiness =
        com.scheduleplan.data.sync.focus.FocusCaptureReadiness(),
    private val focusSyncQueue: com.scheduleplan.data.sync.focus.FocusSessionSyncQueue =
        com.scheduleplan.data.sync.focus.FocusSessionSyncQueue.NONE
) : FocusPhysiologyController {
    private val mutex = Mutex()
    private var owner: Long? = null
    private var capture: HeartRateCapture? = null
    private val snapshot = MutableStateFlow<FocusPhysiologySnapshot?>(null)

    override fun observe(sessionId: Long) = combine(
        snapshot,
        preferences.captureSession,
        samples.observeLatestSample(sessionId),
        samples.observeLatestWindow(sessionId)
    ) { state, intent, latestSample, latestWindow ->
        val current = state?.takeIf { it.sessionId == sessionId }
            ?: FocusPhysiologySnapshot(
                sessionId,
                if (intent == sessionId) {
                    FocusPhysiologyState.UNAVAILABLE
                } else {
                    FocusPhysiologyState.NOT_CONFIGURED
                }
            )
        current.copy(
            state = if (
                current.state == FocusPhysiologyState.WARMING_UP_RR &&
                latestWindow?.quality == HrvWindowQuality.SUFFICIENT.name
            ) {
                FocusPhysiologyState.STREAMING_RR
            } else {
                current.state
            },
            latestHeartRateBpm = current.latestHeartRateBpm ?: latestSample?.heartRateBpm,
            latestWindow = latestWindow?.toHrvWindowResult(),
            latestTrendEvaluation = latestWindow?.toTrendEvaluation()
        )
    }.catch { emit(FocusPhysiologySnapshot(sessionId, FocusPhysiologyState.UNAVAILABLE)) }

    override suspend fun ensureRunning(sessionId: Long): FocusPhysiologyStartResult = mutex.withLock {
        owner?.let {
            return@withLock if (it == sessionId) FocusPhysiologyStartResult.AlreadyRunning
            else FocusPhysiologyStartResult.AnotherSessionRunning(it)
        }
        try {
            if (sessions.getActiveSession()?.session?.id != sessionId || preferences.captureSession.first() != sessionId ||
                preferences.address() == null) return@withLock FocusPhysiologyStartResult.NotConfigured
            when (availability.current()) {
                HeartRateAvailabilityState.PERMISSION_REQUIRED -> {
                    snapshot.value = FocusPhysiologySnapshot(sessionId, FocusPhysiologyState.PERMISSION_REQUIRED)
                    return@withLock FocusPhysiologyStartResult.PermissionRequired
                }
                HeartRateAvailabilityState.BLUETOOTH_OFF -> {
                    snapshot.value = FocusPhysiologySnapshot(sessionId, FocusPhysiologyState.BLUETOOTH_OFF)
                    return@withLock FocusPhysiologyStartResult.BluetoothOff
                }
                HeartRateAvailabilityState.READY -> Unit
                else -> return@withLock FocusPhysiologyStartResult.NotConfigured
            }
            owner = sessionId
            if (!syncReadiness.started(sessionId)) {
                owner = null
                return@withLock FocusPhysiologyStartResult.NotConfigured
            }
            snapshot.value = FocusPhysiologySnapshot(sessionId, FocusPhysiologyState.CONNECTING)
            try {
                launcher.start(sessionId)
                FocusPhysiologyStartResult.Started
            } catch (_: RuntimeException) {
                owner = null
                syncReadiness.finished(sessionId, success = true)
                snapshot.value = FocusPhysiologySnapshot(sessionId, FocusPhysiologyState.UNAVAILABLE)
                FocusPhysiologyStartResult.Failed(FocusPhysiologyFailure.SERVICE_START_REJECTED)
            }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { FocusPhysiologyStartResult.Failed(FocusPhysiologyFailure.STORAGE_UNAVAILABLE) }
    }

    override suspend fun stop(sessionId: Long) = mutex.withLock {
        preferences.clearCaptureSession(sessionId)
        if (owner == sessionId) {
            capture?.requestStop()
            if (capture == null) { owner = null; syncReadiness.finished(sessionId, success = true) }
        }
        if (owner == null && snapshot.value?.sessionId == sessionId) {
            snapshot.value = FocusPhysiologySnapshot(sessionId, FocusPhysiologyState.NOT_CONFIGURED)
        }
    }

    /** Runs only after the service has entered foreground. One service coroutine owns cleanup. */
    internal suspend fun runSession(sessionId: Long) = coroutineScope {
        val address = preferences.address() ?: run {
            mutex.withLock {
                if (owner == sessionId && capture == null) {
                    owner = null
                    syncReadiness.finished(sessionId, success = true)
                }
            }
            return@coroutineScope
        }
        val running = mutex.withLock {
            if (capture != null || (owner != null && owner != sessionId) ||
                preferences.captureSession.first() != sessionId || sessions.getActiveSession()?.session?.id != sessionId) {
                if (owner == sessionId && capture == null) {
                    owner = null; syncReadiness.finished(sessionId, success = true)
                }
                return@withLock null
            }
            // Service recreation must restore both the persisted and in-process preparation guard.
            if (!syncReadiness.started(sessionId)) return@withLock null
            owner = sessionId
            HeartRateCapture(samples, GattHeartRateTransport { AndroidHeartRateGattDriver(context) },
                { sessions.getSession(sessionId) != null },
                { preferences.nextGeneration(samples.maxConnectionGeneration(sessionId)) },
                System::currentTimeMillis, SystemClock::elapsedRealtime, { availability.current() },
                { snapshot.value = it },
                { throughMillis -> windowProcessor.processDueWindows(sessionId, throughMillis) },
                { sessions.getSession(sessionId)?.session?.endedAt }
            ).also { capture = it }
        } ?: return@coroutineScope
        val watcher = launch {
            sessions.observeSession(sessionId).collect {
                if (it?.session?.activeSlot != 1) {
                    preferences.clearCaptureSession(sessionId)
                    running.requestStop()
                }
            }
        }
        var failed = false
        try {
            running.run(sessionId, address, recovery = samples.observeLatestSample(sessionId).first() != null)
        } catch (error: CancellationException) {
            snapshot.value = FocusPhysiologySnapshot(sessionId, FocusPhysiologyState.UNAVAILABLE)
            throw error
        }
        catch (_: Exception) {
            failed = true
            snapshot.value = FocusPhysiologySnapshot(sessionId, FocusPhysiologyState.UNAVAILABLE)
        }
        finally {
            watcher.cancel()
            running.requestStop()
            withContext(NonCancellable) {
                mutex.withLock {
                    if (capture === running) {
                        capture = null; owner = null
                        syncReadiness.finished(sessionId, success = !failed)
                        if (!failed && preferences.captureSession.first() != sessionId) {
                            snapshot.value = FocusPhysiologySnapshot(sessionId, FocusPhysiologyState.NOT_CONFIGURED)
                        }
                    }
                }
                runCatching { focusSyncQueue.enqueueTerminalSession(sessionId) }
            }
        }
    }

    internal suspend fun serviceFailed(sessionId: Long) = mutex.withLock {
        if (owner == sessionId && capture == null) {
            owner = null
            syncReadiness.finished(sessionId, success = false)
            snapshot.value = FocusPhysiologySnapshot(sessionId, FocusPhysiologyState.UNAVAILABLE)
        }
    }
}
