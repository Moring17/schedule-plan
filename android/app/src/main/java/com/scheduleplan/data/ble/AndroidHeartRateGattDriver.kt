package com.scheduleplan.data.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.UUID

internal object HeartRateUuids {
    val SERVICE: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
    val MEASUREMENT: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

/** Callbacks only copy packets/complete waiters. Parsing and storage run outside Binder threads. */
@SuppressLint("MissingPermission")
internal class AndroidHeartRateGattDriver(private val context: Context) : HeartRateGattDriver {
    private val lock = Any()
    private var gatt: BluetoothGatt? = null
    private var closed = false
    private var subscribed = false
    private var characteristic: BluetoothGattCharacteristic? = null
    private val connected = CompletableDeferred<Unit>()
    private val discovered = CompletableDeferred<Unit>()
    private val enabled = CompletableDeferred<Unit>()
    private val input = Channel<GattMeasurement>(CaptureLimits.QUEUE_SIZE)
    override val measurements = input.receiveAsFlow()

    private fun accepts(source: BluetoothGatt) = !closed && source === gatt

    private fun fail(reason: String) {
        val error = CaptureLinkException(reason)
        connected.completeExceptionally(error)
        discovered.completeExceptionally(error)
        enabled.completeExceptionally(error)
        input.close(error)
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(source: BluetoothGatt, status: Int, newState: Int) {
            synchronized(lock) {
                if (!accepts(source)) return
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    fail("DISCONNECTED")
                } else if (newState == BluetoothProfile.STATE_CONNECTED) connected.complete(Unit)
            }
        }

        override fun onServicesDiscovered(source: BluetoothGatt, status: Int) {
            synchronized(lock) {
                if (!accepts(source)) return
                if (status == BluetoothGatt.GATT_SUCCESS) discovered.complete(Unit)
                else fail("DISCOVERY_FAILED")
            }
        }

        override fun onDescriptorWrite(source: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            synchronized(lock) {
                if (!accepts(source) || descriptor !== characteristic?.getDescriptor(HeartRateUuids.CCCD)) return
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    subscribed = true
                    enabled.complete(Unit)
                } else fail("SUBSCRIBE_FAILED")
            }
        }

        override fun onCharacteristicChanged(
            source: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray
        ) {
            if (Build.VERSION.SDK_INT >= 33) measurement(source, characteristic, value)
        }

        @Deprecated("Legacy callback for API 26–32")
        override fun onCharacteristicChanged(source: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) measurement(source, characteristic, characteristic.value ?: return)
        }
    }

    private fun measurement(source: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        synchronized(lock) {
            if (!accepts(source) || !subscribed || characteristic !== this.characteristic) return
            if (input.trySend(GattMeasurement(value.copyOf(), System.currentTimeMillis())).isFailure) {
                subscribed = false
                fail("BUFFER_OVERFLOW")
            }
        }
    }

    override suspend fun connect(address: String) {
        synchronized(lock) {
            check(!closed && gatt == null)
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                ?: throw CaptureLinkException("BLUETOOTH_UNSUPPORTED")
            gatt = adapter.getRemoteDevice(address).connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                ?: throw CaptureLinkException("CONNECT_REJECTED")
        }
        connected.await()
    }

    override suspend fun discoverHeartRate() {
        synchronized(lock) {
            if (closed || gatt?.discoverServices() != true) throw CaptureLinkException("DISCOVERY_REJECTED")
        }
        discovered.await()
        synchronized(lock) {
            characteristic = gatt?.getService(HeartRateUuids.SERVICE)?.getCharacteristic(HeartRateUuids.MEASUREMENT)
            val measurement = characteristic ?: throw CaptureLinkException("INCOMPATIBLE_DEVICE")
            if (measurement.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0 ||
                measurement.getDescriptor(HeartRateUuids.CCCD) == null
            ) throw CaptureLinkException("INCOMPATIBLE_DEVICE")
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun subscribe() {
        synchronized(lock) {
            val source = gatt ?: throw CaptureLinkException("DISCONNECTED")
            val measurement = characteristic ?: throw CaptureLinkException("INCOMPATIBLE_DEVICE")
            val descriptor = measurement.getDescriptor(HeartRateUuids.CCCD)
                ?: throw CaptureLinkException("INCOMPATIBLE_DEVICE")
            if (closed || !source.setCharacteristicNotification(measurement, true)) {
                throw CaptureLinkException("NOTIFY_REJECTED")
            }
            val accepted = if (Build.VERSION.SDK_INT >= 33) {
                source.writeDescriptor(
                    descriptor,
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                ) == BluetoothStatusCodes.SUCCESS
            } else {
                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                source.writeDescriptor(descriptor)
            }
            if (!accepted) throw CaptureLinkException("SUBSCRIBE_REJECTED")
        }
        enabled.await()
    }

    override fun close() {
        val source = synchronized(lock) {
            if (closed) return
            closed = true
            subscribed = false
            connected.cancel()
            discovered.cancel()
            enabled.cancel()
            input.close()
            gatt.also { gatt = null }
        }
        // Permission can be revoked during cleanup. Never wait for a disconnect callback.
        try { source?.disconnect() } catch (_: SecurityException) { }
        try { source?.close() } catch (_: SecurityException) { }
    }
}
