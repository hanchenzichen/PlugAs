// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.nfc

import java.io.ByteArrayOutputStream

/** What a phone or reader that touches us wants, taken apart. Null for what can't be a command. */
class Apdu private constructor(val cla: Int, val ins: Int, val p1: Int, val p2: Int, val data: ByteArray, /** How much may come back. */ val most: Int) {
    val isSelect get() = cla == 0x00 && ins == 0xA4

    companion object {
        val OK = status(0x9000)
        val NOT_FOUND = status(0x6A82)
        val BAD_LENGTH = status(0x6700)
        val BAD_COMMAND = status(0x6D00)
        val BAD_CLASS = status(0x6E00)
        val BAD_PLACE = status(0x6B00)
        val NOT_NOW = status(0x6985)

        fun status(code: Int) = byteArrayOf((code shr 8).toByte(), code.toByte())

        fun parse(b: ByteArray): Apdu? {
            if (b.size < 4) return null
            fun at(i: Int) = b[i].toInt() and 0xFF
            fun make(from: Int, size: Int, most: Int) = Apdu(at(0), at(1), at(2), at(3), b.copyOfRange(from, from + size), most)
            val rest = b.size - 5
            if (rest < 0) return make(4, 0, 0)
            val short = at(4)
            if (rest == 0) return make(5, 0, if (short == 0) 256 else short)
            if (short != 0) return when (rest) {
                short -> make(5, short, 0)
                short + 1 -> make(5, short, if (at(b.size - 1) == 0) 256 else at(b.size - 1))
                else -> null
            }
            // The long form: a zero, then two bytes for each length.
            if (rest < 2) return null
            val long = at(5) shl 8 or at(6)
            fun most(i: Int) = (at(i) shl 8 or at(i + 1)).let { if (it == 0) 65536 else it }
            return when (rest) {
                2 -> make(7, 0, most(5))
                2 + long -> make(7, long, 0)
                4 + long -> make(7, long, most(7 + long))
                else -> null
            }
        }
    }
}

/**
 * A tag that can only be read: the "Type 4 Tag" of the NFC Forum, which every phone with NFC reads
 * without an app. It holds [message] and says nothing else, whatever it is asked.
 */
class Tag(message: ByteArray) {
    private val file = byteArrayOf((message.size shr 8).toByte(), message.size.toByte()) + message
    private var open: ByteArray? = null
    private var chosen = false

    /** The other end has read the last byte of what we have. */
    var read = false
        private set

    init {
        require(message.size <= MOST) { "too long" }
    }

    /** It says where the message lies, how long it can be, that all may read it and nobody may write. */
    private val about = byteArrayOf(
        0x00, 0x0F, 0x20, 0x00, BLOCK.toByte(), 0x00, BLOCK.toByte(),
        0x04, 0x06, 0xE1.toByte(), 0x04, (file.size shr 8).toByte(), file.size.toByte(), 0x00, 0xFF.toByte(),
    )

    fun answer(command: ByteArray): ByteArray {
        val a = Apdu.parse(command) ?: return Apdu.BAD_LENGTH
        if (a.cla != 0) return Apdu.BAD_CLASS
        return when (a.ins) {
            0xA4 -> select(a)
            0xB0 -> read(a)
            0xD6 -> Apdu.NOT_NOW
            else -> Apdu.BAD_COMMAND
        }
    }

    private fun select(a: Apdu): ByteArray {
        if (a.p1 == 0x04) {
            chosen = a.data.contentEquals(NAME)
            open = null
            return if (chosen) Apdu.OK else Apdu.NOT_FOUND
        }
        if (!chosen || a.p1 != 0x00 || a.data.size != 2) return Apdu.NOT_FOUND
        open = when ((a.data[0].toInt() and 0xFF shl 8) or (a.data[1].toInt() and 0xFF)) {
            0xE103 -> about
            0xE104 -> file
            else -> return Apdu.NOT_FOUND
        }
        return Apdu.OK
    }

    private fun read(a: Apdu): ByteArray {
        val from = open ?: return Apdu.NOT_NOW
        val at = a.p1 shl 8 or a.p2
        if (at > from.size) return Apdu.BAD_PLACE
        val n = minOf(a.most, BLOCK, from.size - at)
        if (from === file && n > 0 && at + n == file.size) read = true
        return from.copyOfRange(at, at + n) + Apdu.OK
    }

