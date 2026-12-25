// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebcamTest {
    /** A picture in which every dot has a value of its own, stored with gaps at the end of each row. */
    private class Shot(val w: Int, val h: Int, pixelStride: Int) {
        val y = Frames.Layer(ByteArray((w + 3) * h) { i -> luma(i % (w + 3), i / (w + 3)) }, w + 3, 1)
        val u = chroma(pixelStride, 0)
        val v = chroma(pixelStride, 64)

        fun luma(x: Int, y: Int) = (x * 7 + y * 31).toByte()
        fun tint(x: Int, y: Int, plus: Int) = (x * 5 + y * 13 + plus).toByte()
        private fun chroma(step: Int, plus: Int): Frames.Layer {
            val row = w / 2 * step + 5
            return Frames.Layer(ByteArray(row * h / 2) { i -> tint(i % row / step, i / row, plus) }, row, step)
        }

        fun nv21(turn: Int, outW: Int, outH: Int) = ByteArray(outW * outH * 3 / 2).also { Frames.nv21(y, u, v, w, h, turn, outW, outH, it) }
    }

    @Test fun aPictureThatFitsIsCopied() {
        for (step in 1..2) {
            val s = Shot(32, 18, step)
            val out = s.nv21(0, 32, 18)
            for (y in 0 until 18) for (x in 0 until 32) assertEquals(s.luma(x, y), out[y * 32 + x])
            for (y in 0 until 9) for (x in 0 until 16) {
                assertEquals(s.tint(x, y, 64), out[32 * 18 + y * 32 + x * 2])
                assertEquals(s.tint(x, y, 0), out[32 * 18 + y * 32 + x * 2 + 1])
            }
        }
    }

    @Test fun upsideDownIsTurnedRound() {
        val s = Shot(32, 18, 2)
        val out = s.nv21(180, 32, 18)
        for (y in 0 until 18) for (x in 0 until 32) assertEquals(s.luma(31 - x, 17 - y), out[y * 32 + x])
        for (y in 0 until 9) for (x in 0 until 16) assertEquals(s.tint(15 - x, 8 - y, 64), out[32 * 18 + y * 32 + x * 2])
    }

    @Test fun aStandingPictureIsWholeBetweenBlackBars() {
        // 32 x 16 turned is 16 x 32, which fits as 8 x 16 into the middle of 32 x 16.
        val s = Shot(32, 16, 2)
        for (turn in listOf(90, 270)) {
            val out = s.nv21(turn, 32, 16)
            for (y in 0 until 16) for (x in 0 until 32) if (x < 12 || x >= 20) assertEquals("$x $y", 0, out[y * 32 + x].toInt())
            // Its first dot, top left. Turned clockwise, the lowest row of the camera becomes the left edge.
            val first = if (turn == 90) s.luma(1, 14) else s.luma(30, 1)
            assertEquals(first, out[12])
            assertEquals(128.toByte(), out[32 * 16])
        }
        val a = s.nv21(90, 32, 16)
        val b = s.nv21(270, 32, 16)
        assertTrue(!a.contentEquals(b))
    }

    @Test fun turningAndTurningBackGivesTheSame() {
        val s = Shot(16, 32, 1)
        val once = s.nv21(90, 32, 16)
        val y = Frames.Layer(once, 32, 1)
        val v = Frames.Layer(once.copyOfRange(512, 768), 32, 2)
        val u = Frames.Layer(once.copyOfRange(513, 768) + 0, 32, 2)
        val back = ByteArray(768).also { Frames.nv21(y, u, v, 32, 16, 270, 16, 32, it) }
        assertArrayEquals(s.nv21(0, 16, 32), back)
    }

    @Test fun otherSizesFillThePictureWithoutLeavingIt() {
        for ((w, h) in listOf(640 to 480, 1440 to 1080, 1280 to 720, 1920 to 1080, 176 to 144)) for (turn in listOf(0, 90, 180, 270)) {
            val s = Shot(w, h, 2)
            for (size in Webcam.SIZES) s.nv21(turn, size.width, size.height)
        }
    }

    @Test fun whatTheComputerWantsIsUnderstood() {
        assertEquals(PictureSize(1280, 720, 30), PictureSize.parse("1280 720 30"))
        assertEquals(PictureSize(1920, 1080, 30), PictureSize.parse(PictureSize(1920, 1080, 30).toString()))
        assertNull(PictureSize.parse(""))
        assertNull(PictureSize.parse("1280 720"))
    }

    @Test fun aPictureFitsIntoOneMessage() {
        for (s in Webcam.SIZES) assertTrue(Webcam.limit(s) in 100_000..Wire.MAX_FRAME / 2)
    }
}
