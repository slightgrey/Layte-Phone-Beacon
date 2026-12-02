package com.family.mobilebeacon.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.util.Log
import com.family.mobilebeacon.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/** What the update check is doing, for the UI. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    /** Android must allow Layte Beacon to install apps (once). */
    data class NeedsPermission(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateState
    data class Installing(val info: UpdateInfo) : UpdateState
    data class Failed(val message: String, val info: UpdateInfo? = null) : UpdateState
}

/**
 * Checks GitHub for a newer Layte Beacon, downloads the APK (SHA-256 checked) and hands it to
 * Android's installer. Android itself refuses an update not signed with the same key.
 */
object AppUpdater {
    private const val TAG = "AppUpdater"
    private const val CHECK_EVERY_MS = 12 * 60 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    fun currentVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

    /** Automatic check: only if enabled and the last one was over 12 hours ago. Silent when offline. */
    fun checkIfDue(context: Context) {
        val app = context.applicationContext
        scope.launch {
            val settings = Settings(app)
            if (!settings.autoUpdateCheck.first()) return@launch
            if (System.currentTimeMillis() - settings.lastUpdateCheck.first() < CHECK_EVERY_MS) return@launch
            check(app, manual = false)
        }
    }

    /** "Check for updates" button. */
    fun checkNow(context: Context) {
        val app = context.applicationContext
        scope.launch { check(app, manual = true) }
    }

    private suspend fun check(context: Context, manual: Boolean) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        _state.value = UpdateState.Checking
        try {
            val info = UpdateChecker.checkForUpdate(currentVersion(context), ".apk")
            Settings(context).setLastUpdateCheck(System.currentTimeMillis())
            _state.value = if (info != null) UpdateState.Available(info) else UpdateState.UpToDate
        } catch (e: Exception) {
            Log.i(TAG, "Update check failed: ${e.message}")
            // An automatic check with no internet is normal: stay quiet.
            _state.value = if (manual) UpdateState.Failed("Couldn't check for updates. Is this phone online?") else UpdateState.Idle
        }
    }

    /** Download and install [info]. Asks for the install permission first if needed. */
    fun install(context: Context, info: UpdateInfo) {
        val app = context.applicationContext
        if (!app.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.NeedsPermission(info)
            return
        }
        scope.launch {
            try {
                _state.value = UpdateState.Downloading(info, 0f)
                val dir = File(app.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
                val apk = UpdateChecker.download(info, File(dir, info.assetName)) { done, total ->
                    if (total > 0) _state.value = UpdateState.Downloading(info, done.toFloat() / total)
                }
                _state.value = UpdateState.Installing(info)
                startInstall(app, apk)
            } catch (e: IOException) {
                _state.value = UpdateState.Failed(e.message ?: "Download failed", info)
            } catch (e: Exception) {
                Log.w(TAG, "Install failed", e)
                _state.value = UpdateState.Failed("Couldn't install the update", info)
            }
        }
    }

    /** Settings page where the user allows "Install unknown apps" for Layte Beacon. */
    fun permissionSettingsIntent(context: Context): Intent =
        Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /** Called when returning from the permission screen. */
    fun onPermissionMaybeGranted(context: Context) {
        val s = _state.value
        if (s is UpdateState.NeedsPermission && context.packageManager.canRequestPackageInstalls()) {
            install(context, s.info)
        }
    }

    internal fun onInstallResult(status: Int, message: String?) {
        val info = (_state.value as? UpdateState.Installing)?.info
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.UpToDate
            PackageInstaller.STATUS_FAILURE_ABORTED -> info?.let { UpdateState.Available(it) } ?: UpdateState.Idle
            else -> UpdateState.Failed(message ?: "The update wasn't installed", info)
        }
    }

    private fun startInstall(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val callback = PendingIntent.getBroadcast(
                context, sessionId, Intent(context, UpdateInstallReceiver::class.java), flags,
            )
            session.commit(callback.intentSender)
        }
    }
}
