package io.github.seky443.librething.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

/** Android's music stream is the only gain stage for the clock's private flat-volume sink. */
internal class ClockVolume(private val context: Context, private val sendPercent: (Int) -> Unit) {
    private val audio = requireNotNull(context.getSystemService(AudioManager::class.java))
    private val stream = AudioManager.STREAM_MUSIC
    private val max get() = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
    private val step get() = audio.getStreamVolume(stream)
    val percent get() = (100.0 * step / max).roundToInt()
    private var reportedStep = -1
    private var started = false

    private val listener = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) == stream)
                publishLocalChange()
        }
    }

    @Synchronized fun start() {
        ContextCompat.registerReceiver(context, listener, IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        started = true
        publishLocalChange()
    }

    @Synchronized fun stop() {
        if (started) context.unregisterReceiver(listener)
        started = false
    }

    @Synchronized private fun publishLocalChange() {
        val current = step
        if (!started || current == reportedStep) return
        reportedStep = current
        SpotifyConnectServiceState.setVolume(current, max)
        sendPercent(percent)
    }

    @Synchronized fun setStep(value: Int) {
        if (!started) return
        setAndroidStep(value.coerceIn(0, max))
        publishLocalChange()
    }

    @Synchronized fun receivePercent(value: Int) {
        if (!started || value !in 0..100) return
        val target = if (value == 0) 0 else (value * max / 100.0).roundToInt().coerceAtLeast(1)
        setAndroidStep(target)
        reportedStep = step
        SpotifyConnectServiceState.setVolume(reportedStep, max)
        // Return the physical detent to all controllers, including for a denied volume change.
        if (percent != value) sendPercent(percent)
    }

    private fun setAndroidStep(target: Int) {
        if (target != step) {
            try {
                audio.setStreamVolume(stream, target, 0)
            } catch (_: SecurityException) {
                // AudioService retains the current level if the route or policy disallows changes.
            }
        }
    }
}
