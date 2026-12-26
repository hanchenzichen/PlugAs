// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import app.plugas.core.nfc.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class CardTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray?.hex() = this?.joinToString("") { "%02X".format(it) }
    private val said = LinkedBlockingQueue<ByteArray>()
    private val reader = CardReader({}, {}) { if (it.size > 1) said.add(it.copyOfRange(1, it.size)) }
    private fun tell(s: String) = reader.heard(byteArrayOf(0) + hex(s))
    private fun ask(s: String): String? { tell(s); return said.poll(3, TimeUnit.SECONDS).hex() }
    private class Fixed(val answer: (ByteArray) -> ByteArray) : Card { override val atr = CardReader.atr(ByteArray(0)); override fun exchange(command: ByteArray) = answer(command) }

    @Test fun introducesCards() {
        assertEquals("3B80800101", CardReader.atr(ByteArray(0)).hex())
        // The example for a common card from the PC/SC rules.
        assertEquals("3B8F8001804F0CA000000306030001000000006A", SimpleCard.atr(3, 1).hex())
        assertEquals("3B8F8001804F0CA0000003060300030000000068", SimpleCard.atr(3, 3).hex())
        assertEquals(54, CardReader.DESCRIPTOR.size)
    }

    @Test fun switchesCardsOnAndOff() {
        assertEquals("81000000000001020000", ask("65000000000001000000"))
        assertEquals("8000000000000242FE00", ask("62000000000002000000"))
        reader.put(Fixed { it + hex("9000") })
        assertEquals("81000000000003010000", ask("65000000000003000000"))
        assertEquals("not switched on yet", "8000000000000441FE00", ask("6F0500000000040000000 0CA000000".replace(" ", "")))
        assertEquals("800500000000050000003B80800101", ask("62000000000005000000"))
        assertEquals("8007000000000600000000CA0000009000", ask("6F05000000000600000000CA000000"))
        // Another card isn't the one that was switched on.
        reader.put(Fixed { it }); assertEquals("the swap was noticed", "81000000000007020000", ask("65000000000007000000")); assertEquals("81000000000007010000", ask("65000000000007000000"))
        ask("62000000000008000000"); assertEquals("8100000000000901" + "0000", ask("63000000000009000000"))
        assertEquals("a second slot", "81000000000" + "10A420500", ask("6500000000010A000000"))
        assertEquals("unknown", "8100000000000B410000", ask("4200000000000B000000")); reader.close()
    }

    @Test fun joinsPiecesAndForgetsHalves() {
        reader.put(Fixed { it + hex("9000") }); ask("62000000000001000000")
        tell("6F0500000000"); tell("02000000"); tell("00CA"); assertEquals("8007000000000200000000CA0000009000", ask("000000"))
        tell("6F0500000000"); reader.heard(byteArrayOf(0)); assertEquals("switched off by the new start", "81000000000003010000", ask("65000000000003000000"))
        tell("6FFFFFFFFF0003000000"); tell("6FFFFFFF7F0003000000"); assertEquals("81000000000004010000", ask("65000000000004000000")); reader.close()
    }

    @Test fun neverFillsTheLastPacket() {
        for (n in listOf(53, 54, 55, 501, 502, 503, 1014, 2038)) {
            reader.put(Fixed { ByteArray(n) { i -> i.toByte() } }); ask("62000000000001000000")
            tell("6F05000000000200000000B0000000"); var all = said.poll(3, TimeUnit.SECONDS)!!; assertNotEquals(0, all.size % 64)
            if (all[9].toInt() == 1) { tell("6F000000000003001000"); val more = said.poll(3, TimeUnit.SECONDS)!!; assertEquals(2, more[9].toInt()); all = all + more.copyOfRange(10, more.size) }
            assertArrayEquals(ByteArray(n) { it.toByte() }, all.copyOfRange(10, all.size))
        }
        reader.close()
    }

    @Test fun cardsThatLeave() {
        reader.put(Fixed { throw IOException("gone") }); ask("62000000000001000000")
        assertEquals("8000000000000241FE00", ask("6F05000000000200000000CA000000")); assertEquals("81000000000003010000", ask("65000000000003000000"))
        reader.put(null); assertEquals("81000000000004020000", ask("65000000000004000000")); assertEquals(0, reader.answered); reader.close()
    }

    @Test fun keepsBankCardsToThemselves() {
        for (s in listOf("00A404000E325041592E5359532E4444463031 00", "00A4040007A000000003101000", "00A4040005A000000004", "00A4040203A00000", "0CA4040007A0000003330101", "01A4040007A000000333010100", "00A404000000 07A0000000041010 0000", "00A4040001A0")) assertTrue(s, BankCards.isAskedFor(hex(s)))
        for (s in listOf("00A4040007D276000085010100", "00A4040008A000000647 2F000100", "00A4000002 3F00", "00A4040000", "00B0000000", "00", "", "00A4040010A000000077010800070000FE00000100")) assertFalse(s, BankCards.isAskedFor(hex(s)))
        var heard = 0; reader.put(Fixed { heard++; hex("9000") }); ask("62000000000001000000")
        assertEquals("800200000000020000006A82", ask("6F0C000000000200000000A4040007A0000000031010")); assertEquals(0, heard); assertTrue(reader.refused); reader.close()
    }

    @Test fun simpleCards() {
        val pages = ByteArray(64) { it.toByte() }
        val c = SimpleCard(SimpleCard.atr(3, 3), hex("04010203"), null) { p -> if (p < 16) ByteArray(16) { pages[(p * 4 + it) % 64] } else hex("00") }
        fun ask(s: String) = c.exchange(hex(s)).hex()
        assertEquals("040102039000", ask("FFCA000000")); assertEquals("6C04", ask("FFCA000002")); assertEquals("0401020300006282", ask("FFCA000006")); assertEquals("6A81", ask("FFCA010000"))
        assertEquals("101112139000", ask("FFB0000404")); assertEquals("6A82", ask("FFB0004010")); assertEquals("6A82", ask("FFB0010010")); assertEquals("6A81", ask("FFD6000404AABBCCDD")); assertEquals("6E00", ask("00B0000000")); assertEquals("6E00", ask("FF"))
        assertEquals("a card that is a number", "6A81", SimpleCard(ByteArray(0), hex("01"), null, null).exchange(hex("FFB0000010")).hex())
    }
}
