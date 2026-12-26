// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.print

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** As much of HTTP as printing needs, over a cable instead of a network. */
object Http {
    private const val LONGEST_LINE = 8192
    private const val MOST_LINES = 100

    class Request(val method: String, val path: String, val headers: Map<String, String>, val body: InputStream)

    /** Null at the end of the connection. [out] is needed because some computers wait for a word before they send the body. */
    fun read(input: InputStream, out: OutputStream): Request? {
        var first = line(input) ?: return null
        // An empty line or two between questions is allowed.
        while (first.isEmpty()) first = line(input) ?: return null
        val words = first.split(' ')
        if (words.size != 3 || !words[2].startsWith("HTTP/1.")) throw IOException("not HTTP")
        val headers = HashMap<String, String>()
        while (true) {
            val l = line(input) ?: throw EOFException()
            if (l.isEmpty()) break
            if (headers.size >= MOST_LINES) throw IOException("too many headers")
            val colon = l.indexOf(':')
            if (colon <= 0) throw IOException("a header without a colon")
            headers[l.substring(0, colon).lowercase()] = l.substring(colon + 1).trim()
        }
        if (headers["expect"].equals("100-continue", ignoreCase = true)) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
        }
        val length = headers["content-length"]
        val body = when {
            headers["transfer-encoding"].equals("chunked", ignoreCase = true) -> Chunked(input)
            length == null -> Counted(input, 0)
            else -> Counted(input, length.toLongOrNull()?.takeIf { it >= 0 } ?: throw IOException("a wrong length"))
        }
        return Request(words[0], words[1], headers, body)
    }

    fun answer(out: OutputStream, status: String, type: String, body: ByteArray) {
        val head = "HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-cache\r\nServer: PlugAs\r\n\r\n"
        // In one piece: over a cable every write is a packet of its own.
        out.write(head.toByteArray(Charsets.US_ASCII) + body)
        out.flush()
    }

    private fun line(input: InputStream): String? {
        val out = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (out.isEmpty()) null else throw EOFException()
            if (c == '\n'.code) return out.toString().removeSuffix("\r")
            if (out.length >= LONGEST_LINE) throw IOException("a line without an end")
            out.append(c.toChar())
        }
    }

    /** Ends where the body ends, so that nobody reads into the next question. */
    private class Counted(private val from: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            if (left == 0L) return -1
            val c = from.read()
            if (c < 0) throw EOFException()
            left--
            return c
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left == 0L) return -1
            val n = from.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw EOFException()
            left -= n
            return n
        }
    }

    private class Chunked(private val from: InputStream) : InputStream() {
        private var left = 0L
        private var first = true
        private var over = false

        private fun more(): Boolean {
            if (over) return false
            if (left > 0) return true
            if (!first && line(from) != "") throw IOException("a chunk of the wrong size")
            first = false
            val size = line(from)?.substringBefore(';')?.trim() ?: throw EOFException()
            left = size.toLongOrNull(16)?.takeIf { it >= 0 } ?: throw IOException("a chunk without a size")
            if (left == 0L) {
                over = true
                // What may follow the last chunk is of no use here.
                while (!line(from).isNullOrEmpty()) Unit
            }
            return !over
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!more()) return -1
            val n = from.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw EOFException()
            left -= n
            return n
        }
    }
}
