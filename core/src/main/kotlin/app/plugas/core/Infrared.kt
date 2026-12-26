// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

/** One press of a button as light: how fast it flickers, and for how many microseconds it is on, off, on and so on. */
class Flash(val hertz: Int, val pattern: IntArray)

/** The languages that remote controls speak. Numbers go out with the lowest bit first unless said otherwise. */
enum class IrCode {
    /** The address and its opposite, then the button and its opposite. */
    NEC,

    /** The same with an address of two bytes that are no opposites. */
    NEC_EXTENDED,
    SAMSUNG,
    SONY,

    /** Philips, the older and the newer one. The highest bit goes first. */
    RC5,
    RC6,
    PANASONIC,
    RCA,
    ;

    /** [again] turns at every new press where the language has a bit for that, so that two presses are not one long one. */
    fun flash(address: Int, button: Int, again: Boolean = false): Flash = when (this) {
        NEC -> Flash(38_000, spaced(9000, 4500, 560, 560, 1690, bytes(address, address.inv(), button, button.inv())) + intArrayOf(NEC_GAP, 9000, 2250, 560))
        NEC_EXTENDED -> Flash(38_000, spaced(9000, 4500, 560, 560, 1690, bytes(address, address shr 8, button, button.inv())) + intArrayOf(NEC_GAP, 9000, 2250, 560))
        SAMSUNG -> Flash(38_000, spaced(4500, 4500, 560, 560, 1690, bytes(address, address, button, button.inv())))
        SONY -> Flash(40_000, sony(address, button))
        RC5 -> Flash(36_000, rc5(address, button, again))
        RC6 -> Flash(36_000, rc6(address, button, again))
        PANASONIC -> Flash(37_000, spaced(3456, 1728, 432, 432, 1296, panasonic(address, button)))
        RCA -> Flash(56_000, spaced(4000, 4000, 500, 1000, 2000, bits(address, 4) + bits(button, 8) + bits(address.inv(), 4) + bits(button.inv(), 8)))
    }

    private companion object {
        /** A press lasts at least until this short word, which says that the button is still down. */
        const val NEC_GAP = 40_000

        fun bits(v: Int, n: Int) = BooleanArray(n) { v shr it and 1 == 1 }
        fun high(v: Int, n: Int) = BooleanArray(n) { v shr (n - 1 - it) and 1 == 1 }
        fun bytes(vararg v: Int) = v.fold(BooleanArray(0)) { all, b -> all + bits(b, 8) }

        /** Every bit is a short light and a pause, and the length of the pause tells what it is. */
        fun spaced(start: Int, wait: Int, light: Int, zero: Int, one: Int, bits: BooleanArray): IntArray {
            val r = IntArray(3 + bits.size * 2)
            r[0] = start
            r[1] = wait
            bits.forEachIndexed { i, b ->
                r[2 + i * 2] = light
                r[3 + i * 2] = if (b) one else zero
            }
            r[r.size - 1] = light
            return r
        }

        /** Here the light is long or short. Sets listen only to what they hear three times. */
        fun sony(address: Int, button: Int): IntArray {
            val once = ArrayList<Int>()
            once.add(2400)
            for (b in bits(button, 7) + bits(address, 5)) {
                once.add(600)
                once.add(if (b) 1200 else 600)
            }
            val pause = 45_000 - once.sum()
            return (once + pause + once + pause + once).toIntArray()
        }

        /** Every bit is a change in its middle: [parts] says for each half whether there is light. Equal neighbours become one. */
        fun halves(parts: List<Pair<Boolean, Int>>): IntArray {
            val r = ArrayList<Int>()
            var now = true
            for ((light, time) in parts) {
                if (r.isEmpty() && !light) continue
                if (r.isNotEmpty() && light == now) r[r.size - 1] += time else r.add(time)
                now = light
            }
            // A pause at the end is no part of it.
            if (r.size % 2 == 0) r.removeAt(r.size - 1)
            return r.toIntArray()
        }

        fun rc5(address: Int, button: Int, again: Boolean): IntArray =
            halves((booleanArrayOf(true, button and 0x40 == 0, again) + high(address, 5) + high(button, 6)).flatMap { listOf(!it to 889, it to 889) })

        fun rc6(address: Int, button: Int, again: Boolean): IntArray {
            fun bit(b: Boolean, t: Int) = listOf(b to t, !b to t)
            val parts = listOf(true to 2664, false to 888) + bit(true, 444) + bit(false, 444) + bit(false, 444) + bit(false, 444) +
                bit(again, 888) + (high(address, 8) + high(button, 8)).flatMap { bit(it, 444) }
            return halves(parts)
        }

        /** [address] is the maker in the lower 16 bits and the kind of set in the 8 above, [button] has 10 bits. */
        fun panasonic(address: Int, button: Int): BooleanArray {
            val maker = address and 0xFFFF
            val check = (maker shr 12 xor (maker shr 8) xor (maker shr 4) xor maker) and 0xF
            val a = check or (address shr 16 and 0xF0)
            val b = address shr 16 and 0xF or (button and 0xF shl 4)
            val c = button shr 4 and 0x3F
            return bytes(maker, maker shr 8, a, b, c, a xor b xor c)
        }
    }
}

enum class RemoteKey { POWER, LOUDER, QUIETER, MUTE, NEXT, PREVIOUS, UP, DOWN, LEFT, RIGHT, OK, BACK, HOME, SOURCE }

