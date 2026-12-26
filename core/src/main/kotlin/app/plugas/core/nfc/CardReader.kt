// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.nfc

import app.plugas.core.PipeDevice
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** A card that lies against the phone. */
interface Card {
    /** How it introduces itself. */
    val atr: ByteArray

    /** Sends it one command and waits for the answer. */
    @Throws(IOException::class)
    fun exchange(command: ByteArray): ByteArray
}

/**
 * The computer's side of a reader for chip cards (USB class CCID): it hands commands through to the
 * card and the answers back. Runs in the app; the root helper only moves the bytes. See
 * [app.plugas.core.PipeDevice].
 */
class CardReader(private val log: (String) -> Unit, private val changed: () -> Unit, private val send: (ByteArray) -> Unit) : Closeable {
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var open = true
    private val lock = Any()
    private var card: Card? = null

    /** The computer has switched the card on. A new card has to be switched on again. */
    private var powered = false

    /**
     * A card left, and the computer hasn't heard of it. It looks only now and then: a quick swap would look
     * to it like a card that went silent, and it would never try the new one.
     */
    private var left = false

    /** Commands that the present card has answered. */
    @Volatile var answered = 0
        private set

    /** The computer asked for a bank card, and was refused. */
    @Volatile var refused = false
        private set

    private val worker = thread(name = "card-reader", isDaemon = true) { run() }

    /** A message from the root helper. */
    fun heard(data: ByteArray) {
        if (data.isNotEmpty() && data[0] == FROM_COMPUTER) queue.add(data)
    }

    /** Another card, or none. */
    fun put(next: Card?) {
        synchronized(lock) {
            if (card != null) left = true
            card = next
            powered = false
            answered = 0
            if (next != null) refused = false
        }
        changed()
    }

    override fun close() {
        open = false
        worker.interrupt()
    }

    private fun run() {
        var message = ByteArray(0)
        try {
            while (open) {
                val part = queue.take()
                if (part.size == 1) {
                    // The computer starts anew.
                    message = ByteArray(0)
                    synchronized(lock) { powered = false }
                    continue
                }
                send(byteArrayOf(FROM_COMPUTER))
                message += part.copyOfRange(1, part.size)
                if (message.size < HEAD) continue
                val length = int(message, 1)
                if (length < 0 || length > LONGEST) {
                    // There is no way to tell where the next one begins, but it will come alone.
                    log("card reader: a message of $length bytes")
                    message = ByteArray(0)
                    continue
                }
                if (message.size < HEAD + length) continue
                answer(message.copyOf(HEAD + length))
                message = ByteArray(0)
            }
        } catch (_: InterruptedException) {
        }
    }

    /** The rest of an answer that would have filled its last packet. */
    private var rest: ByteArray? = null

    private fun answer(ask: ByteArray) {
        val data = ask.copyOfRange(HEAD, ask.size)
        if (ask[5].toInt() != 0) return reply(ask, SLOT_STATUS, ABSENT or FAILED, BAD_SLOT)
        val (now, on) = synchronized(lock) { card to powered }
        val state = if (now == null || ask[0] == GET_STATUS && synchronized(lock) { left.also { left = false } }) ABSENT else if (on) ACTIVE else SILENT
        if (ask[0] != XFR_BLOCK) rest = null
        when (ask[0]) {
            POWER_ON -> {
                if (now == null) return reply(ask, DATA_BLOCK, ABSENT or FAILED, NO_CARD)
                synchronized(lock) { powered = card === now }
                reply(ask, DATA_BLOCK, ACTIVE, 0, now.atr)
            }
            POWER_OFF -> {
                synchronized(lock) { powered = false }
                reply(ask, SLOT_STATUS, if (now == null) ABSENT else SILENT, 0)
            }
            GET_STATUS, ABORT -> reply(ask, SLOT_STATUS, state, 0)
            XFR_BLOCK -> {
                val more = rest
                rest = null
                when {
                    // The computer fetches the second half.
                    more != null && data.isEmpty() -> reply(ask, DATA_BLOCK, state, 0, more, chain = 2)
                    now == null -> reply(ask, DATA_BLOCK, ABSENT or FAILED, NO_CARD)
                    !on -> reply(ask, DATA_BLOCK, SILENT or FAILED, NO_CARD)
                    else -> pass(ask, now, data)
                }
            }
            // The usual values. A card without contacts has nothing to set.
            GET_PARAMETERS, SET_PARAMETERS, RESET_PARAMETERS -> reply(ask, PARAMETERS, state, 0, byteArrayOf(0x11, 0x10, 0, 0x4D, 0, 0x20, 0), chain = 1)
            else -> reply(ask, SLOT_STATUS, state or FAILED, NOT_SUPPORTED)
        }
    }

