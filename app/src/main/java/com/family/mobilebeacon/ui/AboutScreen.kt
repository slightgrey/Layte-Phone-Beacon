package com.family.mobilebeacon.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.family.mobilebeacon.R

/** Credits shown on the About tab. A link with a blank URL is hidden. */
private object Credits {
    const val DEVELOPER = "Vincent Layte"
    val LINKS = listOf(
        "GitHub" to "https://github.com/slightgrey/",
        "Website" to "https://vincelayte.me/",
        "Blog" to "https://blog.vincelayte.me/",
    ).filter { it.second.isNotBlank() }
    const val STORY =
        "I built this app for our household. My children put their phones down anywhere and " +
            "then can't find them, so with one tap any phone in the house can make a lost phone " +
            "ring loudly, even when it's on silent. It works over our home Wi-Fi or a phone " +
            "hotspot, and it doesn't need the internet."
}

@Composable
fun AboutScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val autoUpdate by vm.autoUpdateCheck.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    }

    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .padding(top = 16.dp)
                .size(96.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF1E6FD9)),
            contentAlignment = Alignment.Center,
        ) {
            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, Modifier.size(96.dp))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (version != null) {
                Text("Version $version", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Text(
                Credits.STORY,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(20.dp),
            )
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Developer", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(Credits.DEVELOPER, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (Credits.LINKS.isNotEmpty()) HorizontalDivider()
                for ((label, url) in Credits.LINKS) {
                    OutlinedButton(
                        onClick = { runCatching { uriHandler.openUri(url) } },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(label)
                            Text(
                                url.removePrefix("https://").removeSuffix("/"),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }

        Text("Updates", style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth())
        UpdateCard(showIdle = true)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Automatically check for updates", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "When the app opens and this phone is online. Finding and ringing phones never needs the internet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = autoUpdate, onCheckedChange = vm::setAutoUpdateCheck)
        }

        Text(
            "No accounts, no tracking: phones only talk to each other on your own network. The internet is used only to check for updates.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
