package com.family.mobilebeacon.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.family.mobilebeacon.data.Settings
import com.family.mobilebeacon.net.BeaconScanner
import com.family.mobilebeacon.net.NetUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Watches this phone's battery while the beacon is on. When it drops to the level chosen in
 * [Settings.batteryAlertLevel] (and isn't charging) it finds the other beacons on the network
 * and tells each of them, once. It re-arms after the phone is plugged in or climbs
 * [REARM_MARGIN] points above that level. Does nothing while the alert is switched off.
 */
class LowBatteryAlerter(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: Settings,
    private val selfId: suspend () -> String,
    private val selfName: suspend () -> String,
) {
    private var sending: Job? = null
    private val mutex = Mutex() // battery updates can arrive back to back

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level < 0 || scale <= 0) return
            val percent = level * 100 / scale
            val charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            scope.launch { onBattery(percent, charging) }
        }
    }

    fun start() {
        // ACTION_BATTERY_CHANGED is sticky: registering also delivers the current level.
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    fun stop() {
        runCatching { context.unregisterReceiver(receiver) }
        sending?.cancel()
    }

    private suspend fun onBattery(percent: Int, charging: Boolean) = mutex.withLock {
        val alerted = settings.lowBatteryAlerted.first()
        val threshold = settings.batteryAlertLevel.first()
        if (charging || percent > threshold + REARM_MARGIN) {
            if (alerted) settings.setLowBatteryAlerted(false)
            return@withLock
        }
        if (!settings.batteryAlertEnabled.first()) return@withLock
        if (percent <= threshold && !alerted && sending?.isActive != true) {
            settings.setLowBatteryAlerted(true)
            sending = scope.launch { alertOthers(percent) }
        }
    }

    private suspend fun alertOthers(percent: Int) {
        val wakeLock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MobileBeacon:battery-alert")
            .apply { acquire(ATTEMPTS * (SEARCH_MS + RETRY_DELAY_MS) + 30_000) }
        try {
            repeat(ATTEMPTS) { attempt ->
                val scanner = BeaconScanner(
                    networks = { NetUtils.localNetworks(context) },
                    selfId = selfId,
                    selfName = selfName,
                    log = { Log.d(TAG, it) },
                )
                scanner.start(scope)
                delay(SEARCH_MS)
                val targets = scanner.beacons.value
                var delivered = 0
                for (target in targets) {
                    if (scanner.sendBatteryLow(target, percent)) delivered++
                }
                scanner.stop()
                Log.i(TAG, "Low battery $percent%: told $delivered of ${targets.size} phones (attempt ${attempt + 1})")
                if (delivered > 0) return
                if (attempt < ATTEMPTS - 1) delay(RETRY_DELAY_MS)
            }
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
        }
    }

    companion object {
        private const val TAG = "LowBatteryAlerter"
        const val REARM_MARGIN = 5
        private const val ATTEMPTS = 3
        private const val SEARCH_MS = 5_000L
        private const val RETRY_DELAY_MS = 60_000L
    }
}
