// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import app.plugas.core.screen.Gud
import app.plugas.core.screen.Lz4
import app.plugas.core.screen.ScreenSize
import app.plugas.core.screen.UsbDisplay
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class DisplayTest {
    /** Packs badly but by the rules: looks back for the same four bytes. */
    private fun pack(d: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val seen = HashMap<Int, Int>(); var from = 0; var i = 0
        fun long(n: Int) { var r = n - 15; while (r >= 255) { out.write(255); r -= 255 }; out.write(r) }
        while (i + 12 < d.size) {
            val key = ByteBuffer.wrap(d, i, 4).int; val at = seen.put(key, i)
            if (at == null || i - at > 65535) { i++; continue }
            var n = 4; while (i + n < d.size - 5 && d[at + n] == d[i + n]) n++
            val plain = i - from; out.write((minOf(15, plain) shl 4) or minOf(15, n - 4)); if (plain >= 15) long(plain); out.write(d, from, plain)
            out.write(i - at); out.write((i - at) shr 8); if (n - 4 >= 15) long(n - 4)
            i += n; from = i
        }
        val plain = d.size - from; out.write(minOf(15, plain) shl 4); if (plain >= 15) long(plain); out.write(d, from, plain)
        return out.toByteArray()
    }

    @Test fun unpacks() {
        val r = Random(1)
        repeat(300) { n ->
            val d = ByteArray(1 + r.nextInt(5000)); if (n % 3 == 0) r.nextBytes(d) else for (i in d.indices) d[i] = if (n % 3 == 1) 0 else (i % (1 + n % 40) + r.nextInt(40) / 39).toByte()
            val p = pack(d); val to = ByteArray(5000); assertEquals(d.size, Lz4.unpack(p, p.size, to)); assertArrayEquals(d, to.copyOf(d.size))
            // Too little room is noticed before anything is written outside
            assertEquals(-1, Lz4.unpack(p, p.size, ByteArray(d.size - 1)))
        }
        assertEquals(-1, Lz4.unpack(ByteArray(0), 0, ByteArray(9)))
    }

    @Test fun nonsenseIsRefused() {
        val r = Random(2); val to = ByteArray(4000); val good = pack(ByteArray(3000) { (it / 7 % 50).toByte() })
        repeat(200_000) { n ->
            val p = if (n % 2 == 0) ByteArray(r.nextInt(60)).also { r.nextBytes(it) } else good.copyOf(1 + r.nextInt(good.size)).also { it[r.nextInt(it.size)] = r.nextInt().toByte() }
            assertTrue(Lz4.unpack(p, p.size, to) in -1..to.size)
        }
    }

    private fun setup(request: Int, inward: Boolean = true, length: Int = 4096) = PipeDevice.Setup(if (inward) 0xC1 else 0x41, request, 0, 0, length)

    @Test fun answers() {
        val d = PipeDevice.of(DeviceKind.DISPLAY, ScreenSize(2400, 1080, 60))!!; val none = emptyMap<Int, ByteArray>()
        val about = ByteBuffer.wrap(d.answer(setup(1), none)!!).order(ByteOrder.LITTLE_ENDIAN); assertEquals(30, about.capacity()); assertEquals(0x1D50614D, about.int); assertEquals(1, about.get().toInt())
        val modes = d.answer(setup(0x55), none)!!; assertEquals(0, modes.size % 24); val first = ByteBuffer.wrap(modes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1920, first.getShort(4).toInt()); assertEquals(864, first.getShort(12).toInt()); assertEquals(1 shl 10, first.getInt(20)); assertEquals(0, first.getInt(24 + 20))
        for (r in listOf(1, 0x40, 0x41, 0x50, 0x51, 0x54, 0x55, 0x56, 0)) assertTrue("$r says something", d.answer(setup(r), none)!!.isNotEmpty()); val edid = d.answer(setup(0x56), none)!!; assertEquals(256, edid.size); assertEquals(0, edid.take(128).sum() and 0xFF)
        assertEquals(8, modes.size / 24); assertNull(d.answer(setup(0x60), none)); assertNull(d.answer(setup(9), none)); assertNotNull(d.answer(setup(0x60, false), none))
        assertEquals(0, d.answer(setup(0), none)!![0].toInt()); assertEquals(4, d.answer(setup(0), mapOf(PipeDevice.REFUSED to byteArrayOf(1)))!![0].toInt())
        assertEquals(listOf(864 to 1920, 576 to 1280, 1080 to 1920, 720 to 1280), Gud.sizes(2400, 1080, true).take(4).map { it.width to it.height })
        // A tiny phone, a square one, and nonsense
        assertEquals(ScreenSize(1920, 1080, 60), Gud.sizes(0, 0, false)[0]); assertEquals(ScreenSize(1920, 1080, 60), Gud.sizes(480, 320, false)[0]); assertTrue(Gud.sizes(2000, 2000, false).all { it.height <= 1920 && it.width <= 1920 })
    }

    private fun buffer(x: Int, y: Int, w: Int, h: Int, length: Int = w * h * 2, packed: Int = 0) =
        ByteBuffer.allocate(25).order(ByteOrder.LITTLE_ENDIAN).putInt(x).putInt(y).putInt(w).putInt(h).putInt(length).put(if (packed > 0) 1 else 0).putInt(packed).array()

    private fun state(w: Int, h: Int) = ByteArray(26).also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putShort(4, w.toShort()).putShort(12, h.toShort()) }

    @Test fun howMuchComes() {
        assertEquals(200, Gud.following(0x60, buffer(0, 0, 10, 10))); assertEquals(50, Gud.following(0x60, buffer(0, 0, 10, 10, packed = 50)))
        for (b in listOf(buffer(0, 0, 10, 10, 201), buffer(-1, 0, 10, 10), buffer(0, 0, 0, 10), buffer(0, 0, 10, 10, packed = 201), buffer(0, 0, 1920, 1920), buffer(0, 0, 65536, 65536, 0), ByteArray(24))) assertEquals(-1, Gud.following(0x60, b))
        assertEquals(-1, Gud.following(0x61, ByteArray(25))); assertEquals(0, Gud.following(0x61, state(1, 1))); assertEquals(0, Gud.following(0x62, ByteArray(0)))
    }

    @Test fun putsThePictureTogether() {
        val sent = LinkedBlockingQueue<ByteArray>(); val told = LinkedBlockingQueue<Int>(); val d = UsbDisplay({}, { sent.add(it) }, { told.add(1) })
        fun order(request: Int, data: ByteArray = ByteArray(0)) = d.heard(byteArrayOf(PipeDevice.ORDER, request.toByte()) + data)
        fun bytes(data: ByteArray, cut: Int = 512) { var at = 0; while (at < data.size) { val n = minOf(cut, data.size - at); d.heard(byteArrayOf(0) + data.copyOfRange(at, at + n)); at += n } }
        fun settled() { d.heard(byteArrayOf(0, 1)); while (true) { sent.poll(5, TimeUnit.SECONDS)!!; Thread.sleep(20); if (sent.isEmpty()) return } }
        order(0x61, state(64, 32)); order(0x63, byteArrayOf(1)); order(0x62); order(0x64, byteArrayOf(1))
        val all = ByteArray(64 * 32 * 2) { (it % 251).toByte() }; order(0x60, buffer(0, 0, 64, 32)); bytes(all); settled()
        val f = d.frame!!; assertEquals(64 to 32, f.width to f.height); assertArrayEquals(all, f.dots); assertEquals(1, d.drawn)
        val part = ByteArray(8 * 4 * 2) { 7 }; val p = pack(part); order(0x60, buffer(3, 5, 8, 4, packed = p.size)); bytes(p, 3); settled()
        for (y in 0 until 32) for (x in 0 until 64) { val i = (y * 64 + x) * 2; assertEquals(if (x in 3..10 && y in 5..8) 7 else (i % 251).toByte(), f.dots[i]) }
        // Outside of the picture, broken, cut off by the next one, and bytes that nobody announced: nothing changes, and the next one is right
        val before = f.dots.copyOf(); order(0x60, buffer(60, 5, 8, 4)); bytes(part); order(0x60, buffer(3, 5, 8, 4, packed = 9)); bytes(ByteArray(9) { -1 }); order(0x60, buffer(0, 0, 64, 32)); bytes(ByteArray(100) { 9 })
        order(0x60, buffer(0, 0, 8, 4)); bytes(part); bytes(ByteArray(3000) { 5 }); settled(); assertEquals(3, d.drawn)
        for (i in before.indices) if (i / 2 % 64 >= 8 || i / 2 / 64 >= 4) assertEquals(before[i], f.dots[i]) else assertEquals(7, f.dots[i].toInt())
        // The same size again keeps the picture, another one starts empty; dark and light again; and gone
        order(0x61, state(64, 32)); order(0x62); settled(); assertSame(f, d.frame); order(0x61, state(40, 80)); order(0x62); settled(); assertEquals(40, d.frame!!.width)
        order(0x64, byteArrayOf(0)); settled(); assertNull(d.frame); order(0x64, byteArrayOf(1)); settled(); assertEquals(80, d.frame!!.height); d.heard(byteArrayOf(PipeDevice.ORDER)); settled(); assertNull(d.frame); d.close()
    }

    @Test fun theRequestKeepsThePhone() {
        val r = PlugRequest(setOf(DeviceKind.DISPLAY), panel = ScreenSize(1080, 2400, 60)); assertEquals(r, Wire.decodePlug(Wire.encode(r))); assertNull(Wire.decodePlug(Wire.encode(PlugRequest(setOf(DeviceKind.MOUSE)))).panel)
    }
}
