package com.family.mobilebeacon.desktop

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.family.mobilebeacon.net.FoundBeacon
import com.family.mobilebeacon.net.Protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Blue = Color(0xFF1E6FD9)
private val Amber = Color(0xFFFFB300)

@Composable
fun BeaconTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(primary = Color(0xFF9CC3FF), secondary = Color(0xFF4DB6AC))
    } else {
        lightColorScheme(primary = Blue, secondary = Color(0xFF00897B))
    }
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}

@Composable
fun MainScreen(controller: BeaconController, updater: DesktopUpdater, settings: DesktopSettings) {
    val beacons by controller.beacons.collectAsState()
    val status by controller.ringStatus.collectAsState()
    val messageStatus by controller.messageStatus.collectAsState()
    val alerts by controller.alerts.collectAsState()
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }

    val offline by controller.offline.collectAsState()
    val updateState by updater.state.collectAsState()
    var page by remember { mutableStateOf(Page.Phones) }
    // Each tab keeps its own scroll position.
    val scrolls = remember { Page.entries.associateWith { ScrollState(0) } }

    Column(Modifier.fillMaxSize()) {
        // Always visible: the title, and anything that needs attention whatever tab is open.
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TitleBar(controller)
            UpdateBanner(updater, showIdle = false)
            FirewallWarning(controller)
            if (alerts.isNotEmpty()) AlertsCard(alerts, onDismiss = controller::dismissAlerts)
        }

        PrimaryTabRow(selectedTabIndex = page.ordinal) {
            for (p in Page.entries) {
                val label = when (p) {
                    Page.Phones -> if (beacons.isEmpty()) "Phones" else "Phones (${beacons.size})"
                    Page.Offline -> if (offline.isEmpty()) "Offline" else "Offline (${offline.size})"
                    Page.Updates -> if (updateState is DesktopUpdateState.Available) "Updates •" else "Updates"
                    else -> p.label
                }
                Tab(
                    selected = page == p,
                    onClick = { page = p },
                    text = { Text(label, maxLines = 1, softWrap = false) },
                )
            }
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(scrolls.getValue(page)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (page) {
                Page.Phones -> {
                    NetworkBar(controller)
                    if (beacons.isEmpty()) {
                        EmptyState()
                    } else {
                        PhoneList(
                            beacons = beacons,
                            ringStatus = status,
                            messageStatus = messageStatus,
                            now = now,
                            controller = controller,
                        )
                    }
                }
                Page.Offline -> OfflineCard(controller)
                Page.LowBattery -> LowBatteryMessageCard(controller)
                Page.ThisPc -> ThisPcCard(controller, settings)
                Page.Updates -> UpdatesCard(updater, settings)
            }
        }
    }
}

/** The tabs along the top of the window. */
private enum class Page(val label: String) {
    Phones("Phones"), Offline("Offline"), LowBattery("Low battery"), ThisPc("This PC"), Updates("Updates"),
}

/** Banner for an available / in-progress update. With [showIdle] it also shows up-to-date states. */
@Composable
private fun UpdateBanner(updater: DesktopUpdater, showIdle: Boolean) {
    val state by updater.state.collectAsState()
    val active = state is DesktopUpdateState.Available || state is DesktopUpdateState.Downloading ||
        state is DesktopUpdateState.Installing || (state is DesktopUpdateState.Failed && (state as DesktopUpdateState.Failed).info != null)
    if (!active && !showIdle) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val s = state) {
            is DesktopUpdateState.Available -> Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Version ${s.info.version} is available", fontWeight = FontWeight.Bold)
                    Text(
                        "You have ${updater.currentVersion}. Layte Beacon will close, update and reopen by itself.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { updater.install(s.info) }) { Text("Update now") }
                        TextButton(onClick = { updater.openReleasePage(s.info) }) { Text("What's new") }
                    }
                }
            }
            is DesktopUpdateState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Downloading version ${s.info.version}…")
                LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
            }
            is DesktopUpdateState.Installing -> Text("Installing version ${s.info.version}… Layte Beacon will reopen shortly.")
            is DesktopUpdateState.Failed -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                if (s.info != null) TextButton(onClick = { updater.install(s.info) }) { Text("Try again") }
            }
            DesktopUpdateState.Checking -> Text("Checking for updates…")
            DesktopUpdateState.UpToDate -> Text("You have the latest version (${updater.currentVersion}).")
            DesktopUpdateState.Idle -> Text("Version ${updater.currentVersion}")
        }
    }
}