/** The buttons of one kind of television set. */
class Remote(val code: IrCode, val address: Int, private val buttons: Map<RemoteKey, Int>) {
    /** By this it is remembered. */
    val id: String get() = "$code-%x-%x".format(address, buttons[RemoteKey.POWER])
    val keys: Set<RemoteKey> get() = buttons.keys

    fun flash(key: RemoteKey, again: Boolean = false): Flash? = buttons[key]?.let { code.flash(address, it, again) }
}

/** Whose sets listen to what. Only names that are certain are here; the rest is found by trying. */
enum class Brand(private val marks: List<String>) {
    SAMSUNG(listOf("SAMSUNG-7", "SAMSUNG-e")),
    LG(listOf("NEC-4-8", "NEC_EXTENDED-f404")),
    SONY(listOf("SONY-1")),
    PANASONIC(listOf("PANASONIC-")),
    PHILIPS(listOf("RC6-0", "RC5-0", "NEC_EXTENDED-bd00")),
    HISENSE(listOf("NEC_EXTENDED-bf00")),
    TOSHIBA(listOf("NEC-40-12")),
    TCL(listOf("RCA-f", "NEC_EXTENDED-c7ea")),

    /** Everything there is, one after the other. */
    ANY(listOf("")),
    ;

    /** Those of this maker first and then all the others, so that nobody gets stuck. */
    val remotes: List<Remote> get() = (marks.flatMap { m -> Remotes.ALL.filter { it.id.startsWith(m) } } + Remotes.ALL).distinct()
}

/**
 * The button numbers come from the universal remote of the Flipper Zero firmware (GPL-3.0), the ones for
 * the menus of Samsung and LG from Home Assistant's infrared-protocols (MIT).
 */
object Remotes {
    private val ORDER = RemoteKey.values()

    /** Common ones first, because whoever doesn't know the maker goes through them in this order. */
    private val LIST = """
        SAMSUNG 07 02 07 0B 0F 12 10 60 61 65 62 68 58 79 01
        NEC 04 08 02 03 09 00 01 40 41 07 06 44 28 7C 0B
        SONY 01 15 12 13 14 10 11
        NEC_EXTENDED BF00 0D 44 43 0E 4A 4B
        RC6 00 0C 10 11 0D 20 21
        PANASONIC 802002 3D0 200 210 320 340 350
        SAMSUNG 0E 0C 14 15 0D 12 13
        RCA 0F 54 F4 74 FC B4 34
        NEC 40 12 1A 1E 10 1B 1F
        NEC_EXTENDED C7EA 17 0F 10 20 19 33
        NEC_EXTENDED BD00 01 0C 10 04 18 1C
        RC5 00 0C 10 11 0D 20 21
        NEC_EXTENDED DF00 1C 4B 4F 08 09 05
        NEC 40 0B 13 12 17 11 10
        NEC 08 05 00 01 0B 02 03
        NEC_EXTENDED BF00 03 16 1A 15
        NEC_EXTENDED BF00 00 48 49 01
        NEC_EXTENDED 7F00 1E 0A 06 5C 48 44
        NEC_EXTENDED 7F00 0A 1E 5F 50 1F 5C
        NEC_EXTENDED 7F00 15 1B 1A 16 19
        NEC_EXTENDED 7201 1E 0A 06 5C 48 44
        NEC_EXTENDED 3E01 0A 1E 5F 0B 1F 5C
        NEC_EXTENDED F404 08 02 03 09
        NEC 01 18 0E 0F 17
        NEC 01 40 18 10 41
        NEC_EXTENDED E084 20 60 61 64 50 51
        NEC_EXTENDED DD72 0E 49 43 1A 51 4D
        NEC_EXTENDED DD72 10 58 5B 11 5E 56
        NEC_EXTENDED 7D02 46 0C 19 4C 0F 5A
        NEC 20 52 02 09 53 03 41
        NEC 80 82 9F 8B D0 9B 8F
        NEC 80 12 1A 1E 10
        NEC_EXTENDED 0586 0F 0C 0D 0E 0A 0B
        NEC_EXTENDED 4040 0A 15 1C 0F 1F 1E
        NEC 6E 02 06 0C 04 08 0E
        NEC 50 17 12 15 0B 19 18
        NEC_EXTENDED 6969 01 0A 0B 0E
        NEC_EXTENDED 7C85 80 8F 93 97 8D 91
        NEC A0 5F 40 5D 1C 03 1F
        SAMSUNG 17 14 12 13 15 10 11
        SAMSUNG 3E 0C 14 15 0D 12 13
        NEC 19 18 4F 0D 56 4C 0F
        NEC_EXTENDED FB00 0A 58 4B 0F 1F 1E
        NEC 38 01 0C 10 04 18 1C
        NEC 38 12 0E 0F 18 0A 0B
        NEC 28 0B 0E 0F 10 0C 0D
        NEC 08 D7 80 8E DF 83 86
        NEC_EXTENDED EDAD B5 BA BB C5 B0 B1
        RC5 01 0C 10 11 0D 20 21
        RC5 03 0C 10 11 0D 20 21
    """.trimIndent()

    val ALL: List<Remote> = LIST.lines().map { line ->
        val part = line.split(' ')
        val numbers = part.drop(1).map { it.toInt(16) }
        Remote(IrCode.valueOf(part[0]), numbers[0], numbers.drop(1).withIndex().associate { (i, v) -> ORDER[i] to v })
    }
}
