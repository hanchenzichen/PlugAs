// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import org.junit.Assert.*
import org.junit.Test

class SensesTest {
    private fun ByteArray?.hex() = this?.joinToString("") { "%02X".format(it) }
    private fun ask(type: Int, request: Int, value: Int, last: Map<Int, ByteArray> = emptyMap()) = Senses.answer(PipeDevice.Setup(type, request, value, 0, 255), last)

    @Test fun values() {
        assertEquals("01010300000000", Senses.light(0f).hex()); assertEquals("010103" + "D2040000", Senses.light(12.34f).hex())
        assertEquals("a maker's nonsense stays a number", "01010300943577", Senses.light(1e12f).hex()); assertEquals("01010300000000", Senses.light(-5f).hex())
        // Flat on the table with the screen up: a computer expects one g away from the reader.
        assertEquals("020103" + "0000" + "0000" + "18FC", Senses.motion(0f, 0f, 9.80665f).hex())
        assertEquals("0201030080FF7F0000", Senses.motion(1e9f, -1e9f, Float.NaN).hex())
    }

    @Test fun answers() {
        assertEquals(Senses.REPORT_DESCRIPTOR.hex(), ask(0x81, 6, 0x2200).hex()); val about = ask(0x81, 6, 0x2100)!!; assertEquals(9, about.size); assertEquals(Senses.REPORT_DESCRIPTOR.size, (about[7].toInt() and 0xFF) + (about[8].toInt() and 0xFF) * 256)
        assertEquals("newest value", "010103D2040000", ask(0xA1, 1, 0x0101, mapOf(1 to Senses.light(12.34f))).hex()); assertEquals("before the first", 9, ask(0xA1, 1, 0x0102)!!.size)
        assertEquals("0200010101640000000000", ask(0xA1, 1, 0x0302).hex()); assertNotNull(ask(0x21, 9, 0x0301)); assertNotNull(ask(0x21, 0x0A, 0))
        for ((t, r, v) in listOf(Triple(0xA1, 1, 0x0103), Triple(0xA1, 1, 0x0201), Triple(0x81, 6, 0x2300), Triple(0xA1, 3, 0), Triple(0x21, 0x0B, 0))) assertNull(ask(t, r, v))
    }

    /** Adds up the bits of every report, as a computer does. */
    @Test fun descriptorFitsTheReports() {
        val d = Senses.REPORT_DESCRIPTOR; val bits = HashMap<String, Int>(); var size = 0; var count = 0; var id = 0; var depth = 0; var i = 0
        while (i < d.size) { val b = d[i].toInt() and 0xFF; val n = (b and 3).let { if (it == 3) 4 else it }; val v = (0 until n).sumOf { (d[i + 1 + it].toInt() and 0xFF) shl (8 * it) }
            when (b and 0xFC) { 0x74 -> size = v; 0x94 -> count = v; 0x84 -> id = v; 0xA0 -> depth++; 0xC0 -> depth--; 0x80 -> bits.merge("in$id", size * count, Int::plus); 0xB0 -> bits.merge("feature$id", size * count, Int::plus) }; i += 1 + n }
        assertEquals(0, depth); assertEquals(d.size, i)
        assertEquals(mapOf("in1" to 48, "in2" to 64, "feature1" to 80, "feature2" to 80), bits)
        assertEquals(1 + 48 / 8, Senses.light(1f).size); assertEquals(1 + 64 / 8, Senses.motion(1f, 1f, 1f).size); assertEquals(1 + 80 / 8, ask(0xA1, 1, 0x0301)!!.size)
    }
}