@Composable
private fun UpdatesCard(updater: DesktopUpdater, settings: DesktopSettings) {
    var auto by remember { mutableStateOf(settings.autoUpdateCheck) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Updates", style = MaterialTheme.typography.titleMedium)
            UpdateBanner(updater, showIdle = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = auto, onCheckedChange = {
                    settings.autoUpdateCheck = it
                    auto = it
                })
                Text("Automatically check for updates", modifier = Modifier.weight(1f))
                OutlinedButton(onClick = updater::checkNow) { Text("Check now") }
            }
            Text(
                "Uses the internet only to check GitHub for a new version. Finding and ringing phones never does.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TitleBar(controller: BeaconController) {
    val listening by controller.listening.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Layte Beacon", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                when (listening) {
                    true -> "● Listening for alerts from phones"
                    false -> "● Can't listen for alerts: UDP port 45454 is busy. Is another copy of Layte Beacon running?"
                    null -> "● Starting…"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (listening == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedButton(onClick = controller::refresh, modifier = Modifier.height(CompactButtonHeight), contentPadding = CompactButtonPadding) {
            Text("Refresh")
        }
    }
}

/** Shown above the tabs while Windows Firewall blocks phones from reaching this PC. */
@Composable
private fun FirewallWarning(controller: BeaconController) {
    val firewallAllowed by controller.firewallAllowed.collectAsState()
    if (firewallAllowed) return
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Phones can't reach this PC yet", fontWeight = FontWeight.Bold)
            Text(
                "Windows Firewall is blocking them, so this PC won't get low-battery alerts and won't " +
                    "show up on the phones. Allowing it needs admin rights once (only UDP port 45454, " +
                    "only on Private networks).",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = controller::allowThroughFirewall) { Text("Allow in firewall") }
        }
    }
}

/** "Search on: [network ▾]" at the top of the Phones tab. */
@Composable
private fun NetworkBar(controller: BeaconController) {
    val networks by controller.networks.collectAsState()
    val selected by controller.selectedNetwork.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Search on:", style = MaterialTheme.typography.labelLarge)
        Box {
            val current = networks.firstOrNull { it.name == selected }?.label
                ?: if (selected.isEmpty()) "All networks (${networks.size})" else "Not connected"
            OutlinedButton(
                onClick = { menuOpen = true },
                modifier = Modifier.height(CompactButtonHeight),
                contentPadding = CompactButtonPadding,
            ) { Text("$current  ▾", maxLines = 1) }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("All networks") },
                    onClick = { controller.selectNetwork(""); menuOpen = false },
                )
                for (net in networks) {
                    DropdownMenuItem(
                        text = { Text(net.label) },
                        onClick = { controller.selectNetwork(net.name); menuOpen = false },
                    )
                }
            }
        }
    }
    if (networks.isEmpty()) {
        Text(
            "This PC isn't on any network. Connect Ethernet or Wi-Fi to the same network as the phones.",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun AlertsCard(alerts: List<BatteryAlert>, onDismiss: () -> Unit) {
    val timeFormat = remember { DateTimeFormatter.ofPattern("h:mm a") }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Amber, contentColor = Color.Black),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🪫  Low battery", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Dismiss", color = Color.Black) }
            }
            for (alert in alerts.take(5)) {
                Text("${alert.time.format(timeFormat)}  ·  ${alert.name} is at ${alert.level}%. Please charge ${alert.name}.")
            }
        }
    }
}

@Composable
private fun EmptyState() {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(Modifier.size(32.dp))
            Text("Searching…", style = MaterialTheme.typography.titleMedium)
            Text(
                "No phones found yet. Make sure they have Beacon switched ON and are on the same network as " +
                    "this PC (Ethernet or Wi-Fi). If Windows asked about the firewall, choose Allow.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val CompactButtonHeight = 32.dp
private val CompactButtonPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)

/** All found phones (and PCs) in one card, one slim row each. */
@Composable
private fun PhoneList(
    beacons: List<FoundBeacon>,
    ringStatus: Map<String, RingStatus>,
    messageStatus: Map<String, MessageState>,
    now: Long,
    controller: BeaconController,
) {
    Card(Modifier.fillMaxWidth()) {
        beacons.forEachIndexed { index, beacon ->
            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 12.dp))
            PhoneRow(
                beacon = beacon,
                status = ringStatus[beacon.id] ?: RingStatus.Idle,
                messageStatus = messageStatus[beacon.id],
                network = controller.networkOf(beacon)?.label,
                secondsAgo = ((now - beacon.lastSeenMs) / 1000).coerceAtLeast(0),
                onRing = { controller.ring(beacon) },
                onStop = { controller.stopRing(beacon) },
                onMessage = { text -> controller.sendMessage(beacon, text) },
            )
        }
    }
}

