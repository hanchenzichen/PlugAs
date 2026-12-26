// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToLong

/** Where the phone is, as far as it knows. What it doesn't know is null and stays empty for the computer. */
class Fix(
    /** Degrees, north and east positive. */
    val latitude: Double,
    val longitude: Double,
    /** Milliseconds since 1970, by the satellites' clock if the phone has it. */
    val time: Long,
    /** Metres above the sea. */
    val altitude: Double? = null,
    /** By how much the sea there lies above the ellipsoid that satellites reckon with, in metres. */
    val geoid: Double? = null,
    /** Metres a second. */
    val speed: Double? = null,
    /** Degrees from north, clockwise. */
    val course: Double? = null,
    /** Metres, for a guess at how good it is. */
    val accuracy: Double? = null,
    val satellites: Int = 0,
)

/** The sentences that receivers for satellite navigation have written on serial ports since the eighties (NMEA 0183). */
object Nmea {
    /** Once a second, the way computers expect it. Without a [fix] the same sentences say that there is none. */
    fun of(fix: Fix?, now: Long): ByteArray {
        val good = fix?.takeIf { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.ROOT).apply { timeInMillis = good?.time ?: now }
        fun two(field: Int, add: Int = 0) = say("%02d", (c.get(field) + add) % 100)
        val clock = two(Calendar.HOUR_OF_DAY) + two(Calendar.MINUTE) + two(Calendar.SECOND) + say(".%02d", c.get(Calendar.MILLISECOND) / 10)
        val day = two(Calendar.DAY_OF_MONTH) + two(Calendar.MONTH, 1) + two(Calendar.YEAR)
        val north = good?.let { place(it.latitude, 2, 'N', 'S') } ?: ","
        val east = good?.let { place(it.longitude, 3, 'E', 'W') } ?: ","
        // How far off it may be is told as a factor. Five metres are what one of 1 stands for.
        val blur = good?.accuracy?.takeIf { it.isFinite() && it > 0 }?.let { say("%.1f", (it / 5).coerceIn(0.5, 99.9)) } ?: if (good != null) "1.0" else "99.9"
        val seen = say("%02d", good?.satellites?.coerceIn(0, 12) ?: 0)
        fun number(v: Double?, form: String) = v?.takeIf { it.isFinite() }?.let { say(form, it) }.orEmpty()
        val height = number(good?.altitude, "%.1f")
        val sea = number(good?.geoid, "%.1f")
        val state = if (good != null) "A" else "V"
        val mode = if (good != null) "A" else "N"
        val dimensions = if (good == null) 1 else if (height.isEmpty()) 2 else 3
        return listOf(
            "GPGGA,$clock,$north,$east,${if (good != null) 1 else 0},$seen,$blur,$height,M,$sea,M,,",
            "GPGSA,A,$dimensions,,,,,,,,,,,,,$blur,$blur,$blur",
            "GPRMC,$clock,$state,$north,$east,${number(good?.speed?.times(KNOTS), "%.2f")},${number(good?.course?.let { ((it % 360) + 360) % 360 }, "%.1f")},$day,,,$mode",
        ).joinToString("") { sentence(it) }.toByteArray(Charsets.US_ASCII)
    }

    /** Degrees and minutes run together, then the side: 4807.03800,N. */
    private fun place(degrees: Double, digits: Int, plus: Char, minus: Char): String {
        // Counted in the smallest step first, so that 59.999999 minutes never become 60.
        val steps = (abs(degrees) * 60 * STEPS).roundToLong()
        val whole = steps / (60 * STEPS)
        val minutes = (steps % (60 * STEPS)).toDouble() / STEPS
        return say("%0${digits}d%08.5f", whole, minutes) + "," + if (degrees < 0) minus else plus
    }

    fun sentence(body: String): String {
        val sum = body.fold(0) { a, c -> a xor c.code }
        return say("$%s*%02X\r\n", body, sum)
    }

    private fun say(form: String, vararg v: Any) = String.format(Locale.ROOT, form, *v)

    private const val KNOTS = 1.943844
    private const val STEPS = 100_000L
}
