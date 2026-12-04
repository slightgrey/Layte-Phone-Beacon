package com.family.mobilebeacon.desktop

import com.family.mobilebeacon.net.BeaconInfo
import com.family.mobilebeacon.net.BeaconResponder
import com.family.mobilebeacon.net.BeaconScanner
import com.family.mobilebeacon.net.FoundBeacon
import com.family.mobilebeacon.net.LocalNet
import com.family.mobilebeacon.net.Message
import com.family.mobilebeacon.net.PresenceTracker
import com.family.mobilebeacon.net.Subnets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class RingStatus { Idle, Sending, Ringing, Failed }

/** Progress of a flash message to one phone. Cleared a few seconds after it finishes. */
enum class MessageStatus { Sending, Delivered, Failed }

/** A "please charge me" message received from a phone. */
data class BatteryAlert(val fromId: String, val name: String, val level: Int, val time: LocalTime)

/**
 * Everything the desktop app does, without UI: searches for phones (scanner), and listens on
 * the beacon port (responder) so phones can find this PC and send it low-battery alerts.
 */
class BeaconController(
    private val settings: DesktopSettings,
    private val notify: (title: String, message: String, warning: Boolean) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _networks = MutableStateFlow(DesktopNetworks.list(0))
    /** The PC's real local networks, for the network picker. */
    val networks: StateFlow<List<LocalNet>> = _networks.asStateFlow()

    private val _selectedNetwork = MutableStateFlow(settings.network)
    /** Interface name being searched, or "" for all networks. */
    val selectedNetwork: StateFlow<String> = _selectedNetwork.asStateFlow()

    private val _name = MutableStateFlow(settings.name)
    val name: StateFlow<String> = _name.asStateFlow()

    private val _listening = MutableStateFlow<Boolean?>(null)
    /** null = starting, true = listening for alerts, false = the port is unavailable. */
    val listening: StateFlow<Boolean?> = _listening.asStateFlow()

    private val _alerts = MutableStateFlow<List<BatteryAlert>>(emptyList())
    val alerts: StateFlow<List<BatteryAlert>> = _alerts.asStateFlow()

    private val _ringStatus = MutableStateFlow<Map<String, RingStatus>>(emptyMap())
    val ringStatus: StateFlow<Map<String, RingStatus>> = _ringStatus.asStateFlow()
    private val resetJobs = mutableMapOf<String, Job>()
    /** When each phone acknowledged our RING, to notice when it stops ringing elsewhere. */
    private val rangAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val _messageStatus = MutableStateFlow<Map<String, MessageStatus>>(emptyMap())
    val messageStatus: StateFlow<Map<String, MessageStatus>> = _messageStatus.asStateFlow()
    private val messageClearJobs = mutableMapOf<String, Job>()

    private val scanner = BeaconScanner(
        networks = ::activeNetworks,
        selfId = { settings.deviceId },
        selfName = { _name.value },
        log = ::log,
        staleAfterMs = 15_000, // PC Wi-Fi adapters drop packets now and then; don't flicker
    )
    val beacons: StateFlow<List<FoundBeacon>> = scanner.beacons

    private val responder = BeaconResponder(
        info = { BeaconInfo(settings.deviceId, _name.value, osLabel(), -1, Message.KIND_DESKTOP) },
        onRing = { from ->
            // Older phone apps (before 1.4) may still offer to ring a PC.
            Toolkit.getDefaultToolkit().beep()
            notify("$from is looking for this PC", "Someone rang \"${_name.value}\" from their phone.", true)
        },
        onStop = {},
        onBatteryLow = { fromId, fromName, level ->
            val name = fromName.ifBlank { "A phone" }
            _alerts.update { (listOf(BatteryAlert(fromId, name, level, LocalTime.now())) + it).take(MAX_ALERTS) }
            notify("$name is at $level%", "Please charge $name.", true)
        },
        log = ::log,
        reuseAddress = false, // on Windows, reuse would let two copies share the port silently
        onBound = { _listening.value = it },
    )

    // ---- Offline phones ---------------------------------------------------------------------

    private val presence = PresenceTracker()
    private val _offline = MutableStateFlow<List<PresenceTracker.Phone>>(emptyList())
    /** Phones not seen for 2 minutes, for the Offline list. */
    val offline: StateFlow<List<PresenceTracker.Phone>> = _offline.asStateFlow()

    private val _notifyOffline = MutableStateFlow(settings.notifyOffline)
    val notifyOffline: StateFlow<Boolean> = _notifyOffline.asStateFlow()
    @Volatile private var windowVisible = true

    fun setNotifyOffline(on: Boolean) {
        settings.notifyOffline = on
        _notifyOffline.value = on
        setSearching(windowVisible) // tray searching depends on this setting
    }

    fun forgetOffline(id: String) {
        presence.forget(id)
        _offline.value = presence.offline()
    }

    private fun handle(events: List<PresenceTracker.Event>) {
        if (events.isEmpty()) return
        _offline.value = presence.offline()
        if (!_notifyOffline.value) return
        val time = DateTimeFormatter.ofPattern("h:mm a")
        for (event in events) when (event) {
            is PresenceTracker.Event.WentOffline -> {
                val seen = Instant.ofEpochMilli(event.phone.lastSeenMs).atZone(ZoneId.systemDefault()).format(time)
                notify(
                    "${event.phone.name} is offline",
                    "Not seen since $seen. It may have left Wi-Fi, been switched off, or its Beacon was turned off.",
                    true,
                )
            }
            is PresenceTracker.Event.BackOnline ->
                notify("${event.phone.name} is back online", "It can be found and rung again.", false)
            is PresenceTracker.Event.AllGone -> notify(
                "Can't see any phones",
                "All ${event.count} phones disappeared at once. Is this PC still connected to the network?",
                true,
            )
            PresenceTracker.Event.AllBack ->
                notify("Phones are visible again", "This PC can see the phones on the network again.", false)
        }
    }

    /**
     * False when Windows Firewall would block phones from reaching this PC. Starts optimistic:
     * if the rule was already confirmed for this exact program, netsh isn't run at all.
     */
    private val _firewallAllowed = MutableStateFlow(true)
    val firewallAllowed: StateFlow<Boolean> = _firewallAllowed.asStateFlow()

    /** Runs netsh in the background (start-up only when the program changed, e.g. after an update). */
    private fun checkFirewall(force: Boolean) {
        val program = Firewall.program
        if (!force && program != null && settings.firewallOkFor == program) return
        scope.launch {
            val ok = Firewall.isAllowed()
            _firewallAllowed.value = ok
            settings.firewallOkFor = if (ok) program.orEmpty() else ""
        }
    }

    /** Always listen for alerts; search only while [searching] (i.e. the window is open). */
    fun start(searching: Boolean) {
        responder.start(scope)
        setSearching(searching)
        checkFirewall(force = false)
        // Offline watch: feed every search result in, and check the clock every 15 s.
        scope.launch { beacons.collect { list -> handle(presence.seen(list.filter { it.canRing })) } }
        scope.launch {
            while (true) {
                delay(15_000)
                handle(presence.tick(System.currentTimeMillis()))
            }
        }
        // A phone stopped by "Found it!", its timeout or another device reports ringing=false:
        // switch our Stop button back to Ring instead of waiting out the full minute.
        scope.launch {
            beacons.collect { list ->
                for (beacon in list) {
                    val since = rangAt[beacon.id] ?: continue
                    if (_ringStatus.value[beacon.id] == RingStatus.Ringing && beacon.stoppedRingingSince(since)) {
                        rangAt.remove(beacon.id)
                        synchronized(resetJobs) { resetJobs.remove(beacon.id) }?.cancel()
                        setStatus(beacon.id, RingStatus.Idle)
                    }
                }
            }
        }
    }

    /**
     * Window open: search every 2 s. In the tray: keep searching quietly every 30 s so offline
     * phones are noticed (or stop entirely if offline notifications are switched off).
     */
    fun setSearching(windowOpen: Boolean) {
        windowVisible = windowOpen
        when {
            windowOpen -> {
                scanner.setInterval(BeaconScanner.DISCOVER_INTERVAL_MS)
                scanner.start(scope)
            }
            _notifyOffline.value -> {
                scanner.setInterval(TRAY_SEARCH_MS)
                scanner.start(scope)
            }
            else -> scanner.stop()
        }
    }

    /** Shows the Windows admin prompt to add the firewall rule, then re-checks. */
    fun allowThroughFirewall() {
        scope.launch {
            Firewall.requestAllow()
            checkFirewall(force = true)
        }
    }

    fun stop() {
        scanner.stop()
        responder.stop()
        scope.cancel()
    }

    fun refresh() {
        checkFirewall(force = true) // the user asked: worth the netsh call
        _networks.value = DesktopNetworks.list(0)
        scanner.refresh(scope)
    }

    fun selectNetwork(interfaceName: String) {
        _selectedNetwork.value = interfaceName
        settings.network = interfaceName
        refresh()
    }

    fun rename(value: String) {
        settings.name = value
        _name.value = settings.name
    }

    fun dismissAlerts() {
        _alerts.value = emptyList()
    }

    /** Which of the PC's networks a phone was found on, e.g. "Wi-Fi (192.168.68.115)". */
    fun networkOf(beacon: FoundBeacon): LocalNet? = _networks.value.firstOrNull { Subnets.contains(it, beacon.address) }

    fun ring(beacon: FoundBeacon) = command(beacon, ring = true)
    fun stopRing(beacon: FoundBeacon) = command(beacon, ring = false)

    private fun command(beacon: FoundBeacon, ring: Boolean) {
        synchronized(resetJobs) { resetJobs.remove(beacon.id) }?.cancel()
        setStatus(beacon.id, RingStatus.Sending)
        scope.launch {
            val acked = scanner.sendCommand(beacon, ring)
            when {
                !acked -> {
                    setStatus(beacon.id, RingStatus.Failed)
                    resetLater(beacon.id, 3_000)
                }
                ring -> {
                    rangAt[beacon.id] = System.currentTimeMillis()
                    setStatus(beacon.id, RingStatus.Ringing)
                    resetLater(beacon.id, RING_MS) // phones stop by themselves after 60 s
                }
                else -> {
                    rangAt.remove(beacon.id)
                    setStatus(beacon.id, RingStatus.Idle)
                }
            }
        }
    }

    /** Sends a flash message that pops up on [beacon] until someone taps OK. */
    fun sendMessage(beacon: FoundBeacon, text: String) {
        val id = beacon.id
        synchronized(messageClearJobs) { messageClearJobs.remove(id) }?.cancel()
        _messageStatus.update { it + (id to MessageStatus.Sending) }
        scope.launch {
            val acked = scanner.sendFlash(beacon, text)
            _messageStatus.update { it + (id to if (acked) MessageStatus.Delivered else MessageStatus.Failed) }
            val clear = launch {
                delay(MESSAGE_STATUS_MS)
                _messageStatus.update { it - id }
            }
            synchronized(messageClearJobs) { messageClearJobs[id] = clear }
        }
    }

    private fun resetLater(id: String, afterMs: Long) {
        val job = scope.launch {
            delay(afterMs)
            setStatus(id, RingStatus.Idle)
        }
        synchronized(resetJobs) { resetJobs[id] = job }
    }

    private fun setStatus(id: String, status: RingStatus) {
        _ringStatus.update { it + (id to status) }
    }

    /** Networks to search right now: all real ones, or just the one the user picked. */
    private fun activeNetworks(): List<LocalNet> {
        val all = DesktopNetworks.list()
        _networks.value = all
        val selected = _selectedNetwork.value
        return if (selected.isEmpty()) all else all.filter { it.name == selected }
    }

    private fun osLabel(): String = System.getProperty("os.name") ?: "Computer"

    private fun log(message: String) = System.err.println("[LayteBeacon] $message")

    private companion object {
        const val MAX_ALERTS = 20
        const val RING_MS = 60_000L
        const val TRAY_SEARCH_MS = 30_000L
        const val MESSAGE_STATUS_MS = 5_000L
    }
}
