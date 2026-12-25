// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.screen

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One message of the text protocol in which the computer and a wireless screen agree on the picture. */
class Rtsp(val first: String, val headers: Map<String, String>, val body: String) {
    val isAnswer get() = first.startsWith("RTSP/")
    val method get() = first.substringBefore(' ')
    val target get() = first.split(' ').getOrElse(1) { "" }
    val status get() = if (isAnswer) first.split(' ').getOrNull(1)?.toIntOrNull() ?: 0 else 0
    operator fun get(name: String): String? = headers[name.lowercase()]

    /** The body's lines as "name: value". A name alone, as in a question, has an empty value. */
    val lines: Map<String, String> get() = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        .associate { it.substringBefore(':').trim() to it.substringAfter(':', "").trim() }

    companion object {
        private const val LINE = 4096
        private const val HEADERS = 64
        private const val BODY = 64 * 1024

        /** Null at the end of the connection. The other end is a stranger, so everything has a limit. */
        fun read(input: InputStream): Rtsp? {
            var first = line(input) ?: return null
            // Empty lines between messages are allowed.
            var skipped = 0
            while (first.isEmpty()) {
                if (++skipped > HEADERS) throw IOException("nothing but empty lines")
                first = line(input) ?: return null
            }
            val headers = HashMap<String, String>()
            while (true) {
                val l = line(input) ?: throw EOFException()
                if (l.isEmpty()) break
                if (headers.size >= HEADERS) throw IOException("too many headers")
                headers[l.substringBefore(':').trim().lowercase()] = l.substringAfter(':', "").trim()
            }
            val length = headers["content-length"]?.let { it.toIntOrNull() ?: -1 } ?: 0
            if (length !in 0..BODY) throw IOException("body of $length bytes")
            val body = ByteArray(length)
            var have = 0
            while (have < length) {
                val n = input.read(body, have, length - have)
                if (n < 0) throw EOFException()
                have += n
            }
            return Rtsp(first, headers, String(body, Charsets.UTF_8))
        }

        private fun line(input: InputStream): String? {
            val b = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) return if (b.isEmpty()) null else throw EOFException()
                if (c == '\n'.code) return b.toString()
                if (c != '\r'.code) b.append(c.toChar())
                if (b.length > LINE) throw IOException("line too long")
            }
        }

        fun write(output: OutputStream, first: String, headers: List<Pair<String, String>>, body: String = "") {
            val bytes = body.toByteArray(Charsets.UTF_8)
            val text = StringBuilder(first).append("\r\n")
            for ((name, value) in headers) text.append(name).append(": ").append(value).append("\r\n")
            if (bytes.isNotEmpty()) text.append("Content-Type: text/parameters\r\nContent-Length: ").append(bytes.size).append("\r\n")
            text.append("\r\n")
            synchronized(output) {
                output.write(text.toString().toByteArray(Charsets.UTF_8) + bytes)
                output.flush()
            }
        }
    }
}
