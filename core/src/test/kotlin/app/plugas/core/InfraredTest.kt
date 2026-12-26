// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class InfraredTest {
    private fun same(expected: String, f: Flash, times: Int = 1) {
        val e = expected.split(' ').map { it.toInt() }
        assertEquals(e[0], f.hertz)
        val one = e.drop(1); val got = f.pattern.toList().take(one.size)
        assertTrue("$one\n${f.pattern.toList()}", got.size == one.size && one.zip(got).all { (a, b) -> abs(a - b) <= maxOf(4, a / 50) })
        if (times == 1) assertEquals(one.size, f.pattern.size)
    }

    /** What ir-ctl of v4l-utils sends for the same buttons, and for Samsung what Home Assistant does. */
    @Test fun asOthersSendIt() {
        same("36000 2667 889 444 888 444 444 444 444 444 889 889 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 888 444 444 888 444 444 444", IrCode.RC6.flash(0, 0x0C))
        same("36000 2667 889 444 888 444 444 444 444 444 889 889 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 444 888 888 444 444 444 444 888", IrCode.RC6.flash(0, 0x11))
        same("36000 889 889 1778 889 889 889 889 889 889 889 889 889 889 889 889 889 889 1778 889 889 1778 889 889", IrCode.RC5.flash(0, 0x0C))
        same("36000 889 889 1778 889 889 889 889 889 889 1778 889 889 1778 1778 1778 889 889 889 889 1778 889", IrCode.RC5.flash(3, 0x11))
        same("38000 9000 4500 563 563 563 563 563 1688 563 563 563 563 563 563 563 563 563 563 563 1688 563 1688 563 563 563 1688 563 1688 563 1688 563 1688 563 1688 563 563 563 563 563 563 563 1688 563 563 563 563 563 563 563 563 563 1688 563 1688 563 1688 563 563 563 1688 563 1688 563 1688 563 1688 563", IrCode.NEC.flash(4, 8), 2)
        same("38000 9000 4500 563 1688 563 1688 563 1688 563 1688 563 1688 563 1688 563 563 563 1688 563 563 563 563 563 563 563 563 563 563 563 563 563 563 563 563 563 1688 563 563 563 1688 563 1688 563 563 563 563 563 563 563 563 563 563 563 1688 563 563 563 563 563 1688 563 1688 563 1688 563 1688 563", IrCode.NEC_EXTENDED.flash(0x00BF, 0x0D), 2)
        same("40000 2400 600 1200 600 600 600 1200 600 600 600 1200 600 600 600 600 600 1200 600 600 600 600 600 600 600 600", IrCode.SONY.flash(1, 0x15), 3)
        same("38000 4500 4500 560 1690 560 1690 560 1690 560 560 560 560 560 560 560 560 560 560 560 1690 560 1690 560 1690 560 560 560 560 560 560 560 560 560 560 560 560 560 1690 560 560 560 560 560 560 560 560 560 560 560 560 560 1690 560 560 560 1690 560 1690 560 1690 560 1690 560 1690 560 1690 560", IrCode.SAMSUNG.flash(7, 2))
    }

    private fun bits(f: Flash, long: Int): String = f.pattern.drop(2).chunked(2).filter { it.size == 2 }.joinToString("") { if (it[1] > long) "1" else "0" }

    /** The number that many lists give for the power button of a Panasonic set, written with the first bit in front. */
    @Test fun panasonicPower() =
        assertEquals("40040100BCBD", bits(IrCode.PANASONIC.flash(0x802002, 0x3D0), 800).chunked(4).joinToString("") { it.toInt(2).toString(16).uppercase() })

    /** The same for RCA: address F, button 2A, and both turned round. */
    @Test fun rcaPower() = assertEquals("F2A0D5", bits(IrCode.RCA.flash(0xF, 0x54), 1500).chunked(4).joinToString("") { it.toInt(2).toString(16).uppercase() })

    /** A held button and one pressed twice are not the same in these languages. */
    @Test fun pressedAgain() {
        for (c in listOf(IrCode.RC5, IrCode.RC6)) assertFalse(c.flash(0, 12, false).pattern.contentEquals(c.flash(0, 12, true).pattern))
        assertTrue(IrCode.NEC.flash(4, 8, true).pattern.contentEquals(IrCode.NEC.flash(4, 8).pattern))
    }

    @Test fun everyRemote() {
        assertEquals(Remotes.ALL.size, Remotes.ALL.map { it.id }.toSet().size)
        for (r in Remotes.ALL) {
            assertTrue(r.id, r.keys.containsAll(listOf(RemoteKey.POWER, RemoteKey.LOUDER, RemoteKey.QUIETER, RemoteKey.MUTE)))
            for (k in r.keys) r.flash(k)!!.let { f ->
                assertEquals("light at both ends", 1, f.pattern.size % 2); assertTrue(f.pattern.all { it > 0 })
                // Android takes no more than two seconds, and nobody holds the phone still for longer than a moment.
                assertTrue("${r.id} $k ${f.pattern.sum()}", f.pattern.sum() < 200_000)
            }
            assertEquals("no two buttons do the same", r.keys.size, r.keys.map { r.flash(it)!!.pattern.toList() }.toSet().size)
        }
        for (b in Brand.values()) assertTrue("$b", b.remotes.isNotEmpty())
        assertEquals(Remotes.ALL.size, Brand.ANY.remotes.size); assertEquals("SAMSUNG-7-2", Brand.SAMSUNG.remotes[0].id); assertEquals("SAMSUNG-e-c", Brand.SAMSUNG.remotes[1].id)
        for (b in Brand.values()) assertEquals("nobody gets stuck with $b", Remotes.ALL.toSet(), b.remotes.toSet())
        assertTrue(Brand.HISENSE.remotes.take(3).all { "bf00" in it.id }); assertTrue(RemoteKey.HOME in Brand.LG.remotes[0].keys)
    }

    private fun hex(b: ByteArray?) = b?.joinToString("") { "%02x".format(it) }

    @Test fun beacons() {
        val place = Beacon.place("f7826da6-4fa2-4e98-8024-bc5b71e0893e")!!
        assertEquals("0215f7826da64fa24e988024bc5b71e0893e00010102c5", hex(Beacon.Place(place, 1, 0x102).data()))
        assertEquals(place, Beacon.place(" F7826DA64FA24E988024BC5B71E0893E ")); for (bad in listOf("", "f7826da6", "g7826da6-4fa2-4e98-8024-bc5b71e0893e")) assertNull(Beacon.place(bad))
        assertEquals(65535, Beacon.number(" 65535 ")); for (bad in listOf("", "-1", "65536", "x")) assertNull(Beacon.number(bad))
        // The example that the makers of this kind give
        assertEquals("10ee01" + "676f6f676c65" + "07", hex(Beacon.Link("https://www.google.com").data()))
        assertEquals("10ee03" + "61622e6364" + "2f" + "78", hex(Beacon.Link("https://ab.cd/x").data())); assertEquals("10ee0361" + "00" + "62", hex(Beacon.Link("https://a.com/b").data()))
        for (bad in listOf("ftp://a.com", "https://", "https://name.example.org/quite-a-long-way", "https://ä.com")) assertNull(bad, Beacon.Link(bad).data())
        assertNotNull(Beacon.Link("https://12345678901234567").data()); assertNull(Beacon.Link("https://123456789012345678").data())
    }
}
