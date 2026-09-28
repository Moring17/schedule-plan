package com.scheduleplan.data.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class HeartRateCandidate(val token: String, val name: String)
data class HeartRateScanState(
    val scanning: Boolean = false,
    val candidates: List<HeartRateCandidate> = emptyList(),
    val message: String? = null
)

/** UI sees per-scan tokens, never persistent Bluetooth identities. */
@SuppressLint("MissingPermission")
class HeartRateDeviceScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val availability: HeartRateAvailability
) {
    private val lock = Any()
    private val _state = MutableStateFlow(HeartRateScanState())
    val state = _state.asStateFlow()
    private val candidates = linkedMapOf<String, Pair<String, String>>()
    private var scanner: BluetoothLeScanner? = null
    private var callback: ScanCallback? = null
    private var timeout: Job? = null

    fun start(scope: CoroutineScope) = synchronized(lock) {
        stop()
        candidates.clear()
        val ready = availability.current(scanning = true)
        if (ready != HeartRateAvailabilityState.READY) {
            _state.value = HeartRateScanState(message = availabilityMessage(ready))
            return@synchronized
        }
        _state.value = HeartRateScanState(scanning = true)
        val listener = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = synchronized(lock) callbackLock@{
                if (callback !== this) return@callbackLock
                try {
                    val address = result.device.address
                    if (candidates.values.none { it.first == address }) {
                        val token = UUID.randomUUID().toString()
                        candidates[token] = address to (result.scanRecord?.deviceName?.take(64) ?: "心率设备")
                        _state.value = _state.value.copy(candidates = candidates.map { (key, value) ->
                            HeartRateCandidate(key, value.second)
                        })
                    }
                } catch (_: SecurityException) {
                    stop()
                    _state.value = _state.value.copy(message = "蓝牙权限已撤销")
                }
            }
            override fun onScanFailed(errorCode: Int) = synchronized(lock) callbackLock@{
                if (callback !== this) return@callbackLock
                stop()
                _state.value = _state.value.copy(message = "扫描失败，请稍后重试（$errorCode）")
            }
        }
        try {
            scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
            if (scanner == null) {
                _state.value = HeartRateScanState(message = "蓝牙扫描不可用")
                return@synchronized
            }
            callback = listener
            scanner?.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(HeartRateUuids.SERVICE)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), listener)
            timeout = scope.launch { delay(CaptureLimits.SCAN_MS); stop() }
        } catch (_: SecurityException) {
            stop(); _state.value = _state.value.copy(message = "缺少蓝牙权限")
        } catch (_: IllegalStateException) {
            stop(); _state.value = _state.value.copy(message = "蓝牙扫描不可用")
        }
    }

    internal fun resolve(token: String): Pair<String, String>? = synchronized(lock) { candidates[token] }

    fun stop() = synchronized(lock) {
        val listener = callback
        callback = null
        timeout?.cancel()
        timeout = null
        try { if (listener != null) scanner?.stopScan(listener) }
        catch (_: SecurityException) { }
        catch (_: IllegalStateException) { }
        scanner = null
        _state.value = _state.value.copy(scanning = false)
    }

    fun leave() = synchronized(lock) {
        stop(); candidates.clear(); _state.value = HeartRateScanState()
    }
}

fun availabilityMessage(state: HeartRateAvailabilityState): String = when (state) {
    HeartRateAvailabilityState.READY -> "可以扫描"
    HeartRateAvailabilityState.PERMISSION_REQUIRED -> "需要蓝牙权限；也可以跳过心率采集"
    HeartRateAvailabilityState.BLUETOOTH_OFF -> "请先开启蓝牙，或跳过心率采集"
    HeartRateAvailabilityState.LOCATION_OFF -> "当前系统扫描需要开启定位，或跳过心率采集"
    HeartRateAvailabilityState.UNSUPPORTED -> "本设备不支持低功耗蓝牙，可继续行为专注"
}
