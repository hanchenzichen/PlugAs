// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.key

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** The small part of CBOR that security keys speak: whole numbers, bytes, text, lists, maps, yes and no. */
object Cbor {
    class Bad(message: String) : Exception(message)

    /** Deeper than the standard allows a message to be. */
    private const val DEPTH = 6

    fun encode(value: Any): ByteArray = ByteArrayOutputStream().also { put(it, value) }.toByteArray()

    private fun put(out: ByteArrayOutputStream, value: Any) {
        when (value) {
            is Boolean -> out.write(if (value) 0xF5 else 0xF4)
            is Int -> put(out, value.toLong())
            is Long -> if (value >= 0) head(out, 0, value) else head(out, 1, -1 - value)
            is ByteArray -> {
                head(out, 2, value.size.toLong())
                out.write(value, 0, value.size)
            }
            is String -> value.toByteArray(Charsets.UTF_8).let {
                head(out, 3, it.size.toLong())
                out.write(it, 0, it.size)
            }
            is List<*> -> {
                head(out, 4, value.size.toLong())
                for (v in value) put(out, v!!)
            }
            is Map<*, *> -> {
                head(out, 5, value.size.toLong())
                // Shorter keys first, then byte by byte, which is the order the standard asks for.
                val pairs = value.entries.map { encode(it.key!!) to it.value!! }.sortedWith { a, b -> order(a.first, b.first) }
                for ((k, v) in pairs) {
                    out.write(k, 0, k.size)
                    put(out, v)
                }
            }
            else -> throw IllegalArgumentException(value.javaClass.name)
        }
    }

    private fun order(a: ByteArray, b: ByteArray): Int {
        // The kind of a key comes first: numbers before text.
        val kind = (a[0].toInt() and 0xE0) - (b[0].toInt() and 0xE0)
        if (kind != 0) return kind
        if (a.size != b.size) return a.size - b.size
        for (i in a.indices) if (a[i] != b[i]) return (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
        return 0
    }

    private fun head(out: ByteArrayOutputStream, kind: Int, n: Long) {
        val top = kind shl 5
        val bytes = when {
            n < 24 -> return out.write(top or n.toInt())
            n < 0x100 -> 1.also { out.write(top or 24) }
            n < 0x10000 -> 2.also { out.write(top or 25) }
            n < 0x100000000 -> 4.also { out.write(top or 26) }
            else -> 8.also { out.write(top or 27) }
        }
        for (i in bytes - 1 downTo 0) out.write((n ushr (8 * i)).toInt() and 0xFF)
    }

    /** Numbers come back as [Long]. Anything unclear, cut off, given twice or left over is refused. */
    fun decode(data: ByteArray): Any = Reader(data).run {
        value(0).also { if (at != data.size) throw Bad("${data.size - at} bytes left over") }
    }

    private class Reader(private val data: ByteArray) {
        var at = 0

        private fun byte(): Int = if (at < data.size) data[at++].toInt() and 0xFF else throw Bad("cut off")

        private fun number(info: Int): Long = when (info) {
            in 0..23 -> info.toLong()
            in 24..27 -> {
                var n = 0L
                for (i in 0 until (1 shl (info - 24))) n = (n shl 8) or byte().toLong()
                if (n < 0) throw Bad("number too large")
                n
            }
            else -> throw Bad("open end")
        }

        /** Each part takes at least a byte, so a message can't claim more than it holds. */
        private fun size(info: Int): Int {
            val n = number(info)
            if (n > data.size - at) throw Bad("claims $n parts")
            return n.toInt()
        }

        private fun bytes(n: Int) = data.copyOfRange(at, at + n).also { at += n }

        fun value(depth: Int): Any {
            if (depth > DEPTH) throw Bad("too deep")
            val first = byte()
            val info = first and 0x1F
            return when (first shr 5) {
                0 -> number(info)
                1 -> -1 - number(info)
                2 -> bytes(size(info))
                3 -> text(bytes(size(info)))
                4 -> size(info).let { n -> List(n) { value(depth + 1) } }
                5 -> {
                    val n = size(info)
                    val map = LinkedHashMap<Any, Any>()
                    for (i in 0 until n) {
                        val key = value(depth + 1)
                        if (key !is Long && key !is String) throw Bad("odd key")
                        if (map.put(key, value(depth + 1)) != null) throw Bad("$key twice")
                    }
                    map
                }
                7 -> when (info) {
                    20 -> false
                    21 -> true
                    else -> throw Bad("simple value $info")
                }
                else -> throw Bad("tag")
            }
        }

        private fun text(raw: ByteArray): String = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString()
        } catch (e: CharacterCodingException) {
            throw Bad("text is not UTF-8")
        }
    }
}
