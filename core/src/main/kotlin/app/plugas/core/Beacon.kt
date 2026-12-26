// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.nio.ByteBuffer
import java.util.UUID

/** What a beacon says over and over again. The two kinds that programs look for. */
sealed class Beacon {
    /** For guiding people indoors: a place, a part of it, and a spot there. */
    class Place(val place: UUID, val part: Int, val spot: Int) : Beacon() {
        /** Goes out under the number of the company that thought of it, or nobody would recognise it. */
        fun data(): ByteArray = ByteBuffer.allocate(23)
            .put(0x02).put(0x15)
            .putLong(place.mostSignificantBits).putLong(place.leastSignificantBits)
            .putShort(part.toShort()).putShort(spot.toShort())
            .put(STRENGTH_AT_A_METRE)
            .array()
    }

    /** A short web address. */
    class Link(val address: String) : Beacon() {
        fun data(): ByteArray? = pack(address)?.let { byteArrayOf(0x10, STRENGTH_AT_NOTHING) + it }
    }

    companion object {
        const val PLACE_COMPANY = 0x004C
        const val LINK_SERVICE = 0xFEAA

        /** What receivers use to guess the distance. Phones differ, so this is only about right. */
        private const val STRENGTH_AT_A_METRE: Byte = -59
        private const val STRENGTH_AT_NOTHING: Byte = -18
        private const val LONGEST = 17

        private val STARTS = listOf("http://www.", "https://www.", "http://", "https://")
        private val ENDS = listOf(".com", ".org", ".edu", ".net", ".info", ".biz", ".gov").let { all -> all.map { "$it/" } + all }

        /** Well known beginnings and endings take one byte. Null if there is still no room for the rest. */
        private fun pack(address: String): ByteArray? {
            val start = STARTS.indexOfFirst { address.startsWith(it) }
            if (start < 0) return null
            val out = ArrayList<Byte>()
            var rest = address.substring(STARTS[start].length)
            if (rest.isEmpty()) return null
            while (rest.isNotEmpty()) {
                val end = ENDS.indexOfFirst { rest.startsWith(it) }
                if (end >= 0) {
                    out.add(end.toByte())
                    rest = rest.substring(ENDS[end].length)
                } else {
                    val c = rest[0]
                    if (c !in '!'..'~') return null
                    out.add(c.code.toByte())
                    rest = rest.substring(1)
                }
            }
            return if (out.size <= LONGEST) byteArrayOf(start.toByte()) + out.toByteArray() else null
        }

        /** As people write it, with or without the dashes. */
        fun place(typed: String): UUID? {
            val t = typed.filter { it != '-' && !it.isWhitespace() }
            if (t.length != 32 || t.any { it.digitToIntOrNull(16) == null }) return null
            return UUID.fromString("${t.substring(0, 8)}-${t.substring(8, 12)}-${t.substring(12, 16)}-${t.substring(16, 20)}-${t.substring(20)}")
        }

        fun number(typed: String): Int? = typed.trim().toIntOrNull()?.takeIf { it in 0..0xFFFF }
    }
}