/**
 * One phone in two short lines: name and battery, then model · network · last seen.
 * A third line appears only while something is happening (ringing, a message).
 */
@Composable
private fun PhoneRow(
    beacon: FoundBeacon,
    status: RingStatus,
    messageStatus: MessageState?,
    network: String?,
    secondsAgo: Long,
    onRing: () -> Unit,
    onStop: () -> Unit,
    onMessage: (String) -> Unit,
) {
    var composing by remember { mutableStateOf(false) }
    if (composing) {
        MessageDialog(
            phoneName = beacon.name,
            onSend = { composing = false; onMessage(it) },
            onCancel = { composing = false },
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (beacon.canRing) "📱" else "💻", fontSize = 20.sp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    beacon.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (beacon.battery >= 0) BatteryBadge(beacon.battery, charging = beacon.charging == true)
            }
            val details = buildList {
                if (beacon.model.isNotBlank() && beacon.model != beacon.name) add(beacon.model)
                if (network != null) add(network)
                add(if (secondsAgo <= 3) "just now" else "${secondsAgo}s ago")
                if (beacon.canRing && !beacon.canMessage) add("update app for messages")
            }.joinToString(" · ")
            Text(
                details,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            when (status) {
                RingStatus.Ringing -> Text("Ringing now…", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                RingStatus.Failed -> Text("No answer, try again", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                else -> Unit
            }
            if (messageStatus != null) MessageStatusLine(messageStatus)
        }
        Spacer(Modifier.width(8.dp))
        if (beacon.canRing) {
            OutlinedButton(
                onClick = { composing = true },
                enabled = beacon.canMessage && messageStatus?.status != MessageStatus.Sending,
                modifier = Modifier.height(CompactButtonHeight),
                contentPadding = CompactButtonPadding,
            ) { Text("Message") }
            Spacer(Modifier.width(6.dp))
        }
        Box(Modifier.width(64.dp), contentAlignment = Alignment.Center) {
            when {
                !beacon.canRing -> Text("PC", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                status == RingStatus.Sending -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                status == RingStatus.Ringing -> Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.height(CompactButtonHeight).fillMaxWidth(),
                    contentPadding = CompactButtonPadding,
                ) { Text("Stop") }
                else -> Button(
                    onClick = onRing,
                    modifier = Modifier.height(CompactButtonHeight).fillMaxWidth(),
                    contentPadding = CompactButtonPadding,
                ) { Text("Ring") }
            }
        }
    }
}

/** How the last message to this phone is doing: sending, delivered / waiting for OK, seen, failed. */
@Composable
private fun MessageStatusLine(state: MessageState) {
    val green = if (isSystemInDarkTheme()) Color(0xFF81C784) else Color(0xFF2E7D32)
    val time = remember { DateTimeFormatter.ofPattern("h:mm a") }
    val style = MaterialTheme.typography.labelSmall
    when (state.status) {
        MessageStatus.Sending -> Text("Sending message…", color = MaterialTheme.colorScheme.onSurfaceVariant, style = style)
        MessageStatus.Delivered -> Text(
            if (state.waitsForSeen) "✓ Message delivered · waiting for OK" else "✓ Message delivered",
            color = green,
            style = style,
        )
        MessageStatus.Seen -> Text(
            "✓✓ Message seen at ${state.seenAt?.format(time) ?: "just now"}",
            color = green,
            fontWeight = FontWeight.Medium,
            style = style,
        )
        MessageStatus.Failed -> Text("Message not delivered, try again", color = MaterialTheme.colorScheme.error, style = style)
    }
}

/** Write a flash message: it pops up on the phone until someone taps OK. */
@Composable
private fun MessageDialog(phoneName: String, onSend: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val canSend = text.isNotBlank()
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Message to $phoneName") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "It pops up on the phone and beeps, even on Do Not Disturb, until someone taps OK.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(Protocol.MAX_TEXT) },
                    placeholder = { Text("e.g. Dinner is ready!") },
                    minLines = 3,
                    maxLines = 6,
                    supportingText = { Text("${text.length} / ${Protocol.MAX_TEXT}") },
                    modifier = Modifier.width(420.dp),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSend(text.trim()) }, enabled = canSend) { Text("Send") }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancel") }
        },
    )
}

