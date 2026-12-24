// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.scan

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Reads the bar codes on goods (EAN-13, EAN-8, UPC-A) and on parcels (Code 128). */
internal object BarReader {
    /** Lines at these angles together catch a code that lies in any direction. */
    private val ANGLES = intArrayOf(0, 90, 45, 135, 22, 67, 112, 157)
    private const val LINES = 25

    /** One line can misread by chance, so two have to agree. */
    fun read(luma: ByteArray, width: Int, height: Int, stride: Int): Scanned? {
        val seen = HashSet<Scanned>()
        val reach = hypot(width.toDouble(), height.toDouble()) / 2
        for (angle in ANGLES) {
            val dx = cos(Math.toRadians(angle.toDouble()))
            val dy = sin(Math.toRadians(angle.toDouble()))
            val side = if (angle == 0) height / 2.0 else if (angle == 90) width / 2.0 else minOf(width, height) / 2.0 * 0.8
            for (i in 0 until LINES) {
                // From the middle outwards, because that is where people aim.
                val shift = ((i + 1) / 2) * (if (i % 2 == 0) 1 else -1) * side * 0.9 / (LINES / 2)
                val line = profile(luma, width, height, stride, width / 2.0 - dy * shift, height / 2.0 + dx * shift, dx, dy, reach)
                val runs = runs(line) ?: continue
                val code = decode(runs) ?: decode(runs.reversedArray()) ?: continue
                if (!seen.add(code)) return code
            }
        }
        return null
    }

    /** Brightness along a line, averaged over three neighbours to calm camera noise. */
    private fun profile(
        luma: ByteArray, width: Int, height: Int, stride: Int, cx: Double, cy: Double, dx: Double, dy: Double, reach: Double,
    ): FloatArray {
        val out = FloatArray(reach.toInt() * 2)
        var n = 0
        for (i in out.indices) {
            val t = i - reach
            var sum = 0
            var count = 0
            for (side in -1..1) {
                val x = (cx + dx * t - dy * side).toInt()
                val y = (cy + dy * t + dx * side).toInt()
                if (x < 0 || y < 0 || x >= width || y >= height) continue
                sum += luma[y * stride + x].toInt() and 0xFF
                count++
            }
            if (count > 0) out[n++] = sum.toFloat() / count
        }
        return out.copyOf(n)
    }

    /** Widths of light and dark stretches, starting with a light one, measured finer than a dot. */
    private fun runs(line: FloatArray): DoubleArray? {
        if (line.size < 60) return null
        val reach = maxOf(12, line.size / 24)
        val lows = nearby(line, reach) { a, b -> a <= b }
        val highs = nearby(line, reach) { a, b -> a >= b }
        val out = ArrayList<Double>()
        var dark = false
        var from = 0.0
        var before = 0f
        for (i in line.indices) {
            val low = lows[i]
            val high = highs[i]
            // Halfway between light and dark nearby. On an even surface only grain is left: that is light.
            val even = high - low < maxOf(16f, high * 0.18f)
            val now = if (even) 1f else line[i] - (low + high) / 2
            // Has to cross clearly, or grain on an edge would look like extra bars.
            val margin = (high - low) * 0.06f
            if (if (dark) now > margin || even else now < -margin) {
                val edge = if (i == 0 || even || now == before) i.toDouble() else
                    i - 1 + (before / (before - now)).toDouble().coerceIn(-1.0, 1.0)
                out.add(edge - from)
                from = edge
                dark = !dark
            }
            before = now
        }
        out.add(line.size - from)
        return if (out.size < 30) null else out.toDoubleArray()
    }

    /** The darkest or lightest value within [reach] of every dot, in one go along the line. */
    private inline fun nearby(line: FloatArray, reach: Int, wins: (Float, Float) -> Boolean): FloatArray {
        val out = FloatArray(line.size)
        val waiting = IntArray(line.size)
        var first = 0
        var end = 0
        for (i in 0 until line.size + reach) {
            if (i < line.size) {
                while (end > first && wins(line[i], line[waiting[end - 1]])) end--
                waiting[end++] = i
            }
            val at = i - reach
            if (at < 0) continue
            while (waiting[first] < at - reach) first++
            out[at] = line[waiting[first]]
        }
        return out
    }