    companion object {
        /** The name under which every tag of this kind is found. */
        val NAME = byteArrayOf(0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01)

        /** A little less than fits, because some readers count the end of an answer too. */
        private const val BLOCK = 0xF6

        /** Far more than anyone types, and still read in under a second. */
        const val MOST = 8000
    }
}

/** Records the way tags hold them (NDEF). */
object Ndef {
    /** The beginnings of an address that take one byte, by their number. */
    private val SHORT = listOf(
        "", "http://www.", "https://www.", "http://", "https://", "tel:", "mailto:",
    )

    class Record(val kind: Int, val type: String, val body: ByteArray)

    fun uri(address: String): Record {
        val i = SHORT.indices.filter { address.startsWith(SHORT[it]) }.maxByOrNull { SHORT[it].length } ?: 0
        return Record(1, "U", byteArrayOf(i.toByte()) + address.substring(SHORT[i].length).toByteArray(Charsets.UTF_8))
    }

    fun mime(type: String, body: ByteArray) = Record(2, type, body)

    fun message(records: List<Record>): ByteArray = ByteArrayOutputStream().apply {
        for ((i, r) in records.withIndex()) {
            val small = r.body.size < 256
            write((if (i == 0) 0x80 else 0) or (if (i == records.size - 1) 0x40 else 0) or (if (small) 0x10 else 0) or r.kind)
            write(r.type.length)
            if (!small) for (s in listOf(24, 16)) write(r.body.size shr s)
            if (!small) write(r.body.size shr 8)
            write(r.body.size)
            write(r.type.toByteArray(Charsets.US_ASCII))
            write(r.body, 0, r.body.size)
        }
    }.toByteArray()
}

/** What the user gives away. Everything left out stays out: nothing is taken from the phone by itself. */
sealed class Gift {
    abstract fun records(): List<Ndef.Record>
    fun message() = Ndef.message(records())

    class Link(val address: String) : Gift() {
        override fun records() = listOf(Ndef.uri(address))
    }

    class Card(val name: String, val phone: String = "", val mail: String = "", val work: String = "", val site: String = "") : Gift() {
        override fun records(): List<Ndef.Record> {
            val card = StringBuilder("BEGIN:VCARD\r\nVERSION:3.0\r\n")
            fun line(key: String, value: String) {
                if (value.isNotEmpty()) card.append(key).append(':').append(value).append("\r\n")
            }
            line("N", ";" + escape(name) + ";;;")
            line("FN", escape(name))
            line("ORG", escape(work))
            line("TEL;TYPE=CELL", phone)
            line("EMAIL", escape(mail))
            line("URL", site)
            card.append("END:VCARD\r\n")
            // An iPhone reads no card, only the first address, so it gets the best one there is.
            val first = when {
                site.isNotEmpty() -> site
                phone.isNotEmpty() -> "tel:$phone"
                mail.isNotEmpty() -> "mailto:$mail"
                else -> null
            }
            return listOfNotNull(Ndef.mime("text/vcard", card.toString().toByteArray(Charsets.UTF_8)), first?.let { Ndef.uri(it) })
        }

        private fun escape(s: String) = s.replace("\\", "\\\\").replace(",", "\\,").replace(";", "\\;")
    }

    companion object {
        /** What was typed, made into an address that opens; null if it can't be one. */
        fun link(typed: String): String? {
            val t = typed.trim()
            if (t.isEmpty() || t.length > 2000 || t.any { it <= ' ' || it == '\u007f' }) return null
            val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):(?!\\d+(/|$))").find(t)?.groupValues?.get(1)?.lowercase(java.util.Locale.ROOT)
            if (scheme != null) return t.takeIf { scheme in setOf("http", "https", "tel", "mailto", "sms", "geo") && t.length > scheme.length + 1 && !t.endsWith("://") }
            val host = t.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
            return if (host.contains('.') && !host.contains('@') && !host.startsWith(".") && !host.endsWith(".")) "https://$t" else null
        }

        /** Null if it can't be dialled. */
        fun phone(typed: String): String? = typed.filter { it !in " -()\u00a0" }.takeIf { it.matches(Regex("\\+?[0-9*#]{2,20}")) }

        fun mail(typed: String): String? = typed.trim().takeIf { it.matches(Regex("[^\\s@<>\"?&]{1,64}@[^\\s@<>\"?&]+\\.[^\\s@<>\"?&]{2,}")) }

        /** One line of text, without what would start another line of the card. */
        fun words(typed: String): String = typed.filter { !it.isISOControl() }.trim().take(100)
    }
}