/** A short battery bar and the percentage, with ⚡ while charging. Fits next to the phone's name. */
@Composable
private fun BatteryBadge(level: Int, charging: Boolean) {
    val color = when {
        level <= 15 -> Color(0xFFD32F2F)
        level <= 30 -> Amber
        else -> Color(0xFF43A047)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(
            progress = { level / 100f },
            modifier = Modifier.width(36.dp).height(6.dp),
            color = color,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            gapSize = 0.dp,            // a plain solid bar, not Material 3's split style
            drawStopIndicator = {},
        )
        Text("$level%", style = MaterialTheme.typography.labelSmall)
        if (charging) {
            Text(
                "⚡",
                style = MaterialTheme.typography.labelSmall,
                color = if (isSystemInDarkTheme()) Color(0xFF81C784) else Color(0xFF2E7D32),
            )
        }
    }
}

/** Phones that were here but haven't answered for 2 minutes, plus the notification switch. */
@Composable
private fun OfflineCard(controller: BeaconController) {
    val offline by controller.offline.collectAsState()
    val notify by controller.notifyOffline.collectAsState()
    val time = remember { DateTimeFormatter.ofPattern("h:mm a") }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Offline phones", style = MaterialTheme.typography.titleMedium)
            if (offline.isEmpty()) {
                Text(
                    "None. A phone shows up here if it hasn't answered for 2 minutes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (phone in offline) {
                val seen = Instant.ofEpochMilli(phone.lastSeenMs).atZone(ZoneId.systemDefault()).format(time)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("📵", fontSize = 20.sp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(phone.name, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Last seen $seen",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { controller.forgetOffline(phone.id) }) { Text("Forget") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = notify, onCheckedChange = controller::setNotifyOffline)
                Text("Notify me when a phone goes offline or comes back")
            }
        }
    }
}

/** The message that pops up on a phone when its battery runs low, and its on/off switch. */
@Composable
private fun LowBatteryMessageCard(controller: BeaconController) {
    val on by controller.lowBatteryMessageOn.collectAsState()
    val saved by controller.lowBatteryMessage.collectAsState()
    var text by remember(saved) { mutableStateOf(saved) }
    val changed = text.trim() != saved && text.isNotBlank()

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Low battery message", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = on, onCheckedChange = controller::setLowBatteryMessageOn)
                Text("Pop up this message on a phone when its battery is low")
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(Protocol.MAX_TEXT) },
                    enabled = on,
                    minLines = 1,
                    maxLines = 3,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { controller.setLowBatteryMessage(text) }, enabled = on && changed) { Text("Save") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "It beeps on the phone until someone taps OK, even on Do Not Disturb. Each phone sends " +
                        "its alert at the level set on that phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (on && saved != DesktopSettings.DEFAULT_LOW_BATTERY_MESSAGE) {
                    TextButton(onClick = { controller.setLowBatteryMessage("") }) { Text("Reset to default") }
                }
            }
        }
    }
}

@Composable
private fun ThisPcCard(controller: BeaconController, settings: DesktopSettings) {
    val name by controller.name.collectAsState()
    var text by remember(name) { mutableStateOf(name) }
    // Cached; the registry is read once (first run after updating) and when the box is clicked.
    var autostart by remember { mutableStateOf(settings.startWithWindows ?: false) }
    LaunchedEffect(Unit) {
        if (settings.startWithWindows == null && Autostart.supported) {
            val actual = withContext(Dispatchers.IO) { Autostart.isEnabled() }
            settings.startWithWindows = actual
            autostart = actual
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("This PC", style = MaterialTheme.typography.titleMedium)
            Text(
                "Phones with Beacon ON send their low-battery alerts here too. This is the name they see:",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(40) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { controller.rename(text) }, enabled = text.isNotBlank() && text.trim() != name) {
                    Text("Save")
                }
            }
            if (Autostart.supported) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = autostart, onCheckedChange = {
                        Autostart.setEnabled(it)
                        autostart = Autostart.isEnabled()
                        settings.startWithWindows = autostart
                    })
                    Text("Start with Windows (in the tray)")
                }
            }
            Text(
                "Closing this window keeps Layte Beacon running in the system tray. Use Quit in the tray menu to exit.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
