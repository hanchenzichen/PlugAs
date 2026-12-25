// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessTest {
    private fun mouse(buttons: Int, dx: Int = 0, dy: Int = 0, wheel: Int = 0) =
        checkNotNull(WirelessHid.report(DeviceKind.MOUSE, MouseReport.of(buttons, dx, dy, wheel)))

    private fun drain(box: Outbox) = generateSequence { if (box.size == 0) null else box.take(1) }.toList()

    /** Reads the descriptor the way the other end does, and gives the length of every report in bits. */
    private fun lengths(d: ByteArray): Map<Pair<Int, Int>, Int> {
        val out = HashMap<Pair<Int, Int>, Int>()
        var size = 0
        var count = 0
        var id = 0
        var i = 0
        var depth = 0
        while (i < d.size) {
            val head = d[i].toInt() and 0xFF
            val n = intArrayOf(0, 1, 2, 4)[head and 3]
            val v = (0 until n).sumOf { (d[i + 1 + it].toInt() and 0xFF) shl (8 * it) }
            when (head and 0xFC) {
                0x74 -> size = v
                0x94 -> count = v
                0x84 -> id = v
                0x80, 0x90, 0xB0 -> out.merge((head and 0xFC) to id, size * count, Int::plus)
                0xA0 -> depth++
                0xC0 -> depth--
            }
            i += 1 + n
        }
        assertEquals("every collection is closed", 0, depth)
        return out
    }

    @Test fun theDescriptorFitsWhatIsSent() {
        val input = 0x80
        val all = lengths(WirelessHid.DESCRIPTOR)
        for (r in WirelessHid.released(WirelessHid.kinds)) assertEquals("report ${r.id}", r.data.size * 8, all[input to r.id])
        assertEquals("lights", 8, all[0x90 to WirelessHid.KEYBOARD_ID])
        // Nothing without a number, or the numbers would be read as data.
        assertTrue(all.keys.none { it.second == 0 })
        assertEquals(5, all.size)
    }

    @Test fun reportsLoseTheirCableNumbers() {
        val m = mouse(MouseReport.LEFT, 5, -3)
        assertEquals(WirelessHid.MOUSE_ID, m.id)
        assertArrayEquals(byteArrayOf(1, 5, -3, 0, 0), m.data)
        val volume = checkNotNull(WirelessHid.report(DeviceKind.MOUSE, ConsumerKey.report(ConsumerKey.VOLUME_UP)))
        assertEquals(WirelessHid.CONSUMER_ID, volume.id)
        assertArrayEquals(byteArrayOf(0xE9.toByte(), 0), volume.data)
        val key = KeyboardReport.press(Mod.CTRL, Key.letter('c'))
        for (k in listOf(DeviceKind.KEYBOARD, DeviceKind.SCANNER)) {
            val r = checkNotNull(WirelessHid.report(k, key))
            assertEquals(WirelessHid.KEYBOARD_ID, r.id)
            assertArrayEquals(key, r.data)
        }
        assertNull(WirelessHid.report(DeviceKind.SERIAL, ByteArray(3)))
        assertNull(WirelessHid.report(DeviceKind.MOUSE, ByteArray(0)))
        // It would take the mouse and the gamepad away on Linux and Android.
        assertNull(WirelessHid.report(DeviceKind.TOUCHSCREEN, TouchState.RELEASE))
    }

    @Test fun aBiosGetsOnlyWhatItKnows() {
        assertArrayEquals(byteArrayOf(1, 5, 6), checkNotNull(WirelessHid.simple(mouse(1, 5, 6, 7))).data)
        assertNotNull(WirelessHid.simple(checkNotNull(WirelessHid.report(DeviceKind.KEYBOARD, KeyboardReport.RELEASE))))
        assertNull(WirelessHid.simple(checkNotNull(WirelessHid.report(DeviceKind.GAMEPAD, GamepadState().report()))))
    }

    @Test fun questionsGetAnswers() {
        assertArrayEquals(ByteArray(8), WirelessHid.answer(WirelessHid.KEYBOARD_ID))
        assertNull(WirelessHid.answer(9))
    }

    @Test fun waitingMovementsBecomeOneAndClicksStay() {
        val box = Outbox()
        for (i in 1..10) box.add(mouse(0, 10, -2))
        box.add(mouse(1))
        box.add(mouse(0))
        for (i in 1..20) box.add(mouse(0, 10, 0, 1))
        val sent = drain(box).map { it.data.toList().map(Byte::toInt) }
        assertEquals(listOf(0, 1, 0, 0), sent.map { it[0] })
        // Nothing is lost, and nothing is longer than a report can say.
        assertEquals(300, sent.sumOf { it[1] })
        assertEquals(-20, sent.sumOf { it[2] })
        assertEquals(20, sent.sumOf { it[3] })
    }

    @Test fun keysAreNeverJoined() {
        val box = Outbox()
        val typed = KeyboardReport.sequence(Layouts.US.layout.type("aabb").strokes)
        for (r in typed) box.add(checkNotNull(WirelessHid.report(DeviceKind.KEYBOARD, r)))
        assertEquals(8, box.size)
        assertEquals(typed.map { it.toList() }, drain(box).map { it.data.toList() })
    }

    @Test fun onlyTheLastPlaceOfAStickCounts() {
        val box = Outbox()
        fun stick(buttons: Int, x: Int) = box.add(checkNotNull(WirelessHid.report(DeviceKind.GAMEPAD, GamepadState(buttons = buttons, x = x).report())))
        for (x in 1..9) stick(0, x)
        stick(1, 9)
        stick(0, 9)
        assertEquals(listOf(0, 1, 0), drain(box).map { it.data[0].toInt() })
    }

    @Test fun aFullBoxSaysSo() {
        val box = Outbox()
        val key = checkNotNull(WirelessHid.report(DeviceKind.KEYBOARD, KeyboardReport.RELEASE))
        repeat(Outbox.LIMIT) { assertTrue(box.add(key)) }
        assertFalse(box.add(key))
        box.clear()
        assertTrue(box.add(key))
    }

    @Test fun addressesStayOutOfReports() {
        assertEquals("connect to <bluetooth> failed", Redact.report("connect to 0A:1b:2C:3D:4E:5F failed"))
    }
}
