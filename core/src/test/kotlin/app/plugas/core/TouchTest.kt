// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import app.plugas.core.key.KeyHid
import app.plugas.core.key.KeyNfc
import app.plugas.core.nfc.Apdu
import app.plugas.core.nfc.Gift
import app.plugas.core.nfc.Ndef
import app.plugas.core.nfc.Tag
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Being touched, without the radio. lab/nfc.sh tries it with readers that others wrote. */
class TouchTest {
    private fun hex(s: String) = s.replace(" ", "").let { t -> ByteArray(t.length / 2) { t.substring(2 * it, 2 * it + 2).toInt(16).toByte() } }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test fun commandsInEveryForm() {
        fun parts(s: String) = Apdu.parse(hex(s))?.let { "${it.data.size} ${it.most}" }
        assertEquals("0 0", parts("00B00000"))
        assertEquals("0 256", parts("00B0000000"))
        assertEquals("0 15", parts("00B000000F"))
        assertEquals("2 0", parts("00A4000002E104"))
        assertEquals("2 256", parts("00A4000002E10400"))
        assertEquals("0 65536", parts("00B00000000000"))
        assertEquals("1 0", parts("00A40000000001AA"))
        assertEquals("1 5", parts("00A40000000001AA0005"))
        for (bad in listOf("", "00A400", "00A4000003E104", "00A4000001E1040000", "00B0000000AA", "00A40000000002AA")) assertNull(bad, parts(bad))
    }

    @Test fun aTagStepByStep() {
        val t = Tag(Gift.Link("https://a.b").message())
        assertEquals("6985", hex(t.answer(hex("00B0000002"))))
        assertEquals("6a82", hex(t.answer(hex("00A4000C02E103"))))
        assertEquals("6a82", hex(t.answer(hex("00A4040007F0010203040506"))))
        assertEquals("9000", hex(t.answer(hex("00A4040007D2760000850101 00"))))
        assertEquals("9000", hex(t.answer(hex("00A4000C02E103"))))
        // Read by all, written by nobody
        assertEquals("000f2000f600f60406e104000a00ff9000", hex(t.answer(hex("00B000000F"))))
        assertEquals("9000", hex(t.answer(hex("00A4000C02E104"))))
        assertEquals("00089000", hex(t.answer(hex("00B0000002"))))
        assertFalse(t.read)
        assertEquals("d1010455 04 61 2e 62 9000".replace(" ", ""), hex(t.answer(hex("00B0000200"))))
        assertTrue(t.read)
        assertEquals("6b00", hex(t.answer(hex("00B0FFFF01"))))
        assertEquals("6985", hex(t.answer(hex("00D6000001AA"))))
        // Another name, and it is closed again
        t.answer(hex("00A4040007D2760000850100"))
        assertEquals("6985", hex(t.answer(hex("00B0000002"))))
    }

    @Test fun longRecords() {
        val m = Ndef.message(listOf(Ndef.mime("text/vcard", ByteArray(300)), Ndef.uri("tel:1")))
        assertEquals("820a0000012c", hex(m.copyOf(6)))
        assertEquals("5101025505", hex(m.copyOfRange(m.size - 6, m.size - 1)))
        assertEquals("d101015503", hex(Gift.Link("http://").message()))
    }

    @Test fun whatPeopleType() {
        for ((typed, address) in listOf(
            "example.com" to "https://example.com", " https://example.com/x " to "https://example.com/x", "example.com:8080/a" to "https://example.com:8080/a", "HTTP://a.b" to "HTTP://a.b",
            "mailto:me@example.com" to "mailto:me@example.com", "中文.网址" to "https://中文.网址", "" to null, "hello" to null, "a b.c" to null, "javascript:alert(1)" to null, "file:///etc" to null,
            "intent://x" to null, "https://" to null, "http:" to null, ".com" to null, "x." to null, "a".repeat(3000) + ".b" to null, "me@example.com" to null,
        )) assertEquals(typed, address, Gift.link(typed))
        assertEquals("+60123456789", Gift.phone("+60 12-345 6789"))
        for (bad in listOf("1", "abc", "12;ext=3", "+")) assertNull(bad, Gift.phone(bad))
        assertEquals("me@example.com", Gift.mail(" me@example.com "))
        for (bad in listOf("me", "me@", "@a.b", "me@a", "a b@c.de", "me@a.bc?cc=x@y.zz")) assertNull(bad, Gift.mail(bad))
        assertEquals("AB", Gift.words(" A\r\nB\u0000 "))
    }

