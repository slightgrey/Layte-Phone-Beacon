package com.family.mobilebeacon

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.family.mobilebeacon.ui.AboutScreen
import com.family.mobilebeacon.ui.BeaconScreen
import com.family.mobilebeacon.ui.FindScreen
import com.family.mobilebeacon.ui.MainViewModel
import com.family.mobilebeacon.ui.theme.BeaconTheme
import com.family.mobilebeacon.update.AppUpdater

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    /** Selected tab (0 = My Beacon, 1 = Find Phones, 2 = About). Can be set with a "tab" extra, e.g. from adb. */
    private val tab = mutableIntStateOf(0)

    companion object {
        const val EXTRA_TAB = "tab"
    }

    private fun applyTabExtra(intent: Intent) {
        if (intent.hasExtra(EXTRA_TAB)) tab.intValue = intent.getIntExtra(EXTRA_TAB, 0).coerceIn(0, 2)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyTabExtra(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(EXTRA_TAB, tab.intValue)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.syncService()
        AppUpdater.checkIfDue(this) // at most every 12 h, silent when offline
        if (savedInstanceState != null) tab.intValue = savedInstanceState.getInt(EXTRA_TAB, 0)
        applyTabExtra(intent)

        setContent {
            BeaconTheme {
                var selected by tab
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = selected == 0,
                                onClick = { selected = 0 },
                                icon = { Icon(Icons.Filled.Notifications, contentDescription = null) },
                                label = { Text("My Beacon") },
                            )
                            NavigationBarItem(
                                selected = selected == 1,
                                onClick = { selected = 1 },
                                icon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                label = { Text("Find Phones") },
                            )
                            NavigationBarItem(
                                selected = selected == 2,
                                onClick = { selected = 2 },
                                icon = { Icon(Icons.Filled.Info, contentDescription = null) },
                                label = { Text("About") },
                            )
                        }
                    },
                ) { padding ->
                    val modifier = Modifier.padding(padding)
                    when (selected) {
                        0 -> BeaconScreen(vm, modifier)
                        1 -> FindScreen(vm, modifier)
                        else -> AboutScreen(vm, modifier)
                    }
                }
            }
        }
    }
}
