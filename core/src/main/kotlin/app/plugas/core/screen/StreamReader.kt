// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.screen

/**
 * Takes the packets of a wireless screen apart: numbered packets (RTP) carry pieces of a television
 * stream (MPEG-TS), and that carries whole pictures in H.264 and plain sound. All of it comes from
 * the other end, so every length is checked. One thread only.
 */
class StreamReader(private val events: Events) {
    interface Events {
        /** One whole picture. [key] is one that needs no other. [micros] is its time by the computer's clock. */
        fun onPicture(data: ByteArray, micros: Long, key: Boolean)

        /** Two ears, 48000 a second, signed 16 bit, lowest byte first. */
        fun onSound(data: ByteArray, micros: Long)

        /** Something was lost, so the next pictures make no sense until a fresh one comes. */
        fun onLoss()
    }

    // Packets that arrived before their turn, by the lowest bits of their number.
    private val early = arrayOfNulls<ByteArray>(WINDOW)
    private var next = -1
    private var waiting = 0

    /** Packets that never came. */
    var lost = 0
        private set

    private var tablePid = -1
    private val video = Assembler(VIDEO_LIMIT, ::picture)
    private val sound = Assembler(SOUND_LIMIT, ::sound)

    /** Pictures are held back until one comes that needs no other. */
    private var broken = true

    fun packet(data: ByteArray, length: Int) {
        if (length < 12 || data[0].toInt() and 0xC0 != 0x80 || data[1].toInt() and 0x7F != TELEVISION) return
        val number = u16(data, 2)
        if (next < 0) next = number
        // How far ahead of its turn, in a circle of 65536
        val ahead = (number - next) and 0xFFFF
        if (ahead >= 0x8000) return
        if (ahead >= WINDOW) {
            // Far too much is missing. Nothing that is still waiting would help.
            for (i in 0 until WINDOW) if (early[(next + i) % WINDOW] != null) deliver(next + i)
            gap(ahead)
            next = number
        }
        val at = number % WINDOW
        if (early[at] == null) waiting++
        early[at] = data.copyOf(length)
        while (early[next % WINDOW] != null) step()
        // The missing one is given up when enough others have overtaken it.
        while (waiting > PATIENCE) {
            step()
            while (early[next % WINDOW] != null) step()
        }
    }

    private fun step() {
        deliver(next)
        next = (next + 1) and 0xFFFF
    }

    private fun deliver(number: Int) {
        val at = (number and 0xFFFF) % WINDOW
        val data = early[at] ?: return gap(1)
        early[at] = null
        waiting--
        var from = 12 + (data[0].toInt() and 0x0F) * 4
        if (data[0].toInt() and 0x10 != 0) {
            if (from + 4 > data.size) return
            from += 4 + u16(data, from + 2) * 4
        }
        val to = data.size - if (data[0].toInt() and 0x20 != 0) data.last().toInt() and 0xFF else 0
        while (from + PIECE <= to) {
            piece(data, from)
            from += PIECE
        }
    }

    private fun gap(count: Int) {
        if (count <= 0) return
        lost += count
        video.drop()
        sound.drop()
        lose()
    }

    private fun lose() {
        broken = true
        events.onLoss()
    }

    /** One piece of 188 bytes. */
    private fun piece(d: ByteArray, at: Int) {
        if (d[at] != 0x47.toByte()) return
        val begins = d[at + 1].toInt() and 0x40 != 0
        val pid = u16(d, at + 1) and 0x1FFF
        val control = d[at + 3].toInt()
        if (control and 0x10 == 0) return
        var from = at + 4
        var padded = false
        if (control and 0x20 != 0) {
            val length = d[from].toInt() and 0xFF
            // Beside the clock there is only padding, and that only stands in the last piece of something.
            padded = length > if (length > 0 && d[from + 1].toInt() and 0x10 != 0) 7 else 1
            from += 1 + length
        }
        val to = at + PIECE
        if (from >= to) return
        when (pid) {
            0 -> if (begins) programs(d, from, to)
            tablePid -> if (begins) streams(d, from, to)
            video.pid -> video.add(d, from, to, begins, padded)
            sound.pid -> sound.add(d, from, to, begins, padded)
        }
    }

