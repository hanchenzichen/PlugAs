// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.screen

/** Width, height and pictures a second. */
data class ScreenSize(val width: Int, val height: Int, val fps: Int) {
    val upright get() = height > width
    override fun toString() = "${width}x$height at $fps"
}

/**
 * What a monitor tells a computer about itself (VESA E-EDID 1.4 with one block of CEA-861). The list of
 * sizes in Wi-Fi Display knows only wide ones, so this is the one place where a screen can say that it
 * stands upright. Whether a computer cares is up to the computer.
 */
object Edid {
    /** Upright sizes for a phone whose sides are [long] and [short]: its own shape, then the usual one. Both within H.264 level 4.2. */
    fun upright(long: Int, short: Int): List<ScreenSize> {
        val usual = ScreenSize(1080, 1920, 60)
        // Pictures are made of squares of 16.
        val wide = if (long <= 0 || short <= 0) return listOf(usual) else (1920L * short / long / 16 * 16).toInt()
        return if (wide in 640 until 1080) listOf(ScreenSize(wide, 1920, 60), usual) else listOf(usual)
    }

    /** The first of [sizes] is the one that the screen likes best. */
    fun of(name: String, sizes: List<ScreenSize>, across: Int = 10, down: Int = 22): ByteArray {
        val e = ByteArray(256)
        for (i in 1..6) e[i] = 0xFF.toByte()
        // "PLA", which nobody has registered, then the product and no serial number.
        val maker = "PLA".fold(0) { all, c -> all shl 5 or (c - 'A' + 1) }
        e[8] = (maker shr 8).toByte()
        e[9] = maker.toByte()
        e[10] = 1
        e[16] = 0
        // Made in 2026, version 1.4.
        e[17] = (2026 - 1990).toByte()
        e[18] = 1
        e[19] = 4
        // Digital, 8 bits a colour, kind of plug not said.
        e[20] = 0xA0.toByte()
        // In centimetres. Over Wi-Fi 10 by 22: no monitor is as small as a phone, and some computers doubt one that says so.
        e[21] = across.toByte()
        e[22] = down.toByte()
        e[23] = 120
        // Ordinary colours, and the first timing is the one it likes.
        e[24] = 0x06
        // Red, green, blue and white of sRGB.
        val colours = intArrayOf(0xEE, 0x91, 0xA3, 0x54, 0x4C, 0x99, 0x26, 0x0F, 0x50, 0x54)
        for (i in colours.indices) e[25 + i] = colours[i].toByte()
        // 640 x 480 is the one size that every screen has to know. No standard timings.
        e[35] = 0x20
        for (i in 38..53) e[i] = 1
        for (i in 0..1) timing(e, 54 + 18 * i, sizes[minOf(i, sizes.size - 1)])
        // Its name.
        text(e, 90, 0xFC, name)
        // How far it goes: 24 to 75 pictures a second, 15 to 160 thousand lines, 300 million dots.
        val range = intArrayOf(0, 0, 0, 0xFD, 0, 24, 75, 15, 160, 30, 1)
        for (i in range.indices) e[108 + i] = range[i].toByte()
        e[119] = 0x0A
        for (i in 120..125) e[i] = 0x20
        e[126] = 1
        seal(e, 0)

        // The wide sizes that everybody knows, for a computer that wants nothing else: 1080p60, 1080p30, 720p60, 480p60.
        e[128] = 2
        e[129] = 3
        val lists = intArrayOf(0x44, 16, 34, 4, 1, /* sound: 2 ears, 48000 a second, 16 bits */ 0x23, 0x09, 0x04, 0x01, /* speakers: left and right */ 0x83, 1, 0, 0, /* any colour range, and nothing is cut off at the edges */ 0xE2, 0, 0x4A)
        for (i in lists.indices) e[132 + i] = lists[i].toByte()
        e[130] = (4 + lists.size).toByte()
        // It has sound, cuts nothing off, and its own size is one of the two above.
        e[131] = 0xC1.toByte()
        seal(e, 128)
        return e
    }

    /** In the words of Wi-Fi Display: how many blocks, then all of it. */
    fun said(edid: ByteArray) = "%04X ".format(edid.size / 128) + edid.joinToString("") { "%02X".format(it) }

    /** Reduced blanking: a picture over the air needs none, but a timing has to have some. */
    private fun timing(e: ByteArray, at: Int, s: ScreenSize) {
        val hBlank = 160
        val vBlank = 40
        val clock = ((s.width + hBlank).toLong() * (s.height + vBlank) * s.fps / 10_000).toInt()
        val front = 48
        val sync = 32
        val vFront = 3
        val vSync = 5
        val d = intArrayOf(
            clock and 0xFF, clock shr 8,
            s.width and 0xFF, hBlank and 0xFF, (s.width shr 8 shl 4) or (hBlank shr 8),
            s.height and 0xFF, vBlank and 0xFF, (s.height shr 8 shl 4) or (vBlank shr 8),
            front, sync, (vFront shl 4) or vSync, 0,
            // 100 by 220 millimetres.
            100, 220, 0, 0, 0,
            // Not interlaced, digital sync, upward across only.
            0x1A,
        )
        for (i in d.indices) e[at + i] = d[i].toByte()
    }

    private fun text(e: ByteArray, at: Int, kind: Int, words: String) {
        e[at + 3] = kind.toByte()
        val plain = words.filter { it in ' '..'~' }.take(13).ifEmpty { "PlugAs" }
        for (i in 0 until 13) e[at + 5 + i] = when {
            i < plain.length -> plain[i].code
            i == plain.length -> 0x0A
            else -> 0x20
        }.toByte()
    }

    /** The last byte makes the sum of the block zero. */
    private fun seal(e: ByteArray, from: Int) {
        e[from + 127] = (-(from until from + 127).sumOf { e[it].toInt() }).toByte()
    }
}
