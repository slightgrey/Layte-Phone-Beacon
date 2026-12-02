package com.family.mobilebeacon.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.family.mobilebeacon.net.FoundBeacon

@Composable
fun FindScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    // Search only while this screen is visible.
    LifecycleStartEffect(Unit) {
        vm.startScanning()
        onStopOrDispose { vm.stopScanning() }
    }

    val beacons by vm.beacons.collectAsStateWithLifecycle()
    val status by vm.ringStatus.collectAsStateWithLifecycle()

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Searchable beacons", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "Phones on this Wi-Fi or hotspot with Beacon ON",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = vm::refresh) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("Refresh")
            }
        }

        if (beacons.isEmpty()) {
            EmptyState(Modifier.fillMaxSize())
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(beacons, key = { it.id }) { beacon ->
                    BeaconRow(
                        beacon = beacon,
                        status = status[beacon.id] ?: RingStatus.Idle,
                        onRing = { vm.ring(beacon) },
                        onStop = { vm.stopRing(beacon) },
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier) {
    Box(modifier.padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator()
            Text("Searching…", style = MaterialTheme.typography.titleMedium)
            Text(
                "No beacons found yet. Make sure the other phones have Beacon switched ON and are on the same Wi-Fi or hotspot.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BeaconRow(beacon: FoundBeacon, status: RingStatus, onRing: () -> Unit, onStop: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (beacon.canRing) {
                Icon(Icons.Filled.Phone, contentDescription = null, modifier = Modifier.size(32.dp))
            } else {
                Text("💻", fontSize = 26.sp, modifier = Modifier.size(32.dp), textAlign = TextAlign.Center)
            }
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(beacon.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val details = buildList {
                    if (beacon.model.isNotBlank() && beacon.model != beacon.name) add(beacon.model)
                    if (!beacon.canRing) add("Computer")
                    if (beacon.battery >= 0) add("Battery ${beacon.battery}%")
                }.joinToString(" · ")
                if (details.isNotEmpty()) {
                    Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (beacon.charging == true) {
                    Text(
                        "⚡ Connected to charger",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isSystemInDarkTheme()) Color(0xFF81C784) else Color(0xFF2E7D32),
                        fontWeight = FontWeight.Medium,
                    )
                }
                when (status) {
                    RingStatus.Ringing -> Text("Ringing now…", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                    RingStatus.Failed -> Text("No answer, try again", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    else -> Unit
                }
            }
            when {
                !beacon.canRing -> Text(
                    "Gets alerts",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                status == RingStatus.Sending -> CircularProgressIndicator(Modifier.size(32.dp))
                status == RingStatus.Ringing -> Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Stop") }
                else -> Button(onClick = onRing) { Text("Ring") }
            }
        }
    }
}
