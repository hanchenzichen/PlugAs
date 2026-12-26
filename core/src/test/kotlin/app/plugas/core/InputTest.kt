// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class InputTest {
    private fun words(r: ByteArray, at: Int) = (r[at].toInt() and 255) or (r[at + 1].toInt() shl 8)

    @Test fun `a pen says where it is, how hard it presses and which end is down`() {
        val r = PenReport.of(100, 40000, 0.5f, true, button = true, leanX = -100, leanY = 30)
        assertEquals(HidDescriptors.PEN_REPORT_LENGTH, r.size)
        assertEquals(1, r[0].toInt()); assertEquals(0x23, r[1].toInt()); assertEquals(100, words(r, 2)); assertEquals(HidDescriptors.PEN_MAX, words(r, 4)); assertEquals(2047, words(r, 6)); assertEquals(-90, r[8].toInt()); assertEquals(30, r[9].toInt())
        assertEquals(1, words(PenReport.of(0, 0, 0f, true), 6)); assertEquals(0, words(PenReport.of(0, 0, 0.7f, false), 6)); assertEquals(1, words(PenReport.of(0, 0, Float.NaN, true), 6))
        assertEquals(0x2C, PenReport.of(0, 0, 1f, true, eraser = true)[1].toInt()); assertEquals(0x28, PenReport.of(0, 0, 0f, false, eraser = true)[1].toInt())
        assertTrue(PenReport.AWAY.drop(1).all { it.toInt() == 0 })
    }

    @Test fun `a leaning pen leans away from where its tip points`() {
        fun lean(tilt: Int, turn: Int) = PenReport.lean(Math.toRadians(tilt.toDouble()).toFloat(), Math.toRadians(turn.toDouble()).toFloat())
        assertEquals(0 to 0, lean(0, 40)); assertEquals(0 to 30, lean(30, 0)); assertEquals(-30 to 0, lean(30, 90)); assertEquals(30 to 0, lean(30, -90)); assertEquals(0 to -30, lean(30, 180))
        val (x, y) = lean(90, 45); assertTrue("$x $y", x in -90..-85 && y in 85..90)
    }

    @Test fun `wheel and knob stay within what their numbers can hold`() {
        val r = WheelState(-2f, 3f, Float.NaN, 0xFFF, 8).report()
        assertEquals(HidDescriptors.WHEEL_REPORT_LENGTH, r.size); assertEquals(-32767, words(r, 0)); assertArrayEquals(byteArrayOf(-1, 0, -1, -113), r.copyOfRange(2, 6))
        assertTrue(WheelState().report().all { it.toInt() == 0 })
        assertArrayEquals(byteArrayOf(3, 1, 0), DialReport.of(true, 0)); assertEquals(-7200, words(DialReport.of(false, -9999), 1)); assertEquals(7201, words(DialReport.of(true, 9999), 1))
    }

    @Test fun `every new device can be let go of`() {
        for (k in listOf(DeviceKind.PEN, DeviceKind.WHEEL, DeviceKind.DIAL)) assertTrue("$k", LetGo.of(k).isNotEmpty())
        assertEquals(listOf(WirelessHid.MOUSE_ID, WirelessHid.CONSUMER_ID), WirelessHid.released(setOf(DeviceKind.DIAL)).map { it.id })
        assertNull(WirelessHid.report(DeviceKind.DIAL, DialReport.of(false, 5)))
    }

    @Test fun `the phone turned like a wheel, over the top and flat on the table`() {
        fun up(deg: Double) = Tilt.steering((-9.8 * sin(Math.toRadians(deg))).toFloat(), (9.8 * cos(Math.toRadians(deg))).toFloat())
        assertEquals(30f, up(30.0)!!, 0.01f); assertEquals(-90f, up(-90.0)!!, 0.01f); assertNull(Tilt.steering(0.3f, 0.2f)); assertNull(Tilt.steering(Float.NaN, 1f))
        val s = Steering(); s.moved(up(10.0)); s.center(); assertEquals(0f, s.angle, 0f)
        for (d in 10..250 step 20) s.moved(up(d.toDouble())); assertEquals(240f, s.angle, 0.1f)
        s.moved(null); assertEquals(240f, s.angle, 0.1f)
        for (d in 250 downTo -260 step 30) s.moved(up(d.toDouble())); assertEquals(-270f, s.angle, 0.1f)
        assertEquals(-1f, s.part(90f), 0f); assertEquals(-0.5f, s.part(540f), 0.001f)
        s.center(); assertEquals(0f, s.part(90f), 0f)
    }

    @Test fun `what the sensors say goes by the phone, what the user means by the picture`() {
        assertEquals(1f to 2f, Tilt.toScreen(0, 1f, 2f)); assertEquals(-2f to 1f, Tilt.toScreen(1, 1f, 2f)); assertEquals(-1f to -2f, Tilt.toScreen(2, 1f, 2f)); assertEquals(2f to -1f, Tilt.toScreen(3, 1f, 2f))
    }

    @Test fun `aiming goes where the back of the phone points`() {
        fun q(axis: Int, deg: Double) = FloatArray(3).also { it[axis] = sin(Math.toRadians(deg / 2)).toFloat() }
        val a = Aiming(); assertEquals(0f to 0f, a.stick(20f, 0)); a.moved(0f, 0f, 0f); assertEquals(0f, a.stick(20f, 0).first, 0f)
        // To the right is clockwise seen from above, and up is with the upper edge towards the user.
        q(1, -10.0).let { a.moved(it[0], it[1], it[2]) }; a.stick(20f, 0).let { assertEquals(0.5f, it.first, 0.01f); assertEquals(0f, it.second, 0.01f) }
        q(0, 10.0).let { a.moved(it[0], it[1], it[2]) }; a.stick(20f, 0).let { assertEquals(0f, it.first, 0.01f); assertEquals(-0.5f, it.second, 0.01f) }
        // The same with the picture turned: the phone's own x is then the picture's up.
        a.stick(20f, 1).let { assertEquals(-0.5f, it.first, 0.01f); assertEquals(0f, it.second, 0.01f) }
        q(1, 170.0).let { a.moved(it[0], it[1], it[2]) }; a.stick(20f, 0).let { assertEquals(-1f, it.first, 0.001f) }
        a.center(); assertEquals(0f, a.stick(20f, 0).first, 0.001f); a.moved(Float.NaN, 0f, 0f); assertEquals(0f, a.stick(20f, 0).first, 0.001f)
        a.forget(); assertEquals(0f to 0f, a.stick(20f, 0))
    }

    @Test fun `a knob counts the short way round and loses nothing between two clicks`() {
        val t = Turning(15f); t.down(350f); assertEquals(20f, t.by(10f), 0.001f); assertEquals(-20f, t.by(350f), 0.001f)
        t.down(0f); assertEquals(0, t.clicks(14f)); assertEquals(1, t.clicks(2f)); assertEquals(0, t.clicks(13f)); assertEquals(1, t.clicks(1f)); assertEquals(-2, t.clicks(-30.5f))
        assertEquals(0f, Turning(1f).by(50f), 0f)
    }

    @Test fun `a receiver writes what every program for maps can read`() {
        val fix = Fix(-33.8567844, 151.2152967, 1_798_257_599_990, 12.34, -5.0, 10.0, 361.0, 10.0, 15)
        val s = String(Nmea.of(fix, 0), Charsets.US_ASCII)
        assertTrue(s, s.startsWith("\$GPGGA,035959.99,3351.40706,S,15112.91780,E,1,12,2.0,12.3,M,-5.0,M,,*")); assertTrue(s, s.contains("\$GPRMC,035959.99,A,3351.40706,S,15112.91780,E,19.44,1.0,261226,,,A*")); assertTrue(s, s.contains("\$GPGSA,A,3,"))
        for (l in s.split("\r\n").dropLast(1)) { val sum = l.substring(1, l.indexOf('*')).fold(0) { a, c -> a xor c.code }; assertEquals(l.substringAfter('*'), "%02X".format(sum)); assertTrue(l.length <= 82) }
    }

    @Test fun `no place is no place, and nothing impossible is made up`() {
        val none = String(Nmea.of(null, 0), Charsets.US_ASCII); assertTrue(none, none.contains("GPGGA,000000.00,,,,,0,00,99.9,,M,,M,,") && none.contains(",V,") && none.contains("GPGSA,A,1,"))
        for (bad in listOf(Fix(Double.NaN, 0.0, 0), Fix(91.0, 0.0, 0), Fix(0.0, 181.0, 0))) assertEquals(none, String(Nmea.of(bad, 0), Charsets.US_ASCII))
        // Just under a whole degree must not become 60 minutes.
        assertTrue(String(Nmea.of(Fix(10.999999999, 0.0, 0), 0)).contains(",1100.00000,N,00000.00000,E,"))
        assertTrue(String(Nmea.of(Fix(1.0, 1.0, 0, speed = Double.NaN, course = Double.POSITIVE_INFINITY, accuracy = 0.0), 0)).contains(",E,,,010170,,,A"))
    }

    /** Every report in the descriptor has one entry in the table, and nothing is longer than Bluetooth allows. */
    @Test fun lowEnergyTable() {
        val all = LowEnergy.services(250); val hid = all.first { it.uuid == LowEnergy.HID }.entries
        for (e in all.flatMap { it.entries }) assertTrue("%04x".format(e.uuid), e.value.size <= LowEnergy.LONGEST)
        val reports = hid.filter { it.uuid == LowEnergy.REPORT }
        assertEquals(listOf(1 to true, 2 to true, 3 to true, 4 to true, 1 to false), reports.map { it.report to it.inward })
        for (r in reports.filter { it.inward }) assertArrayEquals(WirelessHid.answer(r.report), r.value)
        assertTrue(hid.any { it.value.contentEquals(WirelessHid.DESCRIPTOR) })
        assertEquals(100, all.flatMap { it.entries }.first { it.uuid == LowEnergy.BATTERY_LEVEL }.value.single().toInt())
        val long = ByteArray(30) { it.toByte() }; assertEquals(8, LowEnergy.from(long, 22)!!.size); assertEquals(0, LowEnergy.from(long, 30)!!.size); assertNull(LowEnergy.from(long, 31)); assertNull(LowEnergy.from(long, -1))
    }
}
