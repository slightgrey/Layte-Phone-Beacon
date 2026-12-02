package com.family.mobilebeacon.data

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.dataStore by preferencesDataStore(name = "beacon_settings")

/** Persistent per-phone settings: stable id, display name, and whether the beacon is on. */
class Settings(context: Context) {
    private val store = context.applicationContext.dataStore

    val defaultName: String = Build.MODEL ?: "Android phone"

    val name: Flow<String> = store.data.map { it[KEY_NAME]?.takeIf(String::isNotBlank) ?: defaultName }
    val beaconEnabled: Flow<Boolean> = store.data.map { it[KEY_ENABLED] ?: false }
    val setupDismissed: Flow<Boolean> = store.data.map { it[KEY_SETUP_DISMISSED] ?: false }
    /** True once a low-battery alert went out; cleared when the phone is charged again. */
    val lowBatteryAlerted: Flow<Boolean> = store.data.map { it[KEY_LOW_BATTERY_ALERTED] ?: false }

    /** Random id generated on first use; identifies this phone in the beacon list. */
    suspend fun deviceId(): String {
        store.data.first()[KEY_ID]?.let { return it }
        var id = ""
        store.edit { prefs ->
            id = prefs[KEY_ID] ?: UUID.randomUUID().toString().also { prefs[KEY_ID] = it }
        }
        return id
    }

    suspend fun setName(value: String) = set(KEY_NAME, value.trim().take(40))
    suspend fun setBeaconEnabled(value: Boolean) = set(KEY_ENABLED, value)
    suspend fun setSetupDismissed(value: Boolean) = set(KEY_SETUP_DISMISSED, value)
    suspend fun setLowBatteryAlerted(value: Boolean) = set(KEY_LOW_BATTERY_ALERTED, value)

    private suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        store.edit { it[key] = value }
    }

    private companion object {
        val KEY_ID = stringPreferencesKey("device_id")
        val KEY_NAME = stringPreferencesKey("device_name")
        val KEY_ENABLED = booleanPreferencesKey("beacon_enabled")
        val KEY_SETUP_DISMISSED = booleanPreferencesKey("setup_dismissed")
        val KEY_LOW_BATTERY_ALERTED = booleanPreferencesKey("low_battery_alerted")
    }
}
