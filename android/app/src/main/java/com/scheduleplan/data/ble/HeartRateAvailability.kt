package com.scheduleplan.data.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

enum class HeartRateAvailabilityState { READY, PERMISSION_REQUIRED, BLUETOOTH_OFF, LOCATION_OFF, UNSUPPORTED }

@Singleton
class HeartRateAvailability @Inject constructor(@ApplicationContext private val context: Context) {
    fun permissions(apiLevel: Int = Build.VERSION.SDK_INT): Array<String> = if (apiLevel >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    @SuppressLint("MissingPermission")
    fun current(scanning: Boolean = false): HeartRateAvailabilityState {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            return HeartRateAvailabilityState.UNSUPPORTED
        }
        val required = if (!scanning && Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else if (!scanning) emptyArray() else permissions()
        if (required.any { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }) {
            return HeartRateAvailabilityState.PERMISSION_REQUIRED
        }
        return try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                ?: return HeartRateAvailabilityState.UNSUPPORTED
            when {
                !adapter.isEnabled -> HeartRateAvailabilityState.BLUETOOTH_OFF
                scanning && Build.VERSION.SDK_INT < 31 && !LocationManagerCompat.isLocationEnabled(
                    context.getSystemService(LocationManager::class.java)
                ) -> HeartRateAvailabilityState.LOCATION_OFF
                else -> HeartRateAvailabilityState.READY
            }
        } catch (_: SecurityException) { HeartRateAvailabilityState.PERMISSION_REQUIRED }
    }
}
