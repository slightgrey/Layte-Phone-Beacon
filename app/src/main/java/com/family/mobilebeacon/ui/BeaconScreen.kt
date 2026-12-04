package com.family.mobilebeacon.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.family.mobilebeacon.data.Settings as BeaconSettings

@Composable
fun BeaconScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val name by vm.name.collectAsStateWithLifecycle()
    val enabled by vm.beaconEnabled.collectAsStateWithLifecycle()
    val running by vm.serviceRunning.collectAsStateWithLifecycle()
    val setupDismissed by vm.setupDismissed.collectAsStateWithLifecycle()

    // Re-check setup items whenever we come back from a settings screen.
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeTick++ }

    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        UpdateCard() // only visible when an update is available or installing
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Beacon", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text(
                            if (enabled) "ON: this phone can be found" else "OFF: this phone is hidden",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = vm::setBeaconEnabled,
                        modifier = Modifier.size(width = 72.dp, height = 48.dp),
                    )
                }
                if (enabled) {
                    val nets = remember(resumeTick, running) { vm.networkSummary() }
                    Text(
                        when {
                            !running -> "Starting…"
                            nets == null -> "Not on Wi-Fi or hotspot: other phones can't see this one until it reconnects."
                            else -> "Listening on $nets. It turns back on by itself after a restart."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        NameCard(current = name, onSave = vm::setName)

        val alertEnabled by vm.batteryAlertEnabled.collectAsStateWithLifecycle()
        val alertLevel by vm.batteryAlertLevel.collectAsStateWithLifecycle()
        BatteryAlertCard(
            enabled = alertEnabled,
            level = alertLevel,
            beaconOn = enabled,
            onEnabledChange = vm::setBatteryAlertEnabled,
            onLevelChange = vm::setBatteryAlertLevel,
        )

        if (!setupDismissed || !allRequiredDone(LocalContext.current, resumeTick)) {
            SetupCard(resumeTick = resumeTick, onDismiss = vm::dismissSetup)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatteryAlertCard(
    enabled: Boolean,
    level: Int,
    beaconOn: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onLevelChange: (Int) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Low battery alert", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (enabled) "When this phone drops to $level%, the other phones are asked to charge it."
                        else "Off: other phones won't be told when this phone's battery is low.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(Modifier.size(12.dp))
                Switch(checked = enabled, onCheckedChange = onEnabledChange)
            }
            if (enabled) {
                Text("Alert at", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (option in BeaconSettings.BATTERY_ALERT_LEVELS) {
                        FilterChip(
                            selected = option == level,
                            onClick = { onLevelChange(option) },
                            label = { Text("$option%") },
                        )
                    }
                }
                if (!beaconOn) {
                    Text(
                        "Turn the Beacon on above: alerts are only sent while it's on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun NameCard(current: String, onSave: (String) -> Unit) {
    var text by rememberSaveable(current) { mutableStateOf(current) }
    val focus = LocalFocusManager.current
    val save = {
        onSave(text)
        focus.clearFocus()
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Phone name", style = MaterialTheme.typography.titleMedium)
            Text("This is the name other phones see in their list.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(40) },
                singleLine = true,
                placeholder = { Text("e.g. Mia's phone") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = save, enabled = text.isNotBlank() && text.trim() != current) { Text("Save name") }
        }
    }
}

// ---- Setup checklist ------------------------------------------------------------------

private fun notificationsOk(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun fullScreenOk(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
        ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

private fun batteryOk(ctx: Context): Boolean =
    ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

/** Android Go (low-RAM) phones can't grant "Display over other apps" at all: don't ask there. */
private fun overlaySupported(ctx: Context): Boolean =
    !ctx.getSystemService(ActivityManager::class.java).isLowRamDevice

/** "Display over other apps": lets a message from the PC pop up even while the phone is in use. */
private fun overlayOk(ctx: Context): Boolean = !overlaySupported(ctx) || Settings.canDrawOverlays(ctx)

@Suppress("UNUSED_PARAMETER") // tick forces re-evaluation on resume
private fun allRequiredDone(ctx: Context, tick: Int) =
    notificationsOk(ctx) && fullScreenOk(ctx) && batteryOk(ctx) && overlayOk(ctx)

@SuppressLint("BatteryLife") // Required: the beacon must keep listening while the phone sleeps.
@Composable
private fun SetupCard(resumeTick: Int, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var permTick by remember { mutableIntStateOf(0) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permTick++ }

    val tick = resumeTick + permTick
    val notif = remember(tick) { notificationsOk(ctx) }
    val full = remember(tick) { fullScreenOk(ctx) }
    val battery = remember(tick) { batteryOk(ctx) }
    val overlay = remember(tick) { overlayOk(ctx) }

    // Ask for notifications right away on first launch.
    LaunchedEffect(Unit) {
        if (!notificationsOk(ctx) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Setup (do this once on every phone)", style = MaterialTheme.typography.titleMedium)

            SetupItem("Allow notifications", "Needed to show the ringing screen.", notif) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                SetupItem("Allow full-screen alerts", "Lets the \"Found it!\" screen show on the lock screen.", full) {
                    ctx.openSettings(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                }
            }
            SetupItem("Don't restrict battery", "Otherwise the phone stops listening when it sleeps.", battery) {
                ctx.openSettings(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            }
            if (overlaySupported(ctx)) {
                SetupItem(
                    "Show messages on top",
                    "Lets messages from the PC pop up even while the phone is in use. Turn on \"Display over other apps\".",
                    overlay,
                ) {
                    ctx.openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                }
            }

            Text(oemHint(), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    ctx.openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                }) { Text("Open app settings") }
                if (notif && full && battery && overlay) {
                    TextButton(onClick = onDismiss) { Text("Done") }
                }
            }
        }
    }
}

/** Opens a per-app settings page, falling back to the generic app details page if the OEM lacks it. */
private fun Context.openSettings(action: String) {
    val uri = Uri.parse("package:$packageName")
    try {
        startActivity(Intent(action, uri))
    } catch (_: ActivityNotFoundException) {
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)) }
    }
}

@Composable
private fun SetupItem(title: String, detail: String, done: Boolean, onFix: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (done) Icons.Filled.CheckCircle else Icons.Filled.Warning,
            contentDescription = if (done) "Done" else "Needs action",
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        if (!done) TextButton(onClick = onFix) { Text("Fix") }
    }
}

private fun oemHint(): String {
    val maker = Build.MANUFACTURER.lowercase()
    return when {
        "samsung" in maker -> "Samsung: Settings → Battery → Background usage limits → make sure Layte Beacon is NOT in " +
            "\"Sleeping\" or \"Deep sleeping\" apps. In app settings → Battery choose \"Unrestricted\"."
        "xiaomi" in maker || "redmi" in maker || "poco" in maker -> "Xiaomi: in app settings turn ON \"Autostart\" and set " +
            "Battery saver to \"No restrictions\". Under Other permissions allow \"Display pop-up windows while " +
            "running in the background\" so messages from the PC can pop up." +
            " Also lock it in recent apps (pull down on its card) so \"Clear all\" doesn't stop it."
        "oppo" in maker || "realme" in maker || "oneplus" in maker -> "OPPO/realme/OnePlus: in app settings allow " +
            "\"Auto launch\" / \"Allow background activity\"." +
            " Also lock it in recent apps (pull down on its card) so \"Clear all\" doesn't stop it."
        "vivo" in maker -> "vivo: Settings → Battery → Background power consumption management → Layte Beacon → " +
            "\"Allow high background power consumption\", and turn on Autostart for it (i Manager → App manager → " +
            "Autostart manager)." +
            " Also lock it in recent apps (pull down on its card) so \"Clear all\" doesn't stop it."
        "huawei" in maker || "honor" in maker -> "Huawei/Honor: Settings → Battery → App launch → Layte Beacon → Manage manually, " +
            "turn all three switches on."
        else -> "If the beacon stops after a while, open app settings and allow it to run in the background / auto-start."
    }
}
