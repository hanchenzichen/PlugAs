// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin

class SoundTest {
    private fun words(s: String) = SoundCard.Message.parse(("T$s").toByteArray())

    @Test fun messages() {
        assertTrue((words("speaker on") as SoundCard.Message.Speaker).on)
        assertTrue(!(words("microphone off") as SoundCard.Message.Microphone).on)
        assertEquals(1764, (words("level 1764") as SoundCard.Message.Level).samples)
        assertArrayEquals(byteArrayOf(1, 2), (SoundCard.Message.parse(byteArrayOf('S'.code.toByte(), 1, 2)) as SoundCard.Message.Sound).samples)
        for (bad in listOf("", "ready", "level", "level x", "level 99999999999", "speaker on ")) assertNull(bad, words(bad))
        assertNull(SoundCard.Message.parse(ByteArray(0)))
        assertNull(SoundCard.Message.parse(byteArrayOf(0, 1)))
    }

    @Test fun samplesAndBytes() {
        val all = shortArrayOf(0, 1, -1, 255, 256, -256, 32767, -32768)
        assertArrayEquals(all, all.toBytes().toSamples())
        assertArrayEquals(byteArrayOf(0x34, 0x12), shortArrayOf(0x1234).toBytes())
        assertEquals(1, ByteArray(3).toSamples().size)
    }

    @Test fun loudness() {
        assertEquals(0f, ShortArray(0).loudness(), 0f)
        assertEquals(0f, ShortArray(100).loudness(), 0f)
        assertEquals(1f, ShortArray(100) { -32768 }.loudness(), 0.001f)
        assertEquals(2 / 3f, ShortArray(100) { 3277 }.loudness(), 0.001f)
    }

    /** At its own speed nothing changes, however the sound is cut into blocks. */
    @Test fun stretchLeavesAlone() {
        val random = Random(1)
        val sound = ShortArray(20_000) { random.nextInt().toShort() }
        val stretch = Stretch(2)
        val out = ArrayList<Short>()
        var at = 0
        while (at < sound.size) {
            val end = minOf(sound.size, at + 2 * random.nextInt(300))
            stretch.apply(sound.copyOfRange(at, end), 1.0).forEach { out.add(it) }
            at = end
        }
        val late = 2 * 2
        assertTrue("${out.size}", out.size >= sound.size - 6)
        for (i in late until out.size) assertEquals("sample $i", sound[i - late], out[i])
    }

    /** Half a percent off, a tone is still the tone, and has the right length. */
    @Test fun stretchIsClean() {
        for (step in listOf(0.995, 1.0003, 1.005)) {
            val rate = 48000
            val stretch = Stretch(1)
            val out = ArrayList<Short>()
            for (block in 0 until 200) stretch.apply(ShortArray(480) { (20000 * sin(2 * PI * 1000 * (block * 480 + it) / rate)).toInt().toShort() }, step).forEach { out.add(it) }
            assertEquals(96000 / step, out.size.toDouble(), 5.0)
            var worst = 0.0
            for (i in 100 until out.size) worst = maxOf(worst, abs(out[i] - 20000 * sin(2 * PI * 1000 * (i * step - 2) / rate)))
            assertTrue("$step: off by $worst", 20 * log10(worst / 20000) < -60)
        }
    }

    /**
     * An hour with clocks that differ more than real ones, blocks that come in lumps, and now and then
     * a hiccup: what waits stays near its target.
     */
    @Test fun paceHolds() {
        for (off in listOf(-0.0005, 0.0, 0.0005)) {
            val rate = 48000
            val target = 3000
            val pace = Pace(rate, target)
            val random = Random(2)
            var made = target.toDouble()
            var used = 0.0
            var least = Int.MAX_VALUE
            var most = 0
            var last = 1.0
            for (i in 0 until 360_000) {
                // A hundredth of a second passes on the computer.
                made += 480 * (1 + off)
                val late = if (random.nextInt(50) == 0) random.nextInt(1000) else random.nextInt(200)
                val waiting = (made - used).toInt() - late
                last = pace.step(waiting, 480)
                assertTrue(abs(last - 1) <= Pace.LIMIT)
                used += 480 * last
                if (i > 3000) {
                    least = minOf(least, waiting)
                    most = maxOf(most, waiting)
                }
            }
            assertTrue("$off: $least to $most", least > target / 2 && most < target * 3 / 2)
            assertEquals(1 + off, last, 0.0004)
        }
    }

    /** After being far off it comes back within a minute, and doesn't swing. */
    @Test fun paceComesBack() {
        val pace = Pace(48000, 3000)
        var waiting = 6000.0
        var least = waiting
        for (i in 0 until 6000) {
            waiting += 480 - 480 * pace.step(waiting.toInt(), 480)
            least = minOf(least, waiting)
        }
        assertTrue("$waiting, least $least", waiting < 3600 && least > 2000)
    }
}
