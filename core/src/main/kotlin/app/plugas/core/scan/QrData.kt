// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.scan

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** Turns the modules of a QR code (true is dark) into text, following ISO/IEC 18004. */
internal object QrData {
    /** Error correction bytes per block and number of blocks, for the levels L, M, Q, H and versions 1 to 40. */
    private val ECC = arrayOf(
        intArrayOf(7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
        intArrayOf(10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28),
        intArrayOf(13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
        intArrayOf(17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
    )
    private val BLOCKS = arrayOf(
        intArrayOf(1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25),
        intArrayOf(1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49),
        intArrayOf(1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68),
        intArrayOf(1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81),
    )
    private const val ALPHANUMERIC = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

    fun decode(size: Int, dark: (Int, Int) -> Boolean): String? {
        if (size < 21 || size > 177 || size % 4 != 1) return null
        val version = (size - 17) / 4
        val (level, mask) = format(size, dark) ?: return null
        val fixed = fixedModules(size, version)
        val stream = ByteArray(fixed.count { !it } / 8)
        var bit = 0
        var x = size - 1
        var upwards = true
        while (x > 0) {
            // The upright timing line takes a column of its own.
            if (x == 6) x--
            for (i in 0 until size) {
                val y = if (upwards) size - 1 - i else i
                for (column in x downTo x - 1) {
                    if (fixed[y * size + column] || bit >= stream.size * 8) continue
                    if (dark(column, y) != masked(mask, column, y)) {
                        stream[bit shr 3] = (stream[bit shr 3].toInt() or (0x80 shr (bit and 7))).toByte()
                    }
                    bit++
                }
            }
            x -= 2
            upwards = !upwards
        }
        return text(correct(stream, version, level) ?: return null, version)
    }

    /** Level and mask, from the better of the two copies; up to three wrong bits are repaired. */
    private fun format(size: Int, dark: (Int, Int) -> Boolean): Pair<Int, Int>? {
        var one = 0
        var two = 0
        fun bit(x: Int, y: Int) = if (dark(x, y)) 1 else 0
        for (i in 0..5) one = one shl 1 or bit(i, 8)
        one = one shl 1 or bit(7, 8)
        one = one shl 1 or bit(8, 8)
        one = one shl 1 or bit(8, 7)
        for (i in 5 downTo 0) one = one shl 1 or bit(8, i)
        for (i in 0..6) two = two shl 1 or bit(8, size - 1 - i)
        for (i in 7 downTo 0) two = two shl 1 or bit(size - 1 - i, 8)
        var best = 0
        var distance = Int.MAX_VALUE
        for (value in 0 until 32) {
            var rest = value
            for (i in 0 until 10) rest = (rest shl 1) xor ((rest ushr 9) * 0x537)
            val code = (value shl 10 or rest) xor 0x5412
            val d = minOf(Integer.bitCount(code xor one), Integer.bitCount(code xor two))
            if (d < distance) {
                distance = d
                best = value
            }
        }
        if (distance > 3) return null
        // The standard numbers the levels M, L, H, Q.
        return intArrayOf(1, 0, 3, 2)[best shr 3] to (best and 7)
    }

    private fun masked(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2
        1 -> y % 2
        2 -> x % 3
        3 -> (x + y) % 3
        4 -> (y / 2 + x / 3) % 2
        5 -> x * y % 2 + x * y % 3
        6 -> (x * y % 2 + x * y % 3) % 2
        else -> ((x + y) % 2 + x * y % 3) % 2
    } == 0

    fun alignment(version: Int): IntArray {
        if (version == 1) return IntArray(0)
        val count = version / 7 + 2
        val step = (version * 8 + count * 3 + 5) / (count * 4 - 4) * 2
        val last = version * 4 + 10
        return IntArray(count) { if (it == 0) 6 else last - (count - 1 - it) * step }
    }

    /** Everything that is not data: corner squares, timing lines, small squares, format and version. */
    private fun fixedModules(size: Int, version: Int): BooleanArray {
        val fixed = BooleanArray(size * size)
        fun mark(x: Int, y: Int, w: Int, h: Int) {
            for (j in y until y + h) for (i in x until x + w) fixed[j * size + i] = true
        }
        mark(0, 0, 9, 9)
        mark(size - 8, 0, 8, 9)
        mark(0, size - 8, 9, 8)
        mark(6, 0, 1, size)
        mark(0, 6, size, 1)
        val centres = alignment(version)
        for (cy in centres) for (cx in centres) {
            val corner = cx == 6 && cy == 6 || cx == 6 && cy == size - 7 || cx == size - 7 && cy == 6
            if (!corner) mark(cx - 2, cy - 2, 5, 5)
        }
        if (version >= 7) {
            mark(size - 11, 0, 3, 6)
            mark(0, size - 11, 6, 3)
        }
        return fixed
    }

    /** Sorts the interleaved bytes back into their blocks and repairs each one. */
    private fun correct(stream: ByteArray, version: Int, level: Int): ByteArray? {
        val blocks = BLOCKS[level][version - 1]
        val ecc = ECC[level][version - 1]
        val short = stream.size / blocks
        val shortBlocks = blocks - stream.size % blocks
        val all = Array(blocks) { IntArray(if (it < shortBlocks) short else short + 1) }
        var at = 0
        for (i in 0 until short + 1 - ecc) for (b in all) {
            if (i < b.size - ecc) b[i] = stream[at++].toInt() and 0xFF
        }
        for (i in 0 until ecc) for (b in all) b[b.size - ecc + i] = stream[at++].toInt() and 0xFF
        val out = ByteArray(all.sumOf { it.size - ecc })
        var to = 0
        for (b in all) {
            if (!ReedSolomon.repair(b, ecc)) return null
            for (i in 0 until b.size - ecc) out[to++] = b[i].toByte()
        }
        return out
    }

    private class Bits(private val data: ByteArray) {
        private var at = 0
        val left: Int get() = data.size * 8 - at
        fun take(n: Int): Int {
            var v = 0
            repeat(n) {
                v = v shl 1 or (data[at shr 3].toInt() shr (7 - (at and 7)) and 1)
                at++
            }
            return v
        }
    }

    private fun text(data: ByteArray, version: Int): String? {
        val bits = Bits(data)
        val out = StringBuilder()
        var charset: Charset? = null
        val size = if (version < 10) 0 else if (version < 27) 1 else 2
        while (bits.left >= 4) {
            when (bits.take(4)) {
                0 -> return out.toString()
                1 -> {
                    var n = count(bits, intArrayOf(10, 12, 14)[size]) ?: return null
                    if (bits.left < n / 3 * 10 + intArrayOf(0, 4, 7)[n % 3]) return null
                    while (n > 0) {
                        val digits = minOf(3, n)
                        val v = bits.take(digits * 3 + 1)
                        if (v >= intArrayOf(1, 10, 100, 1000)[digits]) return null
                        out.append(v.toString().padStart(digits, '0'))
                        n -= digits
                    }
                }
                2 -> {
                    var n = count(bits, intArrayOf(9, 11, 13)[size]) ?: return null
                    if (bits.left < n / 2 * 11 + n % 2 * 6) return null
                    while (n >= 2) {
                        val v = bits.take(11)
                        if (v >= 45 * 45) return null
                        out.append(ALPHANUMERIC[v / 45]).append(ALPHANUMERIC[v % 45])
                        n -= 2
                    }
                    if (n == 1) out.append(ALPHANUMERIC.getOrNull(bits.take(6)) ?: return null)
                }
                4 -> {
                    val n = count(bits, if (size == 0) 8 else 16) ?: return null
                    if (bits.left < n * 8) return null
                    out.append(decodeBytes(ByteArray(n) { bits.take(8).toByte() }, charset))
                }
                7 -> {
                    if (bits.left < 8) return null
                    val first = bits.take(8)
                    val more = if (first and 0x80 == 0) 0 else if (first and 0x40 == 0) 1 else 2
                    if (bits.left < more * 8) return null
                    var eci = first and (0x7F shr more)
                    repeat(more) { eci = eci shl 8 or bits.take(8) }
                    charset = charsetOf(eci) ?: return null
                }
                8 -> {
                    val n = count(bits, intArrayOf(8, 10, 12)[size]) ?: return null
                    if (bits.left < n * 13) return null
                    val sjis = ByteArray(n * 2)
                    for (i in 0 until n) {
                        val v = bits.take(13)
                        val joined = (v / 0xC0 shl 8 or v % 0xC0).let { it + if (it < 0x1F00) 0x8140 else 0xC140 }
                        sjis[i * 2] = (joined shr 8).toByte()
                        sjis[i * 2 + 1] = joined.toByte()
                    }
                    out.append(String(sjis, Charset.forName("Shift_JIS")))
                }
                // A code split over several pictures, and other rarities.
                else -> return null
            }
        }
        return out.toString()
    }

    private fun count(bits: Bits, width: Int): Int? = if (bits.left < width) null else bits.take(width)

    private fun charsetOf(eci: Int): Charset? = when (eci) {
        1, 3 -> Charsets.ISO_8859_1
        20 -> Charset.forName("Shift_JIS")
        26 -> Charsets.UTF_8
        27 -> Charsets.US_ASCII
        29 -> Charset.forName("GB18030")
        else -> null
    }

    /** Most codes don't say how their text is stored. Nearly all are UTF-8, which is easy to tell. */
    private fun decodeBytes(raw: ByteArray, charset: Charset?): String {
        if (charset != null) return String(raw, charset)
        for (guess in listOf(Charsets.UTF_8, Charset.forName("GB18030"))) try {
            return guess.newDecoder().decode(ByteBuffer.wrap(raw)).toString()
        } catch (_: CharacterCodingException) {
        }
        return String(raw, Charsets.ISO_8859_1)
    }
}

/** Repairs damaged bytes, in the arithmetic that QR codes use: GF(256) with the polynomial 0x11D. */
internal object ReedSolomon {
    private val exp = IntArray(512)
    private val log = IntArray(256)

    init {
        var v = 1
        for (i in 0 until 255) {
            exp[i] = v
            exp[i + 255] = v
            log[v] = i
            v = v shl 1
            if (v > 255) v = v xor 0x11D
        }
    }

    private fun mul(a: Int, b: Int) = if (a == 0 || b == 0) 0 else exp[log[a] + log[b]]
    private fun div(a: Int, b: Int) = if (a == 0) 0 else exp[log[a] + 255 - log[b]]

    /** The value at [x] of a polynomial whose lowest coefficient comes first. */
    private fun at(p: IntArray, x: Int): Int {
        var v = 0
        for (i in p.indices.reversed()) v = mul(v, x) xor p[i]
        return v
    }

    private fun syndromes(block: IntArray, ecc: Int) = IntArray(ecc) { i ->
        var v = 0
        for (b in block) v = mul(v, exp[i]) xor b
        v
    }

    /** Repairs [block] in place. False if it is damaged beyond repair. */
    fun repair(block: IntArray, ecc: Int): Boolean {
        val s = syndromes(block, ecc)
        if (s.all { it == 0 }) return true
        // Berlekamp-Massey: the shortest recurrence behind the syndromes tells where the errors are.
        var locator = IntArray(ecc + 1).also { it[0] = 1 }
        var previous = IntArray(ecc + 1).also { it[0] = 1 }
        var errors = 0
        var shift = 1
        var lastGap = 1
        for (n in 0 until ecc) {
            var gap = s[n]
            for (i in 1..errors) gap = gap xor mul(locator[i], s[n - i])
            if (gap == 0) {
                shift++
                continue
            }
            val before = locator.copyOf()
            val factor = div(gap, lastGap)
            for (i in 0..ecc - shift) locator[i + shift] = locator[i + shift] xor mul(factor, previous[i])
            if (2 * errors <= n) {
                errors = n + 1 - errors
                previous = before
                lastGap = gap
                shift = 1
            } else {
                shift++
            }
        }
        if (errors > ecc / 2) return false
        // Try every position, then work out by how much each wrong byte is off (Forney).
        val value = IntArray(ecc)
        for (i in 0 until ecc) for (j in 0..minOf(i, errors)) value[i] = value[i] xor mul(s[i - j], locator[j])
        val slope = IntArray(ecc + 1) { if (it % 2 == 0 && it < ecc) locator[it + 1] else 0 }
        var found = 0
        for (i in block.indices) {
            val power = block.size - 1 - i
            val inverse = exp[(255 - power % 255) % 255]
            if (at(locator, inverse) != 0) continue
            val steepness = at(slope, inverse)
            if (steepness == 0) return false
            block[i] = block[i] xor mul(exp[power % 255], div(at(value, inverse), steepness))
            found++
        }
        return found == errors && syndromes(block, ecc).all { it == 0 }
    }
}
