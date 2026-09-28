package com.scheduleplan.data.ble

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock

class HeartRateAvailabilityTest {
    @Test fun oldAndroidRequestsLocationButModernAndroidRequestsNearbyDevices() {
        val availability = HeartRateAvailability(mock(Context::class.java))
        assertEquals(setOf("android.permission.ACCESS_FINE_LOCATION"), availability.permissions(30).toSet())
        val nearby = setOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT")
        assertEquals(nearby, availability.permissions(31).toSet())
        assertEquals(nearby, availability.permissions(35).toSet())
    }
}
