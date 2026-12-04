package com.family.mobilebeacon.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Lets an open message popup close when OK is tapped somewhere else (e.g. on the notification). */
object FlashState {
    private val _dismissed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Fires each time a message is acknowledged. No replay, so a popup opened later isn't closed by an old OK. */
    val dismissed: SharedFlow<Unit> = _dismissed.asSharedFlow()
    internal fun dismiss() { _dismissed.tryEmit(Unit) }
}

/**
 * Gets attention for a flash message from the PC: a short pip and buzz every
 * [REPEAT_MS] until [stop] (OK tapped) or [MAX_MS]. Uses the alarm stream, which
 * Do Not Disturb lets through with its default settings. Main thread only.
 */
class FlashAlerter(context: Context) {
    private val ctx = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var tone: ToneGenerator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var startedAt = 0L

    val isActive: Boolean get() = wakeLock != null

    /** Starts pipping, or restarts the 60 s window if a new message arrives while pipping. */
    fun start() {
        handler.removeCallbacks(pip)
        startedAt = System.currentTimeMillis()
        if (wakeLock == null) {
            wakeLock = ctx.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MobileBeacon:flash")
                .apply { setReferenceCounted(false) }
        }
        wakeLock?.acquire(MAX_MS + 5_000)
        handler.post(pip)
    }

    /** Stops at once: no more pips or buzzes for this message. */
    fun stop() {
        handler.removeCallbacks(pip)
        tone?.runCatching { stopTone(); release() }
        tone = null
        // cancel() stops all of this app's vibration: leave it alone if the phone is also ringing.
        if (RingState.ringingFrom.value == null) vibrator()?.cancel()
        wakeLock?.runCatching { if (isHeld) release() }
        wakeLock = null
    }

    private val pip = object : Runnable {
        override fun run() {
            if (System.currentTimeMillis() - startedAt > MAX_MS) {
                stop()
                return
            }
            beep()
            buzz()
            handler.postDelayed(this, REPEAT_MS)
        }
    }

    private fun beep() {
        try {
            val t = tone ?: ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME).also { tone = it }
            t.startTone(ToneGenerator.TONE_PROP_BEEP2, PIP_MS)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Can't beep: ${e.message}")
        }
    }

    private fun buzz() {
        val v = vibrator() ?: return
        if (!v.hasVibrator()) return
        val effect = VibrationEffect.createOneShot(PIP_MS.toLong(), VibrationEffect.DEFAULT_AMPLITUDE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
    }

    private fun vibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Vibrator::class.java)
        }

    companion object {
        private const val TAG = "FlashAlerter"
        private const val PIP_MS = 300
        private const val REPEAT_MS = 3_000L
        const val MAX_MS = 60_000L
    }
}
