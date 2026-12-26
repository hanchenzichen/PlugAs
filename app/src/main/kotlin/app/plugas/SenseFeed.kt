// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import app.plugas.core.Senses

/** Lends the phone's sensors for light and for up and down to the computer, between [start] and [stop]. */
class SenseFeed(app: Context, private val changed: () -> Unit) : SensorEventListener {
    private val manager = app.getSystemService(SensorManager::class.java)
    private val lamp: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_LIGHT)
    private val motion: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    val hasLight get() = lamp != null
    val hasMotion get() = motion != null
    val isPossible get() = hasLight || hasMotion

    /** The newest values, for the panel: lux, and the three directions as the computer gets them. */
    var lux: Float? = null
        private set
    var pull: FloatArray? = null
        private set
    private var send: ((ByteArray) -> Unit)? = null
    private var motionAt = 0L

    fun start(to: (ByteArray) -> Unit) {
        stop()
        send = to
        for (s in listOfNotNull(lamp, motion)) manager?.registerListener(this, s, Senses.INTERVAL_MS * 1000)
    }

    fun stop() {
        send = null
        manager?.unregisterListener(this)
        lux = null
        pull = null
    }

    override fun onSensorChanged(e: SensorEvent) {
        val to = send ?: return
        if (e.sensor.type == Sensor.TYPE_LIGHT) {
            lux = e.values[0]
            to(byteArrayOf(0) + Senses.light(e.values[0]))
        } else {
            // Many phones send far more often than they are asked to.
            val now = SystemClock.elapsedRealtime()
            if (now - motionAt < Senses.INTERVAL_MS * 9 / 10) return
            motionAt = now
            pull = FloatArray(3) { -e.values[it] / SensorManager.GRAVITY_EARTH }
            to(byteArrayOf(0) + Senses.motion(e.values[0], e.values[1], e.values[2]))
        }
        changed()
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}
