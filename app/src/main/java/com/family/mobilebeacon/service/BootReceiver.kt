package com.family.mobilebeacon.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.family.mobilebeacon.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Turns the beacon back on after a reboot or app update, if it was on before. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (Settings(context).beaconEnabled.first()) {
                    BeaconService.start(context)
                    Log.i(TAG, "Beacon restarted after ${intent.action}")
                }
            } catch (e: Exception) {
                // e.g. ForegroundServiceStartNotAllowedException for non-exempt OEM boot actions
                Log.w(TAG, "Could not restart beacon: ${e.message}")
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "BootReceiver"
    }
}
