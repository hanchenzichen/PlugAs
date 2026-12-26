// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import app.plugas.core.key.Cbor
import app.plugas.core.key.Ctap
import app.plugas.core.key.KeyHid
import app.plugas.core.key.KeyOwner
import app.plugas.core.key.Nod
import app.plugas.core.key.Passkey
import app.plugas.core.key.Said
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Random
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The security key without USB and without Android. lab/KeyLab.kt tries it against real programs. */
class KeyTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    @Test fun cborAsInTheStandard() {
        // From the examples of RFC 8949.
        for ((v, h) in listOf<Pair<Any, String>>(
            0 to "00", 23 to "17", 24 to "1818", 1000 to "1903e8", 1000000 to "1a000f4240", 1000000000000L to "1b000000e8d4a51000",
            -1 to "20", -1000 to "3903e7", false to "f4", true to "f5", hex("01020304") to "4401020304", "IETF" to "6449455446", "\u6c34" to "63e6b0b4",
            listOf(1, listOf(2, 3), listOf(4, 5)) to "8301820203820405", mapOf("a" to 1, "b" to listOf(2, 3)) to "a26161016162820203",
        )) {
            assertArrayEquals(h, hex(h), Cbor.encode(v))
            assertArrayEquals(h, hex(h), Cbor.encode(Cbor.decode(hex(h))))
        }
        // Whatever order they are given in: numbers first, short before long.
        assertArrayEquals(Cbor.encode(mapOf(1 to 0, 3 to 0, -1 to 0, "id" to 0, "type" to 0)), Cbor.encode(mapOf("type" to 0, -1 to 0, "id" to 0, 3 to 0, 1 to 0)))
    }

    @Test fun cborRefusesNonsense() {
        for (h in listOf("", "18", "0000", "1c", "5f4101ff", "9fff", "bfff", "ff", "c000", "f6", "f97e00", "4401", "61ff", "a201000100", "a1f500", "9a000f4240", "5b7fffffffffffffff", "5bffffffffffffffff", "81".repeat(8) + "00")) {
            try {
                fail("$h: ${Cbor.decode(hex(h))}")
            } catch (_: Cbor.Bad) {
            }
        }
        val r = Random(1)
        repeat(200_000) {
            try {
                Cbor.decode(ByteArray(r.nextInt(40)).also(r::nextBytes))
            } catch (_: Cbor.Bad) {
            }
        }
    }

    /** Someone who always says the same. */
    private class Owner(var says: Said<Unit> = Said.Yes(Unit)) : KeyOwner {
        override var ready = true
        val keys = LinkedHashMap<Passkey, KeyPair>()
        val asked = ArrayList<String>()
        override fun find(site: String) = keys.keys.filter { it.site == site }
        override fun nod(site: String, why: Nod, stop: KeyHid.Stop) = says.also { asked.add("$why $site") }
        override fun make(key: Passkey, stop: KeyHid.Stop, sign: (ECPublicKey) -> ByteArray) = says.map {
            asked.add("make ${key.site} ${key.userName}")
            val pair = KeyPairGenerator.getInstance("EC").run {
                initialize(ECGenParameterSpec("secp256r1"))
                generateKeyPair()
            }
            sign(pair, sign(pair.public as ECPublicKey)).also { keys[key] = pair }
        }.also { if (says !is Said.Yes) asked.add("no") }
        override fun use(site: String, keys: List<Passkey>, data: ByteArray, stop: KeyHid.Stop) = says.map {
            asked.add("use $site ${keys.size}")
            keys.last() to sign(this.keys.getValue(keys.last()), data)
        }
        private fun sign(pair: KeyPair, data: ByteArray) = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(data)
            sign()
        }
    }

    private val hash = ByteArray(32) { it.toByte() }
    private val es = listOf(mapOf("type" to "public-key", "alg" to -7))
    private fun Ctap.ask(command: Int, body: Map<*, *>?): Pair<Int, Map<*, *>?> {
        val a = answer(byteArrayOf(command.toByte()) + (if (body == null) ByteArray(0) else Cbor.encode(body)), KeyHid.Stop())
        return a[0].toInt() to if (a.size > 1) Cbor.decode(a.copyOfRange(1, a.size)) as Map<*, *> else null
    }
    private fun making(site: String, name: String = "me", vararg more: Pair<Int, Any>) =
        mapOf<Any, Any>(1 to hash, 2 to mapOf("id" to site, "name" to "Your bank"), 3 to mapOf("id" to name.toByteArray(), "name" to name), 4 to es) + more
    private fun flags(a: Map<*, *>?) = (a!![2L] as ByteArray)[32].toInt()
    private fun id(a: Map<*, *>?) = (a!![2L] as ByteArray).copyOfRange(55, 55 + Ctap.ID)

    @Test fun signsInWithTheFingerOnly() {
        val owner = Owner()
        val c = Ctap(owner)
        val (code, made) = c.ask(Ctap.MAKE, making("example.com", "me", 7 to mapOf("rk" to true)))
        assertEquals(Ctap.OK, code)
        assertEquals(0x45, flags(made))
        // The user reads the address and never what the website calls itself.
        assertEquals(listOf("make example.com me"), owner.asked)
        val allow = listOf(mapOf("type" to "public-key", "id" to id(made)))
        val (_, got) = c.ask(Ctap.GET, mapOf(1 to "example.com", 2 to hash))
        assertEquals(0x05, flags(got))
        val check = Signature.getInstance("SHA256withECDSA")
        fun proves(a: Map<*, *>?): Boolean {
            check.initVerify(owner.keys.values.first().public)
            check.update(a!![2L] as ByteArray)
            check.update(hash)
            return check.verify(a[3L] as ByteArray)
        }
        assertTrue(proves(got))
        assertArrayEquals("me".toByteArray(), (got!![4L] as Map<*, *>)["id"] as ByteArray)
        // Quietly: it is there, but that signs nobody in, and nobody was asked.
        owner.asked.clear()
        val (_, silent) = c.ask(Ctap.GET, mapOf(1 to "example.com", 2 to hash, 3 to allow, 5 to mapOf("up" to false)))
        assertEquals(0, flags(silent))
        assertFalse(proves(silent))
        assertNull(silent!![4L])
        assertEquals(emptyList<String>(), owner.asked)
        // Nobody finds out from the outside which sites are kept without knowing the key's name.
        assertEquals(Ctap.DENIED, c.ask(Ctap.GET, mapOf(1 to "example.com", 2 to hash, 5 to mapOf("up" to false))).first)
        // The same key is nothing to another site.
        assertEquals(Ctap.NOTHING, c.ask(Ctap.GET, mapOf(1 to "examp1e.com", 2 to hash, 3 to allow)).first)
    }

    @Test fun onlyWhatAsksToBeFoundIsFound() {
        val c = Ctap(Owner())
        val (_, made) = c.ask(Ctap.MAKE, making("example.com"))
        assertEquals(Ctap.NOTHING, c.ask(Ctap.GET, mapOf(1 to "example.com", 2 to hash)).first)
        val (code, got) = c.ask(Ctap.GET, mapOf(1 to "example.com", 2 to hash, 3 to listOf(mapOf("type" to "public-key", "id" to id(made)))))
        assertEquals(Ctap.OK, code)
        assertNull(got!![4L])
    }

    @Test fun refusals() {
        val owner = Owner()
        val c = Ctap(owner)
        val (_, made) = c.ask(Ctap.MAKE, making("example.com"))
        val known = listOf(mapOf("type" to "public-key", "id" to id(made)))
        assertEquals(Ctap.EXCLUDED, c.ask(Ctap.MAKE, making("example.com", "me", 5 to known)).first)
        assertEquals("ALREADY example.com", owner.asked.last())
        for ((says, code) in listOf(Said.No to Ctap.DENIED, Said.Late to Ctap.TIMEOUT, Said.Gone to Ctap.CANCELLED, Said.Full to Ctap.FULL, Said.Broken to Ctap.OTHER)) {
            owner.says = says
            assertEquals(code, c.ask(Ctap.MAKE, making("example.org")).first)
            assertEquals(code, c.ask(Ctap.GET, mapOf(1 to "example.com", 2 to hash, 3 to known)).first)
        }
        assertEquals(1, owner.keys.size)
        owner.says = Said.Yes(Unit)
        owner.asked.clear()
        for ((code, command, body) in listOf(
            Triple(Ctap.DENIED, Ctap.RESET, null), Triple(Ctap.NOT_ALLOWED, Ctap.NEXT, null), Triple(Ctap.BAD_COMMAND, 0x06, null), Triple(Ctap.BAD_COMMAND, 0x0A, null), Triple(Ctap.BAD_CBOR, Ctap.MAKE, null),
            Triple(Ctap.MISSING, Ctap.MAKE, mapOf(1 to hash)), Triple(Ctap.BAD_LENGTH, Ctap.GET, mapOf(1 to "a.b", 2 to ByteArray(31))),
            Triple(Ctap.BAD_TYPE, Ctap.GET, mapOf(1 to 5, 2 to hash)), Triple(Ctap.BAD_PARAMETER, Ctap.GET, mapOf(1 to "", 2 to hash)),
            Triple(Ctap.BAD_PARAMETER, Ctap.GET, mapOf(1 to "\u0430pple.com", 2 to hash)), Triple(Ctap.BAD_PARAMETER, Ctap.GET, mapOf(1 to "a b.com", 2 to hash)),
            Triple(Ctap.BAD_ALGORITHM, Ctap.MAKE, making("a.b", "me", 4 to listOf(mapOf("type" to "public-key", "alg" to -8)))),
            Triple(Ctap.BAD_OPTION, Ctap.MAKE, making("a.b", "me", 7 to mapOf("up" to false))), Triple(Ctap.BAD_TYPE, Ctap.MAKE, making("a.b", "me", 7 to mapOf("rk" to 1))),
            Triple(Ctap.STRANGE_OPTION, Ctap.GET, mapOf(1 to "a.b", 2 to hash, 5 to mapOf("rk" to true))), Triple(Ctap.BAD_PIN, Ctap.MAKE, making("a.b", "me", 8 to ByteArray(16), 9 to 1)),
        )) assertEquals("$command $body", code, c.ask(command, body).first)
        assertEquals(emptyList<String>(), owner.asked)
        owner.ready = false
        assertEquals(Ctap.DENIED, c.ask(Ctap.MAKE, making("a.b")).first)
        assertEquals(Ctap.DENIED, c.ask(Ctap.GET, mapOf(1 to "example.com", 2 to hash, 3 to known)).first)
        assertEquals(false, (c.ask(Ctap.INFO, null).second!![4L] as Map<*, *>)["uv"])
    }

    @Test fun aBrowsersBlinkLeavesNothing() {
        val owner = Owner()
        assertEquals(Ctap.OK, Ctap(owner).ask(Ctap.MAKE, making("make.me.blink", "dummy")).first)
        assertEquals(Ctap.NO_PIN, Ctap(owner).ask(Ctap.MAKE, making("a.b", "me", 8 to ByteArray(0), 9 to 1)).first)
        assertEquals(listOf("SELECT ", "SELECT a.b"), owner.asked)
        assertEquals(0, owner.keys.size)
    }

    @Test fun namesCannotCheatTheEye() {
        assertEquals("evil moc.elgoog", Ctap.plain("evil \u202emoc.elgoog\u0000\n"))
        assertEquals(64, Ctap.plain("x".repeat(5000)).length)
        assertEquals("小明 😀", Ctap.plain("  小明\u200b 😀\ud83d "))
    }

    @Test fun nonsenseIsAnsweredAndAsksNobodyForAFinger() {
        val owner = Owner()
        val c = Ctap(owner)
        val r = Random(2)
        val good = Cbor.encode(making("example.com", "me", 5 to listOf(mapOf("type" to "public-key", "id" to ByteArray(32))), 7 to mapOf("rk" to true)))
        repeat(100_000) {
            val b = byteArrayOf(r.nextInt(12).toByte()) + if (it % 2 == 0) ByteArray(r.nextInt(30)).also(r::nextBytes)
            else good.copyOf(if (it % 4 == 1) good.size else r.nextInt(good.size)).also { g -> if (g.isNotEmpty()) g[r.nextInt(minOf(g.size, 30))] = r.nextInt().toByte() }
            if (it % 2 == 1) b[0] = 1
            owner.says = Said.No
            assertTrue(c.answer(b, KeyHid.Stop()).isNotEmpty())
        }
        assertEquals(0, owner.keys.size)
    }

    // On the wire

    private class Wire(answer: (ByteArray, KeyHid.Stop) -> ByteArray) {
        val out = LinkedBlockingQueue<ByteArray>()
        val hid = KeyHid(object : KeyHid.Brain {
            override fun answer(request: ByteArray, stop: KeyHid.Stop) = answer(request, stop)
            override val waiting = true
        }) { out.add(it) }
        fun say(channel: Int, command: Int, data: ByteArray, size: Int = data.size) {
            hid.heard((KeyHid.bytes(channel) + byteArrayOf((command or 0x80).toByte(), (size shr 8).toByte(), size.toByte()) + data.copyOf(minOf(data.size, 57))).copyOf(64))
            var at = 57
            var n = 0
            while (at < data.size) {
                hid.heard((KeyHid.bytes(channel) + byteArrayOf(n++.toByte()) + data.copyOfRange(at, minOf(at + 59, data.size))).copyOf(64))
                at += 59
            }
        }
        /** The next message that is no sign of life: channel, command, data. */
        fun hear(alive: Boolean = false): Triple<Int, Int, ByteArray> {
            while (true) {
                val p = out.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("silence")
                val size = (p[5].toInt() and 0xFF shl 8) or (p[6].toInt() and 0xFF)
                var data = p.copyOfRange(7, 64)
                while (data.size < size) data += out.poll(5, TimeUnit.SECONDS)!!.copyOfRange(5, 64)
                val command = p[4].toInt() and 0x7F
                if (command != KeyHid.KEEPALIVE || alive) return Triple(KeyHid.int(p, 0), command, data.copyOf(size))
            }
        }
        fun open(): Int {
            say(KeyHid.ALL, KeyHid.INIT, ByteArray(8) { 7 })
            return KeyHid.int(hear().third, 8)
        }
        fun error(code: Int) = hear().let { assertEquals("${it.second}", KeyHid.ERROR, it.second); assertEquals(code, it.third[0].toInt()) }
    }

    @Test fun longMessagesBothWays() {
        val w = Wire { r, _ -> r.reversedArray() }
        val c = w.open()
        for (n in listOf(1, 57, 58, 116, 117, 1000, KeyHid.MOST)) {
            val d = ByteArray(n) { (it * 7).toByte() }
            w.say(c, KeyHid.PING, d)
            assertArrayEquals(d, w.hear().third)
            w.say(c, KeyHid.CBOR, d)
            assertArrayEquals(d.reversedArray(), w.hear().third)
        }
        w.hid.close()
    }

    @Test fun aSignOfLifeWhileTheUserThinks() {
        val w = Wire { _, _ -> Thread.sleep(550); byteArrayOf(1) }
        w.say(w.open(), KeyHid.CBOR, byteArrayOf(4))
        repeat(4) { assertArrayEquals(byteArrayOf(2), w.hear(alive = true).also { h -> assertEquals(KeyHid.KEEPALIVE, h.second) }.third) }
        assertArrayEquals(byteArrayOf(1), w.hear().third)
        Thread.sleep(250)
        assertNull(w.out.poll())
        w.hid.close()
    }

    @Test fun oneAtATime() {
        val w = Wire { _, stop -> while (!stop.now) Thread.sleep(5); byteArrayOf(0x2D) }
        val a = w.open()
        val b = w.open()
        assertTrue(a != b)
        w.say(a, KeyHid.CBOR, byteArrayOf(4))
        w.say(b, KeyHid.CBOR, byteArrayOf(4))
        w.error(KeyHid.BUSY)
        // Somebody else can't stop it.
        w.say(b, KeyHid.CANCEL, ByteArray(0))
        Thread.sleep(150)
        w.say(a, KeyHid.CANCEL, ByteArray(0))
        assertEquals(Triple(a, KeyHid.CBOR, 0x2D.toByte()), w.hear().let { Triple(it.first, it.second, it.third[0]) })
        // Started anew on the same channel: the old answer never comes.
        w.say(a, KeyHid.CBOR, byteArrayOf(4))
        w.say(a, KeyHid.INIT, ByteArray(8))
        assertEquals(KeyHid.INIT, w.hear().second)
        w.say(a, KeyHid.PING, byteArrayOf(5))
        assertEquals(KeyHid.PING, w.hear().second)
        // Pulled out
        w.say(a, KeyHid.CBOR, byteArrayOf(4))
        w.hid.reset()
        w.say(a, KeyHid.PING, byteArrayOf(5))
        w.error(KeyHid.BAD_CHANNEL)
        w.hid.close()
    }

    @Test fun noiseOnTheWire() {
        val w = Wire { r, _ -> r }
        val c = w.open()
        val r = Random(3)
        repeat(300_000) {
            val p = ByteArray(if (it % 50 == 0) r.nextInt(80) else 64).also(r::nextBytes)
            if (it % 3 == 0 && p.size == 64) System.arraycopy(KeyHid.bytes(if (it % 2 == 0) c else KeyHid.ALL), 0, p, 0, 4)
            w.hid.heard(p)
            if (it % 1000 == 0) w.out.clear()
        }
        Thread.sleep(700)
        w.out.clear()
        val n = w.open()
        w.say(n, KeyHid.PING, byteArrayOf(9))
        while (true) w.hear().let { if (it.first == n && it.second == KeyHid.PING) return w.hid.close() }
    }
}
