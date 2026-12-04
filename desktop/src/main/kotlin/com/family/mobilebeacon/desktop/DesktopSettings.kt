package com.family.mobilebeacon.desktop

import com.family.mobilebeacon.net.Protocol
import java.util.UUID
import java.util.prefs.Preferences

/** Per-user settings, stored by Java in the Windows registry under HKCU\Software\JavaSoft\Prefs. */
class DesktopSettings {
    private val prefs = Preferences.userRoot().node("com/family/mobilebeacon/desktop")

    /** Stable id of this PC in the beacon network. */
    val deviceId: String = prefs.get(KEY_ID, null) ?: UUID.randomUUID().toString().also {
        prefs.put(KEY_ID, it)
        prefs.flush()
    }

    /** The name phones see for this PC. */
    var name: String
        get() = prefs.get(KEY_NAME, DEFAULT_NAME).ifBlank { DEFAULT_NAME }
        set(value) = save { prefs.put(KEY_NAME, value.trim().take(40).ifBlank { DEFAULT_NAME }) }

    /** Interface name to search on, or "" for all networks. */
    var network: String
        get() = prefs.get(KEY_NETWORK, "")
        set(value) = save { prefs.put(KEY_NETWORK, value) }

    /** Whether the "still running in the tray" tip was already shown. */
    var trayTipShown: Boolean
        get() = prefs.getBoolean(KEY_TRAY_TIP, false)
        set(value) = save { prefs.putBoolean(KEY_TRAY_TIP, value) }

    /** Check GitHub for a newer version at start-up (at most every 12 hours). */
    var autoUpdateCheck: Boolean
        get() = prefs.getBoolean(KEY_AUTO_UPDATE, true)
        set(value) = save { prefs.putBoolean(KEY_AUTO_UPDATE, value) }

    /** Notify when a phone hasn't been seen for 2 minutes (and when it's back). */
    var notifyOffline: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_OFFLINE, true)
        set(value) = save { prefs.putBoolean(KEY_NOTIFY_OFFLINE, value) }

    /** The program path the firewall rule was last confirmed for (skip netsh when unchanged). */
    var firewallOkFor: String
        get() = prefs.get(KEY_FIREWALL_OK_FOR, "")
        set(value) = save { prefs.put(KEY_FIREWALL_OK_FOR, value) }

    /** Cached "Start with Windows" state, so the registry isn't read on every start; null = never checked. */
    var startWithWindows: Boolean?
        get() = prefs.get(KEY_START_WITH_WINDOWS, null)?.toBooleanStrictOrNull()
        set(value) = save { if (value == null) prefs.remove(KEY_START_WITH_WINDOWS) else prefs.put(KEY_START_WITH_WINDOWS, value.toString()) }

    /** When a phone says its battery is low, pop up [lowBatteryMessage] on that phone. */
    var lowBatteryMessageOn: Boolean
        get() = prefs.getBoolean(KEY_LOW_BATTERY_MESSAGE_ON, true)
        set(value) = save { prefs.putBoolean(KEY_LOW_BATTERY_MESSAGE_ON, value) }

    /** The message sent to a phone whose battery is low. Blank resets it to the default. */
    var lowBatteryMessage: String
        get() = prefs.get(KEY_LOW_BATTERY_MESSAGE, DEFAULT_LOW_BATTERY_MESSAGE).ifBlank { DEFAULT_LOW_BATTERY_MESSAGE }
        set(value) = save {
            val text = Protocol.cleanText(value)
            if (text.isEmpty() || text == DEFAULT_LOW_BATTERY_MESSAGE) prefs.remove(KEY_LOW_BATTERY_MESSAGE)
            else prefs.put(KEY_LOW_BATTERY_MESSAGE, text)
        }

    var lastUpdateCheck: Long
        get() = prefs.getLong(KEY_LAST_UPDATE_CHECK, 0L)
        set(value) = save { prefs.putLong(KEY_LAST_UPDATE_CHECK, value) }

    private inline fun save(block: () -> Unit) {
        block()
        runCatching { prefs.flush() }
    }

    companion object {
        const val DEFAULT_LOW_BATTERY_MESSAGE = "Charge Phone. Low Battery alert."
        private const val KEY_LOW_BATTERY_MESSAGE_ON = "low_battery_message_on"
        private const val KEY_LOW_BATTERY_MESSAGE = "low_battery_message"
        private const val DEFAULT_NAME = "Family PC"
        private const val KEY_ID = "device_id"
        private const val KEY_NAME = "name"
        private const val KEY_NETWORK = "network"
        private const val KEY_TRAY_TIP = "tray_tip_shown"
        private const val KEY_AUTO_UPDATE = "auto_update_check"
        private const val KEY_NOTIFY_OFFLINE = "notify_offline"
        private const val KEY_FIREWALL_OK_FOR = "firewall_ok_for"
        private const val KEY_START_WITH_WINDOWS = "start_with_windows"
        private const val KEY_LAST_UPDATE_CHECK = "last_update_check"
    }
}
