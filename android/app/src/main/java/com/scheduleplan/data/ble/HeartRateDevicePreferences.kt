package com.scheduleplan.data.ble

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.heartRatePreferences by preferencesDataStore("focus_heart_rate")

@Singleton
class HeartRateDevicePreferences internal constructor(private val store: DataStore<Preferences>) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.heartRatePreferences)
    private val addressKey = stringPreferencesKey("selected_address")
    private val nameKey = stringPreferencesKey("selected_name")
    private val intentKey = longPreferencesKey("capture_session")
    private val generationKey = longPreferencesKey("generation_high_water")
    val selectedName = store.data.map { it[nameKey] }
    val captureSession = store.data.map { it[intentKey] }

    internal suspend fun address(): String? = store.data.first()[addressKey]
    internal suspend fun select(address: String?, name: String? = null) {
        store.edit {
            if (address == null) { it.remove(addressKey); it.remove(nameKey) }
            else { it[addressKey] = address; it[nameKey] = name ?: "心率设备" }
        }
    }

    internal suspend fun setCaptureSession(id: Long) { store.edit { it[intentKey] = id } }
    internal suspend fun clearCaptureSession(id: Long) {
        store.edit { if (it[intentKey] == id) it.remove(intentKey) }
    }

    internal suspend fun nextGeneration(databaseFloor: Long): Long {
        var next = 0L
        store.edit {
            next = Math.addExact(maxOf(it[generationKey] ?: 0, databaseFloor), 1)
            it[generationKey] = next
        }
        return next
    }
}
