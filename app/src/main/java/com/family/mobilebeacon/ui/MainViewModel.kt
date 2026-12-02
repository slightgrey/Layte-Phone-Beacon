package com.family.mobilebeacon.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.family.mobilebeacon.data.Settings
import com.family.mobilebeacon.net.BeaconScanner
import com.family.mobilebeacon.net.FoundBeacon
import com.family.mobilebeacon.net.LocalNet
import com.family.mobilebeacon.net.NetUtils
import com.family.mobilebeacon.service.BeaconService
import com.family.mobilebeacon.service.Ringer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Per-beacon state of the Ring button on the searching phone. */
enum class RingStatus { Idle, Sending, Ringing, Failed }

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)

    val name: StateFlow<String> = settings.name.stateIn(viewModelScope, SharingStarted.Eagerly, settings.defaultName)
    val beaconEnabled: StateFlow<Boolean> = settings.beaconEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val batteryAlertEnabled: StateFlow<Boolean> =
        settings.batteryAlertEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val batteryAlertLevel: StateFlow<Int> =
        settings.batteryAlertLevel.stateIn(viewModelScope, SharingStarted.Eagerly, Settings.DEFAULT_BATTERY_ALERT_LEVEL)
    val autoUpdateCheck: StateFlow<Boolean> =
        settings.autoUpdateCheck.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val setupDismissed: StateFlow<Boolean> = settings.setupDismissed.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val serviceRunning: StateFlow<Boolean> = BeaconService.running

    private val scanner = BeaconScanner(
        networks = { NetUtils.localNetworks(app) },
        selfId = { settings.deviceId() },
        selfName = { settings.name.first() },
        log = { Log.d("BeaconScanner", it) },
    )
    val beacons: StateFlow<List<FoundBeacon>> = scanner.beacons

    private val _ringStatus = MutableStateFlow<Map<String, RingStatus>>(emptyMap())
    val ringStatus: StateFlow<Map<String, RingStatus>> = _ringStatus.asStateFlow()
    private val resetJobs = mutableMapOf<String, Job>()
    /** When each beacon acknowledged our RING, to notice when it stops ringing elsewhere. */
    private val rangAt = mutableMapOf<String, Long>()

    init {
        // A phone stopped by "Found it!", its timeout or another device reports ringing=false:
        // flip our Stop button back to Ring instead of waiting out the full minute.
        viewModelScope.launch {
            scanner.beacons.collect { list ->
                for (beacon in list) {
                    val since = rangAt[beacon.id] ?: continue
                    if (_ringStatus.value[beacon.id] == RingStatus.Ringing && beacon.stoppedRingingSince(since)) {
                        rangAt.remove(beacon.id)
                        resetJobs.remove(beacon.id)?.cancel()
                        setStatus(beacon.id, RingStatus.Idle)
                    }
                }
            }
        }
    }

    /** e.g. "Wi-Fi 192.168.1.4 · Hotspot 10.42.0.1", or null when on no local network. */
    fun networkSummary(): String? =
        NetUtils.localNetworks(getApplication())
            .filter { it.kind == LocalNet.Kind.WIFI || it.kind == LocalNet.Kind.HOTSPOT }
            .joinToString(" · ") {
                val label = if (it.kind == LocalNet.Kind.WIFI) "Wi-Fi" else "Hotspot"
                "$label ${it.address.hostAddress}"
            }
            .ifEmpty { null }

    fun setBeaconEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settings.setBeaconEnabled(enabled)
            if (enabled) BeaconService.start(getApplication()) else BeaconService.stop(getApplication())
        }
    }

    /** Makes sure the service matches the saved switch (e.g. after the app was force-stopped). */
    fun syncService() {
        viewModelScope.launch {
            if (settings.beaconEnabled.first() && !BeaconService.running.value) {
                runCatching { BeaconService.start(getApplication()) }
            }
        }
    }

    fun setName(value: String) {
        viewModelScope.launch { settings.setName(value) }
    }

    fun setAutoUpdateCheck(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoUpdateCheck(enabled) }
    }

    fun setBatteryAlertEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setBatteryAlertEnabled(enabled) }
    }

    fun setBatteryAlertLevel(level: Int) {
        viewModelScope.launch { settings.setBatteryAlertLevel(level) }
    }

    fun dismissSetup() {
        viewModelScope.launch { settings.setSetupDismissed(true) }
    }

    fun startScanning() = scanner.start(viewModelScope)
    fun stopScanning() = scanner.stop()
    fun refresh() = scanner.refresh(viewModelScope)

    fun ring(beacon: FoundBeacon) = command(beacon, ring = true)
    fun stopRing(beacon: FoundBeacon) = command(beacon, ring = false)

    private fun command(beacon: FoundBeacon, ring: Boolean) {
        resetJobs.remove(beacon.id)?.cancel()
        setStatus(beacon.id, RingStatus.Sending)
        viewModelScope.launch {
            val acked = scanner.sendCommand(beacon, ring)
            when {
                !acked -> {
                    setStatus(beacon.id, RingStatus.Failed)
                    resetLater(beacon.id, 3_000)
                }
                ring -> {
                    rangAt[beacon.id] = System.currentTimeMillis()
                    setStatus(beacon.id, RingStatus.Ringing)
                    resetLater(beacon.id, Ringer.MAX_RING_MS) // the beacon auto-stops after this
                }
                else -> {
                    rangAt.remove(beacon.id)
                    setStatus(beacon.id, RingStatus.Idle)
                }
            }
        }
    }

    private fun resetLater(id: String, afterMs: Long) {
        resetJobs[id] = viewModelScope.launch {
            delay(afterMs)
            setStatus(id, RingStatus.Idle)
        }
    }

    private fun setStatus(id: String, status: RingStatus) {
        _ringStatus.update { it + (id to status) }
    }

    override fun onCleared() {
        scanner.stop()
    }
}
