package com.family.mobilebeacon.service

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** App-wide ringing state, so the ringing screen and notification can follow it. */
object RingState {
    private val _ringingFrom = MutableStateFlow<String?>(null)
    /** Name of the phone that asked us to ring, or null when not ringing. */
    val ringingFrom: StateFlow<String?> = _ringingFrom.asStateFlow()
    internal fun set(value: String?) { _ringingFrom.value = value }
}

/**
 * Makes the phone as findable as possible: alarm sound at max volume (plays even on
 * silent/vibrate), repeating vibration and a blinking flashlight. Auto-stops after
 * [MAX_RING_MS]. All methods must be called on the main thread.
 */
class Ringer(context: Context, private val onStopped: () -> Unit) {
    private val ctx = context.applicationContext
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val camera = ctx.getSystemService(CameraManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null
    private var savedAlarmVolume: Int? = null
    private var torchId: String? = null
    private var torchOn = false
    private var wakeLock: PowerManager.WakeLock? = null

    val isRinging: Boolean get() = RingState.ringingFrom.value != null

    fun start(fromName: String) {
        val label = fromName.ifBlank { "another phone" }
        if (isRinging) {
            // Already ringing: just extend the timeout.
            RingState.set(label)
            scheduleTimeout()
            return
        }
        RingState.set(label)
        acquireWakeLock()
        maxAlarmVolume()
        startSound()
        startVibration()
        startTorch()
        scheduleTimeout()
    }

    fun stop() {
        if (!isRinging) return
        handler.removeCallbacksAndMessages(null)
        player?.runCatching { stop(); release() }
        player = null
        tone?.runCatching { stopTone(); release() }
        tone = null
        vibrator()?.cancel()
        setTorch(false)
        torchId = null
        restoreAlarmVolume()
        wakeLock?.runCatching { if (isHeld) release() }
        wakeLock = null
        RingState.set(null)
        onStopped()
    }

    private fun scheduleTimeout() {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, MAX_RING_MS)
    }

    private val timeout = Runnable { stop() }

    private fun acquireWakeLock() {
        val pm = ctx.getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MobileBeacon:ring").apply {
            acquire(MAX_RING_MS + 5_000)
        }
    }

    private fun maxAlarmVolume() {
        try {
            savedAlarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
            audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        } catch (e: SecurityException) {
            Log.w(TAG, "Can't change alarm volume: ${e.message}")
        }
    }

    private fun restoreAlarmVolume() {
        val saved = savedAlarmVolume ?: return
        savedAlarmVolume = null
        try {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, saved, 0)
        } catch (e: SecurityException) {
            Log.w(TAG, "Can't restore alarm volume: ${e.message}")
        }
    }

    private fun startSound() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        for (uri in candidateSounds()) {
            try {
                player = MediaPlayer().apply {
                    setAudioAttributes(attrs)
                    setDataSource(ctx, uri)
                    isLooping = true
                    setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK)
                    prepare()
                    start()
                }
                return
            } catch (e: Exception) {
                Log.w(TAG, "Can't play $uri: ${e.message}")
                player?.release()
                player = null
            }
        }
        // No usable ringtone on the device: fall back to a generated alarm tone.
        try {
            tone = ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME).also {
                it.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK)
            }
        } catch (e: RuntimeException) {
            Log.e(TAG, "No sound available", e)
        }
    }

    private fun candidateSounds(): List<Uri> = listOfNotNull(
        RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_ALARM),
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
        RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_RINGTONE),
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
    ).distinct()

    private fun vibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Vibrator::class.java)
        }

    private fun startVibration() {
        val v = vibrator() ?: return
        if (!v.hasVibrator()) return
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
    }

    private fun startTorch() {
        torchId = try {
            camera.cameraIdList.firstOrNull { id ->
                camera.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (e: Exception) {
            null
        }
        if (torchId != null) handler.post(blink)
    }

    private val blink = object : Runnable {
        override fun run() {
            if (torchId == null) return
            setTorch(!torchOn)
            handler.postDelayed(this, TORCH_BLINK_MS)
        }
    }

    private fun setTorch(on: Boolean) {
        val id = torchId ?: return
        try {
            camera.setTorchMode(id, on)
            torchOn = on
        } catch (e: Exception) {
            // Camera in use by another app, etc. The sound still plays.
            torchId = if (on) null else torchId
        }
    }

    companion object {
        private const val TAG = "Ringer"
        const val MAX_RING_MS = 60_000L
        private const val TORCH_BLINK_MS = 400L
    }
}
