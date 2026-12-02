package com.family.mobilebeacon.data

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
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
    /** Whether this phone tells the others when its battery runs low. */
    val batteryAlertEnabled: Flow<Boolean> = store.data.map { it[KEY_BATTERY_ALERT_ENABLED] ?: true }
    /** Battery % at or below which the alert goes out. One of [BATTERY_ALERT_LEVELS]. */
    val batteryAlertLevel: Flow<Int> = store.data.map {
        it[KEY_BATTERY_ALERT_LEVEL]?.takeIf { level -> level in BATTERY_ALERT_LEVELS } ?: DEFAULT_BATTERY_ALERT_LEVEL
    }
    /** Check GitHub for a newer version when the app opens (needs internet; nothing else does). */
    val autoUpdateCheck: Flow<Boolean> = store.data.map { it[KEY_AUTO_UPDATE] ?: true }
    val lastUpdateCheck: Flow<Long> = store.data.map { it[KEY_LAST_UPDATE_CHECK] ?: 0L }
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
    suspend fun setAutoUpdateCheck(value: Boolean) = set(KEY_AUTO_UPDATE, value)
    suspend fun setLastUpdateCheck(value: Long) = set(KEY_LAST_UPDATE_CHECK, value)
    suspend fun setBatteryAlertEnabled(value: Boolean) = set(KEY_BATTERY_ALERT_ENABLED, value)
    suspend fun setBatteryAlertLevel(value: Int) {
        require(value in BATTERY_ALERT_LEVELS) { "Unsupported level $value" }
        store.edit {
            it[KEY_BATTERY_ALERT_LEVEL] = value
            it[KEY_LOW_BATTERY_ALERTED] = false // re-arm for the new level
        }
    }

    private suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        store.edit { it[key] = value }
    }

    companion object {
        val BATTERY_ALERT_LEVELS = listOf(5, 10, 15, 20, 25)
        const val DEFAULT_BATTERY_ALERT_LEVEL = 10

        private val KEY_ID = stringPreferencesKey("device_id")
        private val KEY_NAME = stringPreferencesKey("device_name")
        private val KEY_ENABLED = booleanPreferencesKey("beacon_enabled")
        private val KEY_SETUP_DISMISSED = booleanPreferencesKey("setup_dismissed")
        private val KEY_LOW_BATTERY_ALERTED = booleanPreferencesKey("low_battery_alerted")
        private val KEY_BATTERY_ALERT_ENABLED = booleanPreferencesKey("battery_alert_enabled")
        private val KEY_BATTERY_ALERT_LEVEL = intPreferencesKey("battery_alert_level")
        private val KEY_AUTO_UPDATE = booleanPreferencesKey("auto_update_check")
        private val KEY_LAST_UPDATE_CHECK = longPreferencesKey("last_update_check")
    }
}