    private fun pass(ask: ByteArray, now: Card, command: ByteArray) {
        val said = try {
            if (BankCards.isAskedFor(command)) {
                if (!refused) {
                    refused = true
                    changed()
                }
                NOT_FOUND
            } else now.exchange(command)
        } catch (e: IOException) {
            log("card: ${e.message}")
            // Taken away in the middle. Whoever watches the card says so too, a moment later.
            synchronized(lock) { if (card === now) powered = false }
            return reply(ask, DATA_BLOCK, SILENT or FAILED, MUTE)
        }
        if (answered++ == 0) changed()
        if ((HEAD + said.size) % PipeDevice.SMALLEST_PACKET == 0) {
            rest = said.copyOfRange(said.size - 2, said.size)
            return reply(ask, DATA_BLOCK, ACTIVE, 0, said.copyOf(said.size - 2), chain = 1)
        }
        reply(ask, DATA_BLOCK, ACTIVE, 0, said)
    }

    private fun reply(ask: ByteArray, type: Byte, status: Int, error: Int, data: ByteArray = ByteArray(0), chain: Int = 0) {
        val out = ByteArray(1 + HEAD + data.size)
        out[0] = TO_COMPUTER
        out[1] = type
        for (i in 0..3) out[2 + i] = (data.size ushr (8 * i)).toByte()
        out[6] = ask[5]
        out[7] = ask[6]
        out[8] = status.toByte()
        out[9] = error.toByte()
        out[10] = chain.toByte()
        data.copyInto(out, 1 + HEAD)
        send(out)
    }

    companion object {
        private const val FROM_COMPUTER: Byte = 0
        private const val TO_COMPUTER: Byte = 1
        private const val HEAD = 10
        private const val LONGEST = 65544

        private const val POWER_ON: Byte = 0x62
        private const val POWER_OFF: Byte = 0x63
        private const val GET_STATUS: Byte = 0x65
        private const val XFR_BLOCK: Byte = 0x6F
        private const val GET_PARAMETERS: Byte = 0x6C
        private const val RESET_PARAMETERS: Byte = 0x6D
        private const val SET_PARAMETERS: Byte = 0x61
        private const val ABORT: Byte = 0x72
        private const val DATA_BLOCK: Byte = -128
        private const val SLOT_STATUS: Byte = -127
        private const val PARAMETERS: Byte = -126

        private const val ACTIVE = 0
        private const val SILENT = 1
        private const val ABSENT = 2
        private const val FAILED = 0x40

        private const val NOT_SUPPORTED = 0
        private const val BAD_SLOT = 5
        private const val NO_CARD = 0xFE
        private const val MUTE = 0xFE

        private val NOT_FOUND = byteArrayOf(0x6A, 0x82.toByte())

        private fun int(b: ByteArray, at: Int) = (3 downTo 0).fold(0) { all, i -> (all shl 8) or (b[at + i].toInt() and 0xFF) }

        /** What the reader can do: one slot, whole commands instead of single characters, long ones too. */
        val DESCRIPTOR: ByteArray = run {
            fun le(value: Int, bytes: Int) = ByteArray(bytes) { (value ushr (8 * it)).toByte() }
            byteArrayOf(54, 0x21) + le(0x0110, 2) + byteArrayOf(0, 7) + le(3, 4) +
                le(4000, 4) + le(4000, 4) + byteArrayOf(0) + le(10752, 4) + le(344086, 4) + byteArrayOf(0) +
                // Everything about voltage, clock and speed happens by itself.
                le(254, 4) + le(0, 4) + le(0, 4) + le(0x000400FE, 4) + le(HEAD + LONGEST - 10, 4) +
                byteArrayOf(0xFF.toByte(), 0xFF.toByte()) + le(0, 2) + byteArrayOf(0, 1)
        }

        /** How a card without contacts is introduced to a computer, by the rules of PC/SC. */
        fun atr(about: ByteArray): ByteArray {
            val some = about.copyOf(minOf(about.size, 15))
            val body = byteArrayOf((0x80 or some.size).toByte(), 0x80.toByte(), 0x01) + some
            return byteArrayOf(0x3B) + body + body.fold(0) { x, b -> x xor b.toInt() }.toByte()
        }
    }
}

