// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.print

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream

/** What the internet printing protocol writes on the wire: groups of named values, before the document itself. */
object Ipp {
    const val OPERATION = 1
    const val JOB = 2
    const val END = 3
    const val PRINTER = 4
    const val UNSUPPORTED = 5

    const val INTEGER = 0x21
    const val BOOLEAN = 0x22
    const val ENUM = 0x23
    const val DATE = 0x31
    const val RESOLUTION = 0x32
    const val RANGE = 0x33
    const val COLLECTION = 0x34
    const val COLLECTION_END = 0x37
    const val NO_VALUE = 0x13
    const val TEXT = 0x41
    const val NAME = 0x42
    const val KEYWORD = 0x44
    const val URI = 0x45
    const val CHARSET = 0x47
    const val LANGUAGE = 0x48
    const val MIME = 0x49
    const val MEMBER = 0x4A

    /** Far more than any computer sends, and little enough that nobody can fill the phone with it. */
    private const val MOST_VALUES = 5000
    private const val MOST_BYTES = 1 shl 20

    class Request(val major: Int, val minor: Int, val operation: Int, val id: Int, val values: Map<String, List<Value>>, private val order: List<String>) {
        /** By the rules these two come first, in this order, and a question has a number. */
        val proper: Boolean get() = id > 0 && order == listOf("attributes-charset", "attributes-natural-language")

        fun text(name: String): String? = values[name]?.firstOrNull()?.data?.let { String(it, Charsets.UTF_8) }
        fun texts(name: String): List<String> = values[name].orEmpty().map { String(it.data, Charsets.UTF_8) }
        fun number(name: String): Int? = values[name]?.firstOrNull()?.data?.takeIf { it.size == 4 }?.let { d ->
            d.fold(0) { all, b -> (all shl 8) or (b.toInt() and 0xFF) }
        }
        fun yes(name: String): Boolean? = values[name]?.firstOrNull()?.data?.takeIf { it.size == 1 }?.let { it[0].toInt() != 0 }
    }

    class Value(val tag: Int, val data: ByteArray)

    /** Reads up to the document, which is whatever [from] still holds then. Of collections only the name is kept. */
    fun read(from: InputStream): Request {
        val input = DataInputStream(from)
        val major = input.readUnsignedByte()
        val minor = input.readUnsignedByte()
        val operation = input.readUnsignedShort()
        val id = input.readInt()
        val values = HashMap<String, ArrayList<Value>>()
        val order = ArrayList<String>()
        var groups = 0
        var last = ""
        var depth = 0
        var count = 0
        var bytes = 0
        while (true) {
            val tag = input.readUnsignedByte()
            if (tag == END) break
            if (tag < 0x10) {
                if (depth != 0) throw IOException("a group inside a collection")
                last = ""
                // Only the first group may be what the question is about.
                if (groups++ == 0 && tag != OPERATION) order.add("no operation")
                continue
            }
            val name = String(ByteArray(input.readUnsignedShort()).also { input.readFully(it) }, Charsets.UTF_8)
            val data = ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
            bytes += name.length + data.size
            if (++count > MOST_VALUES || bytes > MOST_BYTES) throw IOException("too many values")
            when {
                tag == COLLECTION -> if (depth++ == 0 && name.isNotEmpty()) values.getOrPut(name) { ArrayList() }.add(Value(tag, data))
                tag == COLLECTION_END -> depth--
                depth == 0 -> {
                    if (name.isNotEmpty()) last = name
                    if (order.size < 2 && name.isNotEmpty()) order.add(name)
                    if (last.isEmpty()) throw IOException("a value without a name")
                    values.getOrPut(last) { ArrayList() }.add(Value(tag, data))
                }
            }
            if (depth !in 0..8) throw IOException("collections nested wrongly")
        }
        return Request(major, minor, operation, id, values, order)
    }

    /** An answer. [wanted] says which values the computer asked for; null means everything. */
    class Writer(request: Request, status: Int, private val wanted: Set<String>? = null) {
        private val bytes = ByteArrayOutputStream()
        private val out = DataOutputStream(bytes)

        init {
            // The computer's own version, or it may not understand the answer.
            out.writeByte(if (request.major in 1..2) request.major else 1)
            out.writeByte(if (request.major in 1..2) request.minor else 1)
            out.writeShort(status)
            out.writeInt(request.id)
            group(OPERATION)
            one(CHARSET, "attributes-charset", "utf-8")
            one(LANGUAGE, "attributes-natural-language", "en")
        }

        fun group(tag: Int) = apply { out.writeByte(tag) }

        private fun one(tag: Int, name: String, value: Any) {
            out.writeByte(tag)
            out.writeShort(name.length)
            out.writeBytes(name)
            val data: ByteArray = when (value) {
                is Int -> ByteArray(4) { (value ushr (24 - 8 * it)).toByte() }
                is Boolean -> byteArrayOf(if (value) 1 else 0)
                is ByteArray -> value
                else -> value.toString().toByteArray()
            }
            out.writeShort(data.size)
            out.write(data)
        }

        fun has(name: String) = wanted == null || name in wanted

        fun add(tag: Int, name: String, vararg values: Any) = apply {
            if (has(name)) values.forEachIndexed { n, v -> one(tag, if (n == 0) name else "", v) }
        }

        fun none(name: String) = apply { if (has(name)) one(NO_VALUE, name, "") }

        /** The same both ways, in dots for each inch. */
        fun resolutions(name: String, vararg dpi: Int) = add(RESOLUTION, name, *dpi.map { number(it) + number(it) + 3 }.toTypedArray())

        fun range(name: String, from: Int, to: Int) = add(RANGE, name, number(from) + number(to))

        /** Values that belong together. A member is a number, a word, or a collection again. */
        fun collections(name: String, all: List<Map<String, Any>>) = apply {
            if (has(name)) all.forEachIndexed { n, c -> collection(if (n == 0) name else "", c) }
        }

        private fun collection(name: String, members: Map<String, Any>) {
            one(COLLECTION, name, "")
            for ((key, value) in members) {
                one(MEMBER, "", key)
                @Suppress("UNCHECKED_CAST")
                when (value) {
                    is Map<*, *> -> collection("", value as Map<String, Any>)
                    is IntRange -> one(RANGE, "", number(value.first) + number(value.last))
                    is Int -> one(INTEGER, "", value)
                    else -> one(KEYWORD, "", value)
                }
            }
            one(COLLECTION_END, "", "")
        }

        private fun number(value: Int) = ByteArray(4) { (value ushr (24 - 8 * it)).toByte() }

        fun done(): ByteArray {
            out.writeByte(END)
            return bytes.toByteArray()
        }
    }
}