    /** The list of programs: only where the list of streams is matters. */
    private fun programs(d: ByteArray, begin: Int, limit: Int) {
        val from = begin + 1 + (d[begin].toInt() and 0xFF)
        if (from + 12 <= limit && d[from] == 0.toByte()) tablePid = u16(d, from + 10) and 0x1FFF
    }

    private fun streams(d: ByteArray, begin: Int, limit: Int) {
        val from = begin + 1 + (d[begin].toInt() and 0xFF)
        if (from + 12 > limit || d[from] != 2.toByte()) return
        val end = minOf(limit, from + 3 + (u16(d, from + 1) and 0xFFF) - 4)
        var at = from + 12 + (u16(d, from + 10) and 0xFFF)
        while (at + 5 <= end) {
            val pid = u16(d, at + 1) and 0x1FFF
            when (d[at].toInt() and 0xFF) {
                0x1B -> video.pid = pid
                0x83 -> sound.pid = pid
            }
            at += 5 + (u16(d, at + 3) and 0xFFF)
        }
    }

    private fun picture(d: ByteArray, from: Int, to: Int, micros: Long) {
        val key = isKey(d, from, to)
        if (key) broken = false
        if (!broken) events.onPicture(d.copyOfRange(from, to), micros, key)
    }

    /** Four bytes about the sound, then the numbers with the highest byte first. */
    private fun sound(d: ByteArray, from: Int, to: Int, micros: Long) {
        val out = ByteArray((to - from - 4) / 4 * 4)
        if (out.isEmpty()) return
        for (i in out.indices step 2) {
            out[i] = d[from + 4 + i + 1]
            out[i + 1] = d[from + 4 + i]
        }
        events.onSound(out, micros)
    }

    /** Puts the pieces of one picture or one block of sound together. */
    private class Assembler(private val limit: Int, private val done: (ByteArray, Int, Int, Long) -> Unit) {
        var pid = -1
        private var data = ByteArray(64 * 1024)
        private var size = 0
        private var running = false

        fun drop() {
            running = false
            size = 0
        }

        fun add(d: ByteArray, from: Int, to: Int, begins: Boolean, last: Boolean) {
            if (begins) {
                finish()
                running = true
            }
            if (!running) return
            val more = to - from
            if (size + more > limit) return drop()
            if (size + more > data.size) data = data.copyOf(minOf(limit, maxOf(data.size * 2, size + more)))
            System.arraycopy(d, from, data, size, more)
            size += more
            // Small ones say how long they are. Large ones end with padding, or when the next one begins.
            val said = if (size >= 6) u16(data, 4) else 0
            if (if (said > 0) size >= said + 6 else last && size > 9) finish()
        }

        private fun finish() {
            val length = size
            val whole = running
            drop()
            if (!whole || length < 9 || data[0] != 0.toByte() || data[1] != 0.toByte() || data[2] != 1.toByte()) return
            val said = u16(data, 4)
            if (said > 0 && length < said + 6) return
            val from = 9 + (data[8].toInt() and 0xFF)
            val to = if (said > 0) said + 6 else length
            if (from >= to) return
            var micros = -1L
            if (data[7].toInt() and 0x80 != 0 && from >= 14) {
                val clock = (data[9].toLong() and 0x0E shl 29) or (u16(data, 10).toLong() and 0xFFFE shl 14) or (u16(data, 12).toLong() ushr 1)
                micros = clock * 100 / 9
            }
            done(data, from, to, micros)
        }
    }

    companion object {
        private const val TELEVISION = 33
        private const val PIECE = 188
        private const val WINDOW = 256
        private const val PATIENCE = 24
        private const val VIDEO_LIMIT = 4 * 1024 * 1024
        private const val SOUND_LIMIT = 64 * 1024

        private fun u16(d: ByteArray, at: Int) = (d[at].toInt() and 0xFF shl 8) or (d[at + 1].toInt() and 0xFF)

        /** Whether a picture needs no other: it has a part of type 5. */
        fun isKey(d: ByteArray, from: Int, to: Int): Boolean {
            var i = from
            while (i + 3 < to) {
                if (d[i + 2].toInt() and 0xFF > 1) i += 3
                else if (d[i] == 0.toByte() && d[i + 1] == 0.toByte() && d[i + 2] == 1.toByte()) {
                    when (d[i + 3].toInt() and 0x1F) {
                        5 -> return true
                        1 -> return false
                    }
                    i += 3
                } else i++
            }
            return false
        }
    }
}
