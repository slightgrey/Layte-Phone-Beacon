package com.family.mobilebeacon.desktop

import com.family.mobilebeacon.update.UpdateChecker
import com.family.mobilebeacon.update.UpdateInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.io.File
import java.net.URI
import java.util.Base64

sealed interface DesktopUpdateState {
    data object Idle : DesktopUpdateState
    data object Checking : DesktopUpdateState
    data object UpToDate : DesktopUpdateState
    data class Available(val info: UpdateInfo) : DesktopUpdateState
    data class Downloading(val info: UpdateInfo, val progress: Float) : DesktopUpdateState
    data class Installing(val info: UpdateInfo) : DesktopUpdateState
    data class Failed(val message: String, val info: UpdateInfo? = null) : DesktopUpdateState
}

/**
 * Checks GitHub for a newer Layte Beacon for Windows. "Update now" downloads the .msi
 * (SHA-256 checked against GitHub's record), installs it quietly over this one and restarts.
 */
class DesktopUpdater(private val settings: DesktopSettings, private val quit: () -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<DesktopUpdateState>(DesktopUpdateState.Idle)
    val state: StateFlow<DesktopUpdateState> = _state.asStateFlow()

    val currentVersion: String = System.getProperty("layte.version") ?: "0"

    /** Path of the installed launcher; null when run from source (then we just open the release page). */
    private val installedExe: String? = System.getProperty("jpackage.app-path")

    fun checkIfDue() {
        if (!settings.autoUpdateCheck) return
        if (System.currentTimeMillis() - settings.lastUpdateCheck < CHECK_EVERY_MS) return
        scope.launch { check(manual = false) }
    }

    fun checkNow() {
        scope.launch { check(manual = true) }
    }

    private fun check(manual: Boolean) {
        if (_state.value is DesktopUpdateState.Downloading || _state.value is DesktopUpdateState.Installing) return
        _state.value = DesktopUpdateState.Checking
        _state.value = try {
            val info = UpdateChecker.checkForUpdate(currentVersion, ".msi")
            settings.lastUpdateCheck = System.currentTimeMillis()
            if (info != null) DesktopUpdateState.Available(info) else DesktopUpdateState.UpToDate
        } catch (e: Exception) {
            if (manual) DesktopUpdateState.Failed("Couldn't check for updates. Is this PC online?") else DesktopUpdateState.Idle
        }
    }

    fun openReleasePage(info: UpdateInfo) {
        runCatching { Desktop.getDesktop().browse(URI(info.pageUrl)) }
    }

    fun install(info: UpdateInfo) {
        val exe = installedExe
        if (exe == null || info.sha256 == null) {
            // Running from source, or GitHub has no checksum to verify against: let the user decide.
            openReleasePage(info)
            return
        }
        scope.launch {
            try {
                _state.value = DesktopUpdateState.Downloading(info, 0f)
                val dir = File(System.getProperty("java.io.tmpdir"), "LayteBeacon-update").apply { deleteRecursively(); mkdirs() }
                val msi = UpdateChecker.download(info, File(dir, info.assetName)) { done, total ->
                    if (total > 0) _state.value = DesktopUpdateState.Downloading(info, done.toFloat() / total)
                }
                _state.value = DesktopUpdateState.Installing(info)
                launchInstallerAndRestart(msi, exe)
                quit() // the installer replaces our files, so this copy must close
            } catch (e: Exception) {
                _state.value = DesktopUpdateState.Failed(e.message ?: "Update failed", info)
            }
        }
    }

    /**
     * A hidden PowerShell waits for this app to exit, runs the installer with a small progress
     * bar (per-user install: no admin prompt), then starts the new version.
     */
    private fun launchInstallerAndRestart(msi: File, exe: String) {
        fun ps(value: String) = "'" + value.replace("'", "''") + "'"
        val script = "Start-Sleep -Seconds 3; " +
            "Start-Process -FilePath msiexec.exe -Wait -ArgumentList ${ps("/i")},${ps("\"${msi.absolutePath}\"")},${ps("/passive")},${ps("/norestart")}; " +
            "Start-Process -FilePath ${ps(exe)}"
        val encoded = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        ProcessBuilder("powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-EncodedCommand", encoded).start()
    }

    private companion object {
        const val CHECK_EVERY_MS = 12 * 60 * 60 * 1000L
    }
}