/**
 * The computer behind the cable may be anyone's, so it gets nothing from a bank card. To read one, a
 * program first has to call its payment part by name.
 */
object BankCards {
    /** How the names of the card companies' programs begin, and the lists in which a card keeps them. */
    private val NAMES = listOf(
        "325041592E5359532E", "315041592E5359532E",
        "A000000003", "A000000004", "A000000005", "A000000010", "A000000025", "A000000029", "A000000042", "A000000065", "A000000098",
        "A000000121", "A000000141", "A000000152", "A000000154", "A000000228", "A000000277", "A000000324", "A000000333", "A000000359", "A000000371", "A000000384",
        "A000000524", "A000000529", "A000000615", "A000000658", "A000000672", "A000000677", "A000000727", "A000000732", "D276000025", "D578000002",
    ).map { hex -> ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() } }

    fun isAskedFor(command: ByteArray): Boolean {
        // "Select" by name, on any channel. Beginnings count too: a card finds the rest.
        if (command.size < 6 || command[1] != 0xA4.toByte() || command[2].toInt() and 4 == 0) return false
        val long = command[4].toInt() == 0 && command.size > 7
        val from = if (long) 7 else 5
        val length = if (long) (command[5].toInt() and 0xFF) * 256 + (command[6].toInt() and 0xFF) else command[4].toInt() and 0xFF
        val name = command.copyOfRange(from, minOf(command.size, from + length))
        return name.isNotEmpty() && NAMES.any { n -> minOf(n.size, name.size).let { some -> n.copyOf(some).contentEquals(name.copyOf(some)) } }
    }
}

/**
 * What programs for PC/SC readers ask of simple cards that know no commands of their own: their number,
 * and reading their pages. Nothing here writes, and nothing opens a protected card.
 */
class SimpleCard(override val atr: ByteArray, private val number: ByteArray, private val about: ByteArray?, private val readPages: ((Int) -> ByteArray)?) : Card {
    override fun exchange(command: ByteArray): ByteArray {
        if (command.size < 4 || command[0] != 0xFF.toByte()) return byteArrayOf(0x6E, 0)
        val p1 = command[2].toInt() and 0xFF
        val p2 = command[3].toInt() and 0xFF
        val wanted = command.getOrNull(4)?.let { it.toInt() and 0xFF } ?: 0
        return when (command[1]) {
            0xCA.toByte() -> give(if (p1 == 0) number else about, wanted)
            0xB0.toByte() -> {
                val read = readPages ?: return byteArrayOf(0x6A, 0x81.toByte())
                val length = if (wanted == 0) 16 else wanted
                var out = ByteArray(0)
                var page = p1 * 256 + p2
                // Four bytes in a page, and four pages at once.
                while (out.size < length) {
                    if (page > 0xFF) return byteArrayOf(0x6A, 0x82.toByte())
                    val some = read(page)
                    // A no instead of sixteen bytes: the end of the card, or a part that is locked.
                    if (some.size < 16) return if (out.isEmpty()) byteArrayOf(0x6A, 0x82.toByte()) else break
                    out += some.copyOf(16)
                    page += 4
                }
                out.copyOf(minOf(length, out.size)) + OK
            }
            // Loading keys, opening and writing: not with this reader.
            else -> byteArrayOf(0x6A, 0x81.toByte())
        }
    }

    companion object {
        private val OK = byteArrayOf(0x90.toByte(), 0)

        /** The introduction that PC/SC sets for these: which standard, and which card if that is known. */
        fun atr(standard: Int, card: Int): ByteArray = CardReader.atr(
            byteArrayOf(0x80.toByte(), 0x4F, 0x0C, 0xA0.toByte(), 0, 0, 3, 6, standard.toByte(), 0, card.toByte(), 0, 0, 0, 0))

        fun give(data: ByteArray?, wanted: Int): ByteArray = when {
            data == null -> byteArrayOf(0x6A, 0x81.toByte())
            wanted in 1 until data.size -> byteArrayOf(0x6C, data.size.toByte())
            // Longer than there is: filled up, with a warning, as readers do.
            wanted > data.size -> data + ByteArray(wanted - data.size) + byteArrayOf(0x62, 0x82.toByte())
            else -> data + OK
        }
    }
}
