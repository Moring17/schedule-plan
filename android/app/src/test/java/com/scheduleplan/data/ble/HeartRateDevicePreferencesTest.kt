package com.scheduleplan.data.ble

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class HeartRateDevicePreferencesTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun generationHonorsDatabaseRestoreFloorAndSavedHighWater() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            directory.root.resolve("capture.preferences_pb")
        }
        val preferences = HeartRateDevicePreferences(store)
        assertEquals(1L, preferences.nextGeneration(0))
        assertEquals(21L, preferences.nextGeneration(20))
        assertEquals(22L, preferences.nextGeneration(1))
    }

    @Test fun deviceSelectionIsNotSessionOptInAndOldStopPreservesNewIntent() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            directory.root.resolve("capture.preferences_pb")
        }
        val preferences = HeartRateDevicePreferences(store)
        preferences.select("local-device", "Heart rate")
        assertNull(preferences.captureSession.first())
        preferences.setCaptureSession(7)
        preferences.clearCaptureSession(6)
        assertEquals(7L, preferences.captureSession.first())
        preferences.clearCaptureSession(7)
        assertNull(preferences.captureSession.first())
        assertEquals("Heart rate", preferences.selectedName.first())
    }
}
