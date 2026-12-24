// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** A few fixed samples. lab/scan-pictures.py draws thousands more, with other people's encoders. */
class ScanTest {
    private class Grey(val size: Int, val stride: Int, val luma: ByteArray)

    /** Draws a pattern (true is dark) turned by [degrees], with rows that are longer than the picture. */
    private fun draw(columns: Int, rows: Int, scale: Double, degrees: Int, dark: (Int, Int) -> Boolean): Grey {
        val size = (maxOf(columns, rows) * scale * 1.5).toInt() + 40
        val stride = size + 13
        val c = cos(Math.toRadians(degrees.toDouble()))
        val s = sin(Math.toRadians(degrees.toDouble()))
        val luma = ByteArray(stride * size)
        for (y in 0 until size) for (x in 0 until size) {
            val dx = (x - size / 2.0) / scale
            val dy = (y - size / 2.0) / scale
            val u = floor(dx * c + dy * s + columns / 2.0).toInt()
            val v = floor(dy * c - dx * s + rows / 2.0).toInt()
            luma[y * stride + x] = if (u in 0 until columns && v in 0 until rows && dark(u, v)) 30 else 200.toByte()
        }
        return Grey(size, stride, luma)
    }

    private fun read(g: Grey) = CodeReader.read(g.luma, g.size, g.size, g.stride)

    /** Each row of the code is a hexadecimal number behind a leading one. */
    private fun qr(rows: String) = rows.split("|").map { r ->
        r.toLong(16).toString(2).substring(1).map { it == '1' }
    }

    @Test fun qrCodesAreReadAtEveryAngle() {
        for ((text, rows) in SAMPLES) {
            val m = qr(rows)
            for (angle in 0 until 360 step 15) for (scale in listOf(3.0, 4.6)) {
                val got = read(draw(m.size, m.size, scale, angle) { x, y -> m[y][x] })
                assertEquals("$angle degrees, $scale", Scanned(CodeType.QR, text), got)
            }
            // Seen in a mirror.
            assertEquals(text, read(draw(m.size, m.size, 4.0, 0) { x, y -> m[x][y] })?.text)
        }
    }

    @Test fun aDamagedQrCodeIsRepairedOrRefusedButNeverMisread() {
        val (text, rows) = SAMPLES[0]
        val random = Random(5)
        var read = 0
        for (round in 0 until 300) {
            val m = qr(rows).map { it.toMutableList() }
            repeat(round / 5) { m[random.nextInt(m.size)][random.nextInt(m.size)] = random.nextBoolean() }
            val got = read(draw(m.size, m.size, 4.0, 0) { x, y -> m[y][x] }) ?: continue
            assertEquals(text, got.text)
            read++
        }
        assertTrue("only $read read", read > 60)
    }

    @Test fun barCodesOnGoodsAreReadInAnyDirection() {
        for ((text, type) in listOf("4006381333931" to CodeType.EAN_13, "6901234567892" to CodeType.EAN_13,
            "036000291452" to CodeType.UPC_A, "96385074" to CodeType.EAN_8)) {
            val bars = goods(if (type == CodeType.UPC_A) "0$text" else text)
            for (angle in listOf(0, 10, 45, 90, 180, 200, 270)) {
                val got = read(draw(bars.length, 60, 3.0, angle) { x, _ -> bars[x] == '1' })
                assertEquals("$text at $angle", Scanned(type, text), got)
            }
        }
        // One wrong digit breaks the check digit.
        val wrong = goods("4006381333932")
        assertNull(read(draw(wrong.length, 60, 3.0, 0) { x, _ -> wrong[x] == '1' }))
    }

    private fun goods(text: String): String {
        val left = listOf("0001101", "0011001", "0010011", "0111101", "0100011", "0110001", "0101111", "0111011", "0110111", "0001011")
        fun right(d: Char) = left[d - '0'].map { if (it == '1') '0' else '1' }.joinToString("")
        val first = listOf("LLLLLL", "LLGLGG", "LLGGLG", "LLGGGL", "LGLLGG", "LGGLLG", "LGGGLL", "LGLGLG", "LGLGGL", "LGGLGL")
        val body = if (text.length == 13) text.substring(1) else text
        val kinds = if (text.length == 13) first[text[0] - '0'] else "LLLL"
        val half = body.length / 2
        return "101" + body.take(half).mapIndexed { i, d -> if (kinds[i] == 'L') left[d - '0'] else right(d).reversed() }.joinToString("") +
            "01010" + body.drop(half).map { right(it) }.joinToString("") + "101"
    }

    @Test fun noPictureCausesACrashOrAFalseRead() {
        val random = Random(9)
        for (round in 0 until 400) {
            val w = 1 + random.nextInt(200)
            val h = 1 + random.nextInt(200)
            val luma = ByteArray(w * h)
            when (round % 3) {
                0 -> random.nextBytes(luma)
                1 -> for (i in luma.indices) luma[i] = if (random.nextInt(9) < i / w % 7) 0 else -1
                else -> luma.fill(round.toByte())
            }
            assertNull(CodeReader.read(luma, w, h))
        }
    }

    private companion object {
        /** Drawn with the segno library. */
        val SAMPLES = listOf(
            "你好，PlugAs" to
                "3fdf47f|305e841|375b25d|375285d|375695d|304f641|3fd557f|201e200|2d6415f|3623a0b|225d454|3184c94|386a" +
                "4d2|240b5f1|37cc89c|28abe9e|31e19f3|201f313|3fdcd5e|304491d|37535fa|3740916|375478d|305c316|3fc23e3",
            "0123456789".repeat(4) to
                "3fd6f7f|3040141|3758f5d|374a25d|374145d|3057c41|3fd557f|2008a00|3460925|2896389|2cfaf29|2f3f756|2746" +
                "e09|2d88da8|3a6a308|233093c|3e539fb|201d110|3fddf57|3043519|3748ffe|3744c6c|37521cb|3048ac6|3fdb9eb",
            "HTTPS://EXAMPLE.COM/" + "PLUGAS-0123456789 ".repeat(8) to
                "3fdfff39617f|305a99999a41|37504cfd0a5d|37542a77035d|374de1f29f5d|305adb1c1041|3fd55555557f|20048d14e" +
                "600|39cbebfa942f|34bd475096cb|20e058502b72|2790ffb3bdb2|31d91ae73f35|2bbcf4dd458f|214fda98e54f|3a314" +
                "20b6d1a|2dc304034328|3594ff768666|28c9a26c0022|3f91048d7251|2df465f841fa|2d1d4b12e718|2d5c05537b51|3" +
                "31bad171317|2ff9e9f351ff|3f82441869b2|3c735ddb3d79|392933638c4e|246e1d07ab97|271996bd17f6|34c7ea2824" +
                "1e|29b0631514be|3353058a9a0d|2badfca925c0|2174aa00ac94|2f0ec4af28d9|3358d5f85fff|2016b911551d|3fcf15" +
                "536556|3054bd13c11a|3759ebfb67f8|374a45f22ae9|374f50ef43fa|305d3640b905|3fd875968353",
        )
    }
}