    @Test fun aCardHoldsWhatWasWrittenAndNoMore() {
        fun card(g: Gift) = String(g.records().first().body)
        val poor = Gift.Card("me")
        assertEquals("BEGIN:VCARD\r\nVERSION:3.0\r\nN:;me;;;\r\nFN:me\r\nEND:VCARD\r\n", card(poor))
        assertEquals(1, poor.records().size)
        // Nobody starts a line of their own in it.
        assertEquals(6, card(Gift.Card(Gift.words("a\nTEL:666"), work = "x")).trim().lines().size)
        assertEquals("05" + "31".repeat(3), hex(Gift.Card("me", phone = "111", mail = "a@b.cc").records()[1].body))
    }

    private class Reader(answer: (ByteArray, KeyHid.Stop) -> ByteArray) {
        val out = LinkedBlockingQueue<ByteArray>()
        val key = KeyNfc(object : KeyHid.Brain {
            override fun answer(request: ByteArray, stop: KeyHid.Stop) = answer(request, stop)
            override val waiting = true
        }) { out.add(it) }
        fun ask(b: ByteArray): ByteArray {
            key.heard(b)
            return out.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("silence")
        }
        fun choose() = ask(byteArrayOf(0, 0xA4.toByte(), 4, 0, 8) + KeyNfc.NAME + 0)
    }

    @Test fun aKeyInParts() {
        val r = Reader { q, _ -> q.reversedArray() }
        assertEquals("6985", hex(r.ask(hex("8010000001 04 00"))))
        assertEquals("FIDO_2_0", String(r.choose().dropLast(2).toByteArray()))
        val long = ByteArray(700) { it.toByte() }
        assertEquals("9000", hex(r.ask(hex("90100000FA") + long.copyOfRange(0, 250))))
        assertEquals("9000", hex(r.ask(hex("90100000FA") + long.copyOfRange(250, 500))))
        var a = r.ask(hex("80100000C8") + long.copyOfRange(500, 700) + 0)
        var all = ByteArray(0)
        while (a[a.size - 2] == 0x61.toByte()) {
            assertEquals(258, a.size)
            all += a.copyOf(a.size - 2)
            a = r.ask(hex("00C00000") + a.last())
        }
        assertArrayEquals(long.reversedArray(), all + a.copyOf(a.size - 2))
        // In one piece, where the reader can
        a = r.ask(hex("8010000000 02BC") + long + hex("0000"))
        assertArrayEquals(long.reversedArray() + Apdu.OK, a)
        // Without end
        repeat(40) { a = r.ask(hex("90100000FA") + ByteArray(250)) }
        assertTrue(hex(a) == "9000" || hex(a) == "6700")
        r.key.close()
    }

    @Test fun aReaderThatGoesAway() {
        val stopped = LinkedBlockingQueue<Boolean>()
        val r = Reader { _, stop ->
            while (!stop.now) Thread.sleep(5)
            stopped.add(true)
            byteArrayOf(0x2D)
        }
        r.choose()
        assertEquals("029100", hex(r.ask(hex("8010800001 04 00"))))
        assertEquals("029100", hex(r.ask(hex("8011000000"))))
        r.key.gone()
        assertEquals(true, stopped.poll(5, TimeUnit.SECONDS))
        assertEquals("6985", hex(r.ask(hex("8011000000"))))
        // Cancelled by the reader itself
        r.choose()
        r.ask(hex("8010800001 04 00"))
        r.ask(hex("8011110000"))
        stopped.poll(5, TimeUnit.SECONDS)
        Thread.sleep(100)
        assertEquals("2d9000", hex(r.ask(hex("8011000000"))))
        // An answer that comes after the reader has gone is nobody's
        r.key.heard(hex("8010000001 04 00"))
        r.key.gone()
        stopped.poll(5, TimeUnit.SECONDS)
        assertNull(r.out.poll(300, TimeUnit.MILLISECONDS))
        r.key.close()
    }

    @Test fun noise() {
        val r = Reader { q, _ -> q }
        val t = Tag(ByteArray(100))
        val x = Random(4)
        repeat(100_000) {
            val b = ByteArray(x.nextInt(30)).also(x::nextBytes)
            if (it % 2 == 0 && b.size > 2) {
                b[0] = if (it % 4 == 0) 0x80.toByte() else 0
                b[1] = byteArrayOf(0x10, 0x11, 0xA4.toByte(), 0xB0.toByte(), 0xC0.toByte())[x.nextInt(5)]
            }
            if (it % 1000 == 0) r.choose()
            r.key.heard(b)
            assertTrue(t.answer(b).size in 2..300)
        }
        r.key.close()
    }
}
