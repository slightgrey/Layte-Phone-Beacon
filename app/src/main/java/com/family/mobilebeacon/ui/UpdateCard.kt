package com.family.mobilebeacon.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.family.mobilebeacon.update.AppUpdater
import com.family.mobilebeacon.update.UpdateState

/**
 * Shown when an update is available or in progress. With [showIdle] it also shows the
 * "up to date / couldn't check" states (used on the About tab); otherwise it stays hidden.
 */
@Composable
fun UpdateCard(showIdle: Boolean = false) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val state by AppUpdater.state.collectAsStateWithLifecycle()
    // Coming back from the "Install unknown apps" settings page: continue the update.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { AppUpdater.onPermissionMaybeGranted(context) }

    val visible = when (state) {
        is UpdateState.Available, is UpdateState.NeedsPermission, is UpdateState.Downloading,
        is UpdateState.Installing -> true
        is UpdateState.Failed -> showIdle || (state as UpdateState.Failed).info != null
        else -> showIdle
    }
    if (!visible) return

    val highlight = state is UpdateState.Available || state is UpdateState.NeedsPermission
    Card(
        Modifier.fillMaxWidth(),
        colors = if (highlight) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (val s = state) {
                is UpdateState.Available -> {
                    Text("Version ${s.info.version} is available", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("You have ${AppUpdater.currentVersion(context)}. Your name and settings are kept.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { AppUpdater.install(context, s.info) }) { Text("Update") }
                        TextButton(onClick = { runCatching { uriHandler.openUri(s.info.pageUrl) } }) { Text("What's new") }
                    }
                }
                is UpdateState.NeedsPermission -> {
                    Text("Allow Layte Beacon to install its update", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Android needs your OK once: turn on \"Allow from this source\" on the next screen, then come back.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onClick = { runCatching { context.startActivity(AppUpdater.permissionSettingsIntent(context)) } }) {
                        Text("Open settings")
                    }
                }
                is UpdateState.Downloading -> {
                    Text("Downloading version ${s.info.version}…", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                }
                is UpdateState.Installing -> {
                    Text("Installing version ${s.info.version}…", style = MaterialTheme.typography.titleMedium)
                    Text("Tap Update when Android asks. The app restarts by itself.", style = MaterialTheme.typography.bodySmall)
                }
                is UpdateState.Failed -> {
                    Text(s.message, color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (s.info != null) {
                            Button(onClick = { AppUpdater.install(context, s.info) }) { Text("Try again") }
                        } else {
                            Button(onClick = { AppUpdater.checkNow(context) }) { Text("Try again") }
                        }
                    }
                }
                UpdateState.Checking -> Text("Checking for updates…")
                UpdateState.UpToDate -> UpToDateRow("You have the latest version (${AppUpdater.currentVersion(context)}).")
                UpdateState.Idle -> UpToDateRow("Version ${AppUpdater.currentVersion(context)}")
            }
        }
    }
}

@Composable
private fun UpToDateRow(text: String) {
    val context = LocalContext.current
    Text(text, style = MaterialTheme.typography.bodyMedium)
    Button(onClick = { AppUpdater.checkNow(context) }) { Text("Check for updates") }
}
