// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * What moving the phone means. All of it is reckoned along the edges of the screen as the user sees it:
 * x to the right, y up, z out of the glass. [toScreen] turns what the sensors say, which go by the phone itself.
 */
object Tilt {
    /** [quarter] is how far the picture is turned against the phone: 0 to 3, Android's numbers for it. */
    fun toScreen(quarter: Int, x: Float, y: Float): Pair<Float, Float> = when (quarter) {
        1 -> -y to x
        2 -> -x to -y
        3 -> y to -x
        else -> x to y
    }

    /**
     * By how many degrees the phone is turned like a steering wheel, clockwise positive, from what holds it up
     * against gravity. Null while it lies flat, because then nobody can tell.
     */
    fun steering(upX: Float, upY: Float): Float? {
        if (!(hypot(upX, upY) > LYING)) return null
        return Math.toDegrees(atan2(-upX, upY).toDouble()).toFloat()
    }

    private const val LYING = 3f
}

/**
 * Turning the phone like a wheel. Past upside down it goes on in the same direction, as long as it is not
 * put flat on the table meanwhile, and what it was when [center] was called counts as straight ahead.
 */
class Steering {
    private var last: Float? = null
    private var turns = 0f
    private var straight = 0f

    /** Degrees from straight ahead. */
    var angle = 0f
        private set

    fun center() {
        straight = (last ?: 0f) + turns
        angle = 0f
    }

    fun moved(degrees: Float?) {
        val now = degrees ?: return
        val before = last
        if (before != null) {
            if (now - before > 180) turns -= 360
            if (now - before < -180) turns += 360
        }
        last = now
        angle = now + turns - straight
    }

    /** From -1 to 1, with the wheel turned all the way at [full] degrees. */
    fun part(full: Float) = (angle / full).coerceIn(-1f, 1f)
}

/** Aiming with the phone, the way one points a camera. How it was held when [center] was called is the middle. */
class Aiming {
    /** Turned from there to here, as a quaternion with the real part last. */
    private var middle: FloatArray? = null
    private var now: FloatArray? = null

    fun center() {
        middle = now
    }

    /** The first three numbers of Android's rotation vector, which are enough. */
    fun moved(x: Float, y: Float, z: Float) {
        val rest = 1 - x * x - y * y - z * z
        val q = floatArrayOf(x, y, z, if (rest > 0) sqrt(rest) else 0f)
        if (q.any { !it.isFinite() }) return
        now = q
        if (middle == null) middle = q
    }

    fun forget() {
        middle = null
        now = null
    }

    /** To the right and down, each from -1 to 1, which it reaches at [full] degrees. [quarter] as in [Tilt.toScreen]. */
    fun stick(full: Float, quarter: Int): Pair<Float, Float> {
        val m = middle ?: return 0f to 0f
        val q = now ?: return 0f to 0f
        // What was turned since then, seen from the phone as it was held then.
        var x = m[3] * q[0] - m[0] * q[3] - m[1] * q[2] + m[2] * q[1]
        var y = m[3] * q[1] + m[0] * q[2] - m[1] * q[3] - m[2] * q[0]
        val w = m[3] * q[3] + m[0] * q[0] + m[1] * q[1] + m[2] * q[2]
        // The same turn can be written in two ways, and this is the short one.
        if (w < 0) {
            x = -x
            y = -y
        }
        val (across, up) = Tilt.toScreen(quarter, x, y)
        val limit = Math.sin(Math.toRadians(full / 2.0)).toFloat()
        var right = -up / limit
        var down = -across / limit
        val far = hypot(right, down)
        if (far > 1) {
            right /= far
            down /= far
        }
        return right to down
    }
}

/** A knob under a finger that goes round. It clicks at every step, and nothing is lost between two of them. */
class Turning(private val step: Float) {
    private var last: Float? = null
    private var rest = 0f

    fun down(degrees: Float) {
        last = degrees
        rest = 0f
    }

    /** By how many degrees it went on, clockwise positive, the short way round. */
    fun by(degrees: Float): Float {
        val before = last ?: degrees
        last = degrees
        var d = (degrees - before) % 360
        if (d > 180) d -= 360
        if (d < -180) d += 360
        return d
    }

    /** How many clicks that makes. */
    fun clicks(by: Float): Int {
        rest += by
        val n = (rest / step).toInt()
        rest -= n * step
        return n
    }
}
