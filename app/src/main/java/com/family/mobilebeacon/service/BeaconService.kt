package com.family.mobilebeacon.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.family.mobilebeacon.MainActivity
import com.family.mobilebeacon.R
import com.family.mobilebeacon.data.Settings
import com.family.mobilebeacon.net.BeaconInfo
import com.family.mobilebeacon.net.BeaconResponder
import com.family.mobilebeacon.net.LocalNet
import com.family.mobilebeacon.net.NetUtils
import com.family.mobilebeacon.ui.BatteryAlertActivity
import com.family.mobilebeacon.ui.RingingActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Keeps the beacon alive in the background: holds Wi-Fi locks so broadcast packets keep
 * arriving with the screen off, runs the [BeaconResponder] and rings via [Ringer].
 */
class BeaconService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var settings: Settings
    private lateinit var ringer: Ringer
    private lateinit var responder: BeaconResponder
    private lateinit var batteryAlerter: LowBatteryAlerter

    private var multicastLock: WifiManager.MulticastLock? = null
    private var offNetworkWarning: Job? = null
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { scope.launch { checkNetwork() } }
        override fun onLost(network: Network) {
            scope.launch {
                checkNetwork()
                // The Wi-Fi interface can still look "up" for a moment when this fires: look again.
                delay(5_000)
                checkNetwork()
            }
        }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { scope.launch { checkNetwork() } }
    }
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile private var deviceId = ""
    @Volatile private var deviceName = Build.MODEL ?: "Android phone"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        createChannels()
        startInForeground()
        acquireWifiLocks()

        ringer = Ringer(this) { cancelRingingNotification() }
        responder = BeaconResponder(
            info = {
                BeaconInfo(
                    id = deviceId,
                    name = deviceName,
                    model = Build.MODEL ?: "",
                    battery = batteryPercent(),
                    charging = isPluggedIn(),
                    ringing = RingState.ringingFrom.value != null,
                )
            },
            onRing = { from -> scope.launch { startRinging(from) } },
            onStop = { scope.launch { ringer.stop() } },
            onBatteryLow = { fromId, fromName, level -> scope.launch { showBatteryAlert(fromId, fromName, level) } },
            log = { Log.i("BeaconResponder", it) },
        )
        batteryAlerter = LowBatteryAlerter(
            context = this,
            scope = scope,
            settings = settings,
            selfId = { settings.deviceId() },
            selfName = { deviceName },
        )

        scope.launch {
            deviceId = settings.deviceId()
            launch { settings.name.collect { deviceName = it } }
            responder.start(this)
            batteryAlerter.start()
            watchNetwork()
            _running.value = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_RING -> ringer.stop()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        _running.value = false
        responder.stop()
        batteryAlerter.stop()
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback) }
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_NETWORK)
        ringer.stop()
        releaseWifiLocks()
        scope.cancel()
        super.onDestroy()
    }

    private fun startRinging(from: String) {
        ringer.start(from)
        showRingingNotification(from)
    }

    // ---- Notifications -------------------------------------------------------------

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, "Beacon status", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while this phone can be found"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RING, "Ringing", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Shown when another phone rings this one"
                setSound(null, null) // the Ringer plays the sound itself
                enableVibration(false)
                setBypassDnd(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_NETWORK, "Not on Wi-Fi", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Shown quietly while this phone is off the network and can't be found"
                setSound(null, null)
                enableVibration(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_BATTERY, "Low battery alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Another phone in the family is running out of battery"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }

    private fun startInForeground() {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_beacon)
            .setContentTitle("Beacon is on")
            .setContentText("Other phones on this Wi-Fi or hotspot can find and ring this phone")
            .setContentIntent(open)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else 0
        ServiceCompat.startForeground(this, NOTIFICATION_STATUS, notification, type)
    }

    private fun showRingingNotification(from: String) {
        val fullScreen = PendingIntent.getActivity(
            this, 1,
            Intent(this, RingingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 2, stopRingIntent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_RING)
            .setSmallIcon(R.drawable.ic_beacon)
            .setContentTitle("Here I am!")
            .setContentText("$from is looking for this phone")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(fullScreen, true)
            .setContentIntent(fullScreen)
            .setOngoing(true)
            .addAction(0, "Found it!", stop)
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_RING, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notifications not allowed: ${e.message}")
        }
    }

    // ---- "Not on Wi-Fi" warning ---------------------------------------------------------------

    private fun watchNetwork() {
        val request = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) // home Wi-Fi without internet counts too
            .build()
        runCatching { getSystemService(ConnectivityManager::class.java).registerNetworkCallback(request, networkCallback) }
        // Hosting a hotspot doesn't fire network callbacks, so also re-check now and then.
        scope.launch {
            while (true) {
                checkNetwork()
                delay(30_000)
            }
        }
    }

    /**
     * Off Wi-Fi and hotspot for 20 s (longer than a mesh hand-over blip): show a silent
     * notification that this phone can't be found. Removed as soon as it's back.
     */
    private fun checkNetwork() {
        val onLocalNetwork = NetUtils.localNetworks(this).any {
            it.kind == LocalNet.Kind.WIFI || it.kind == LocalNet.Kind.HOTSPOT
        }
        if (onLocalNetwork) {
            offNetworkWarning?.cancel()
            offNetworkWarning = null
            getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_NETWORK)
        } else if (offNetworkWarning == null) {
            offNetworkWarning = scope.launch {
                delay(20_000)
                val stillOff = NetUtils.localNetworks(this@BeaconService).none {
                    it.kind == LocalNet.Kind.WIFI || it.kind == LocalNet.Kind.HOTSPOT
                }
                if (stillOff) showOffNetworkNotification()
            }
        }
    }

    private fun showOffNetworkNotification() {
        val open = PendingIntent.getActivity(
            this, 3, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_NETWORK)
            .setSmallIcon(R.drawable.ic_beacon)
            .setContentTitle("Not on Wi-Fi")
            .setContentText("This phone can't be found or rung until it reconnects to Wi-Fi or a hotspot.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "This phone can't be found or rung until it reconnects to Wi-Fi or a hotspot."
            ))
            .setSilent(true)
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_NETWORK, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notifications not allowed: ${e.message}")
        }
    }

    /** Another phone says its battery is low: pop a full-screen "please charge" message. */
    private fun showBatteryAlert(fromId: String, fromName: String, level: Int) {
        val name = fromName.ifBlank { "A phone" }
        // One notification per sending phone, so alerts from two phones don't replace each other.
        val notificationId = NOTIFICATION_BATTERY_BASE + (fromId.hashCode() and 0xFFFF)
        val open = PendingIntent.getActivity(
            this, notificationId,
            BatteryAlertActivity.intent(this, name, level, notificationId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_BATTERY)
            .setSmallIcon(R.drawable.ic_beacon)
            .setContentTitle("$name is at $level%")
            .setContentText("Please charge $name.")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(open, true)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(notificationId, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notifications not allowed: ${e.message}")
        }
    }

    private fun cancelRingingNotification() {
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_RING)
    }

    // ---- Wi-Fi / battery ------------------------------------------------------------

    private fun acquireWifiLocks() {
        val wifi = applicationContext.getSystemService(WifiManager::class.java) ?: return
        multicastLock = wifi.createMulticastLock("MobileBeacon:discover").apply {
            setReferenceCounted(false)
            acquire()
        }
        @Suppress("DEPRECATION")
        wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL, "MobileBeacon:wifi").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWifiLocks() {
        multicastLock?.runCatching { if (isHeld) release() }
        wifiLock?.runCatching { if (isHeld) release() }
        multicastLock = null
        wifiLock = null
    }

    /** Plugged into a charger (AC, USB or wireless), even if already full. */
    private fun isPluggedIn(): Boolean? =
        ContextCompat.registerReceiver(
            this, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )?.let { it.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 }

    private fun batteryPercent(): Int =
        getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 } ?: -1

    companion object {
        private const val TAG = "BeaconService"
        private const val CHANNEL_STATUS = "beacon_status"
        private const val CHANNEL_RING = "beacon_ring"
        private const val CHANNEL_BATTERY = "battery_alerts"
        private const val CHANNEL_NETWORK = "off_network"
        private const val NOTIFICATION_NETWORK = 3
        private const val NOTIFICATION_BATTERY_BASE = 1_000
        private const val NOTIFICATION_STATUS = 1
        private const val NOTIFICATION_RING = 2
        private const val ACTION_STOP_RING = "com.family.mobilebeacon.STOP_RING"

        private val _running = MutableStateFlow(false)
        /** True while the service is up and listening. */
        val running: StateFlow<Boolean> = _running.asStateFlow()

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, BeaconService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BeaconService::class.java))
        }

        fun stopRingIntent(context: Context): Intent =
            Intent(context, BeaconService::class.java).setAction(ACTION_STOP_RING)
    }
}
