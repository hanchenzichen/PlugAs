// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.WindowManager
import app.plugas.core.Aiming
import app.plugas.core.Steering
import app.plugas.core.Tilt

/** How the phone is held, for a wheel or for aiming. It listens only between [start] and [stop]. */
class Motion(private val host: Context, private val aim: Boolean, private val moved: () -> Unit) : SensorEventListener {
    private val manager = host.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = (if (aim) listOf(Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR) else listOf(Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER))
        .firstNotNullOfOrNull { manager?.getDefaultSensor(it) }
    val steering = Steering()
    val aiming = Aiming()

    /** Some tablets have none of these. */
    val possible get() = sensor != null
    var on = false
        private set
    private var fresh = false

    fun start() {
        if (on || sensor == null) return
        aiming.forget()
        fresh = true
        on = manager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME) == true
    }

    fun stop() {
        if (on) manager?.unregisterListener(this)
        on = false
    }

    /** The way it is held now is straight ahead. */
    fun center() {
        steering.center()
        aiming.center()
    }

    /** By how many quarters the picture is turned against the phone. */
    @Suppress("DEPRECATION")
    val quarter get() = host.getSystemService(WindowManager::class.java)?.defaultDisplay?.rotation ?: 0

    override fun onSensorChanged(e: SensorEvent) {
        if (!on) return
        if (aim) {
            aiming.moved(e.values[0], e.values[1], e.values[2])
        } else {
            val (x, y) = Tilt.toScreen(quarter, e.values[0], e.values[1])
            steering.moved(Tilt.steering(x, y))
            // However it is held at first, that is not yet a turn.
            if (fresh) steering.center()
        }
        fresh = false
        moved()
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}