    private fun decode(runs: DoubleArray): Scanned? {
        // Every second stretch is dark.
        for (i in 1 until runs.size step 2) {
            goods(runs, i, 6)?.let { return it }
            goods(runs, i, 4)?.let { return it }
            parcel(runs, i)?.let { return it }
        }
        return null
    }

    private val DIGITS = arrayOf("3211", "2221", "2122", "1411", "1132", "1231", "1114", "1312", "1213", "3112")
        .map { p -> IntArray(4) { p[it] - '0' } }

    /** Which of the left digits are drawn mirrored tells the first digit of an EAN-13. */
    private val FIRST = intArrayOf(0b000000, 0b001011, 0b001101, 0b001110, 0b010011, 0b011001, 0b011100, 0b010101, 0b010110, 0b011010)

    private fun goods(runs: DoubleArray, start: Int, half: Int): Scanned? {
        val length = half * 8 + 11
        if (start + length >= runs.size) return null
        val middle = start + 3 + half * 4
        // Every digit is seven modules wide, however thick the ink. In a slanted view modules get
        // slowly narrower, so each part is measured with the digits next to it.
        val modules = DoubleArray(half * 2) { d ->
            val at = if (d < half) start + 3 + d * 4 else middle + 5 + (d - half) * 4
            (0 until 4).sumOf { runs[at + it] } / 7
        }
        for (d in 1 until modules.size) if (modules[d] !in modules[d - 1] * 0.75..modules[d - 1] * 1.33) return null
        if (runs[start - 1] < modules[0] * 4 || runs[start + length] < modules.last() * 4) return null
        // Ink spreads and cameras glare, which makes all bars wider or narrower by the same amount.
        var spread = 0.0
        for (i in 0 until 11) {
            val run = runs[if (i < 3) start + i else if (i < 8) middle + i - 3 else start + length + i - 11]
            val size = run / if (i < 3) modules[0] else if (i < 8) (modules[half - 1] + modules[half]) / 2 else modules.last()
            if (size !in 0.25..1.75) return null
            // Bars and gaps take turns: 6 bars and 5 gaps, as the one in the middle starts with a gap.
            spread += if (i < 3 && i % 2 == 0 || i in 3..7 && i % 2 == 0 || i > 7 && i % 2 == 0) size - 1 else 1 - size
        }
        spread /= 11
        var parity = 0
        val digits = IntArray(half * 2)
        for (d in digits.indices) {
            val at = if (d < half) start + 3 + d * 4 else middle + 5 + (d - half) * 4
            val w = DoubleArray(4) { runs[at + it] / modules[d] + if ((at + it - start) % 2 == 0) -spread else spread }
            var best = Double.MAX_VALUE
            for (v in 0..9) for (mirrored in 0..1) {
                if (mirrored == 1 && (d >= half || half == 4)) continue
                var off = 0.0
                for (i in 0 until 4) off += abs(w[i] - DIGITS[v][if (mirrored == 1) 3 - i else i])
                if (off < best) {
                    best = off
                    digits[d] = v
                    parity = if (d < half) parity and (1 shl (half - 1 - d)).inv() or (mirrored shl (half - 1 - d)) else parity
                }
            }
            if (best > 1.8) return null
        }
        val first = if (half == 6) FIRST.indexOf(parity) else 0
        if (first < 0) return null
        val all = if (half == 6) intArrayOf(first) + digits else digits
        // Weights 1 and 3 alternate, so that the last digit counts once.
        if (all.indices.sumOf { all[it] * if ((all.size - 1 - it) % 2 == 0) 1 else 3 } % 10 != 0) return null
        val text = all.joinToString("")
        return when {
            half == 4 -> Scanned(CodeType.EAN_8, text)
            // American goods carry twelve digits; the zero in front was never printed.
            first == 0 -> Scanned(CodeType.UPC_A, text.substring(1))
            else -> Scanned(CodeType.EAN_13, text)
        }
    }

