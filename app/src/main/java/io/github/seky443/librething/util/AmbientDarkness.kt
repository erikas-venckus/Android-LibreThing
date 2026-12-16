package io.github.seky443.librething.util

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/** Whether the surroundings are dark, judged from the light sensor's lux against the user's
 * threshold, with a gap above it so light hovering there doesn't make the answer flicker. */
object AmbientDarkness {
    const val MIN_THRESHOLD_LUX = 1
    const val MAX_THRESHOLD_LUX = 200
    const val DEFAULT_THRESHOLD_LUX = 8

    /** The level it takes to count as lit again after being dark below [thresholdLux]. */
    fun brightAbove(thresholdLux: Int): Int = maxOf(thresholdLux * 3, thresholdLux + 5)

    internal fun isDark(lux: Float, wasDark: Boolean, thresholdLux: Int): Boolean =
        if (wasDark) lux <= brightAbove(thresholdLux) else lux < thresholdLux

    /** Reports each reading of the light sensor on the main thread until the returned function is
     * called. Does nothing on a device without one. */
    fun watchLux(context: Context, onLux: (Float) -> Unit): () -> Unit {
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return {}
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) = onLux(event.values[0])
            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        return { manager.unregisterListener(listener) }
    }

    /** Like [watchLux], but reporting only changes of darkness, starting from "not dark". */
    fun watch(context: Context, thresholdLux: Int, onChange: (Boolean) -> Unit): () -> Unit {
        var dark = false
        return watchLux(context) { lux ->
            val now = isDark(lux, dark, thresholdLux)
            if (now != dark) {
                dark = now
                onChange(now)
            }
        }
    }
}
