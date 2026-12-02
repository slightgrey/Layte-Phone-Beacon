package com.family.mobilebeacon.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import javax.swing.JOptionPane

fun main(args: Array<String>) {
    if (!SingleInstance.acquire()) {
        JOptionPane.showMessageDialog(
            null,
            "Layte Beacon is already running. Look for its icon in the system tray.",
            "Layte Beacon",
            JOptionPane.INFORMATION_MESSAGE,
        )
        return
    }
    val startMinimized = "--minimized" in args

    application {
        val settings = remember { DesktopSettings() }
        val trayState = rememberTrayState()
        val icon = remember { BeaconIconPainter() }
        val controller = remember {
            BeaconController(settings) { title, message, warning ->
                trayState.sendNotification(
                    Notification(title, message, if (warning) Notification.Type.Warning else Notification.Type.Info)
                )
            }
        }
        val updater = remember { DesktopUpdater(settings, quit = ::exitApplication) }
        var visible by remember { mutableStateOf(!startMinimized) }

        DisposableEffect(Unit) {
            controller.start(searching = visible)
            updater.checkIfDue()
            onDispose { controller.stop() }
        }
        // Search only while the window is open; alerts are received either way.
        LaunchedEffect(visible) { controller.setSearching(visible) }

        Tray(
            icon = icon,
            state = trayState,
            tooltip = "Layte Beacon",
            onAction = { visible = true },
            menu = {
                Item("Open Layte Beacon", onClick = { visible = true })
                Separator()
                Item("Quit", onClick = ::exitApplication)
            },
        )

        Window(
            onCloseRequest = {
                visible = false
                if (!settings.trayTipShown) {
                    settings.trayTipShown = true
                    trayState.sendNotification(
                        Notification(
                            "Layte Beacon is still running",
                            "It keeps listening for low-battery alerts. Right-click the tray icon and choose Quit to exit.",
                            Notification.Type.Info,
                        )
                    )
                }
            },
            visible = visible,
            title = "Layte Beacon",
            icon = icon,
            state = rememberWindowState(size = DpSize(560.dp, 760.dp)),
        ) {
            BeaconTheme { MainScreen(controller, updater, settings) }
        }
    }
}