    private val PARCEL = (
        "212222222122222221121223121322131222122213122312132212221213221312231212112232122132122231113222123122123221" +
            "223211221132221231213212223112312131311222321122321221312212322112322211212123212321232121111323131123131321" +
            "112313132113132311211313231113231311112133112331132131113123113321133121313121211331231131213113213311213131" +
            "311123311321331121312113312311332111314111221411431111111224111422121124121421141122141221112214112412122114" +
            "122411142112142211241211221114413111241112134111111242121142121241114212124112124211411212421112421211212141" +
            "214121412121111143111341131141114113114311411113411311113141114131311141411131211412211214211232"
        ).chunked(6).map { p -> IntArray(6) { p[it] - '0' } }
    private const val STOP = 106
    private const val START_A = 103

    /** The best match for one Code 128 character of eleven modules, or -1. */
    private fun symbol(runs: DoubleArray, at: Int, module: Double, spread: Double): Int {
        val w = DoubleArray(6) { runs[at + it] + (if (it % 2 == 0) -spread else spread) * module }
        val total = w.sum()
        if (abs(total / 11 - module) > module * 0.25) return -1
        // The stop sign begins like a character of its own and ends in a wide bar.
        if (at + 6 < runs.size && offBy(w, total, intArrayOf(2, 3, 3, 1, 1, 1)) < 1.6 && runs[at + 6] in module * 1.3..module * 3) return STOP
        var best = 1.9
        var found = -1
        for ((v, p) in PARCEL.withIndex()) {
            val off = offBy(w, total, p)
            if (off < best) {
                best = off
                found = v
            }
        }
        return found
    }

    private fun offBy(w: DoubleArray, total: Double, p: IntArray): Double {
        var off = 0.0
        for (i in 0 until 6) off += abs(w[i] * 11 / total - p[i])
        return off
    }

    private fun parcel(runs: DoubleArray, start: Int): Scanned? {
        if (start + 25 > runs.size) return null
        val module = (start until start + 6).sumOf { runs[it] } / 11
        if (runs[start - 1] < module * 5) return null
        // Ink spreads here too. Each of the three start signs would mean another spread; one fits.
        var spread = 0.0
        var best = 1.6
        for (sign in START_A..START_A + 2) {
            val dark = (0 until 6 step 2).sumOf { runs[start + it] / module - PARCEL[sign][it] } / 3
            if (abs(dark) > 0.7) continue
            val off = offBy(DoubleArray(6) { runs[start + it] + (if (it % 2 == 0) -dark else dark) * module }, module * 11, PARCEL[sign])
            if (off < best) {
                best = off
                spread = dark
            }
        }
        if (best == 1.6) return null
        val codes = ArrayList<Int>()
        var at = start
        var size = module
        while (true) {
            if (at + 6 >= runs.size) return null
            val v = symbol(runs, at, size, spread)
            if (v < 0) return null
            if (v == STOP) break
            codes.add(v)
            // Follows a slanted view, in which modules get slowly wider or narrower.
            size = (size + (at until at + 6).sumOf { runs[it] } / 11) / 2
            at += 6
        }
        if (codes.size < 3 || at + 7 >= runs.size || runs[at + 7] < size * 5) return null
        val sum = codes[0] + (1 until codes.size - 1).sumOf { it * codes[it] }
        if (sum % 103 != codes.last()) return null
        return parcelText(codes)?.let { Scanned(CodeType.CODE_128, it) }
    }

    private fun parcelText(codes: List<Int>): String? {
        val out = StringBuilder()
        // Three alphabets: 0 has control characters, 1 small letters, 2 pairs of digits.
        var set = codes[0] - START_A
        var once = -1
        for (v in codes.subList(1, codes.size - 1)) {
            val now = if (once >= 0) once else set
            once = -1
            when {
                now == 2 && v < 100 -> out.append(v.toString().padStart(2, '0'))
                now != 2 && v < 96 -> out.append(if (now == 0 && v >= 64) v.toChar() - 64 else v.toChar() + 32)
                // A field separator in GS1 labels; as the very first sign it only marks the label.
                v == 102 -> if (out.isNotEmpty()) out.append('\u001D')
                v == 101 && now != 0 -> set = 0
                v == 100 && now != 1 -> set = 1
                v == 99 && now != 2 -> set = 2
                v == 98 && now != 2 -> once = 1 - now
                v in START_A..STOP -> return null
                // Rare signs without a character of their own.
                else -> Unit
            }
        }
        return out.toString().ifEmpty { null }
    }
}
