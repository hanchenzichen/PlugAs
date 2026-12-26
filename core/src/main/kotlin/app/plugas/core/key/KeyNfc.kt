// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.key

import app.plugas.core.nfc.Apdu
import java.io.ByteArrayOutputStream
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/**
 * How a security key talks when a reader or another phone touches it. Long messages come and go in
 * parts. While the user looks and puts the finger on, a reader that knows how is told to ask again,
 * and any other simply waits.
 */
class KeyNfc(private val brain: KeyHid.Brain, private val send: (ByteArray) -> Unit) {
    /** One request being worked on. */
    private class Work(val asksAgain: Boolean) {
        val stop = KeyHid.Stop()
        var answer: ByteArray? = null
    }

    private var chosen = false
    private val coming = ByteArrayOutputStream()
    private var work: Work? = null

    /** What of the last answer is still to be fetched. */
    private var rest = ByteArray(0)
    private val jobs = LinkedBlockingQueue<Runnable>()
    @Volatile private var open = true
    private val worker = thread(name = "key-nfc", isDaemon = true) { while (open) jobs.take().run() }

    /** The other end is out of reach, or picked something else. The user need not answer any more. */
    fun gone() = synchronized(this) {
        chosen = false
        coming.reset()
        rest = ByteArray(0)
        work?.stop?.now = true
        work = null
    }

    fun close() {
        open = false
        gone()
        jobs.offer(Runnable {})
    }

    /** Never waits. The answer goes to [send], now or later. */
    fun heard(command: ByteArray) = synchronized(this) {
        take(command)?.let { send(it) } ?: Unit
    }

    private fun take(command: ByteArray): ByteArray? {
        val a = Apdu.parse(command) ?: return Apdu.BAD_LENGTH
        if (a.isSelect) {
            gone()
            chosen = a.p1 == 0x04 && a.data.contentEquals(NAME)
            return if (chosen) VERSION + Apdu.OK else Apdu.NOT_FOUND
        }
        if (!chosen) return Apdu.NOT_NOW
        val more = a.cla and 0x10 != 0
        return when (a.cla and 0x10.inv()) {
            0x00 -> if (a.ins == 0xC0) part(a.most) else Apdu.BAD_COMMAND
            0x80 -> when (a.ins) {
                MESSAGE -> {
                    rest = ByteArray(0)
                    if (coming.size() + a.data.size > KeyHid.MOST) {
                        coming.reset()
                        return Apdu.BAD_LENGTH
                    }
                    coming.write(a.data, 0, a.data.size)
                    if (more) return Apdu.OK
                    val all = coming.toByteArray()
                    coming.reset()
                    if (all.isEmpty()) Apdu.BAD_LENGTH else begin(all, a.p1 and 0x80 != 0, a.most)
                }
                AGAIN -> {
                    val w = work ?: return Apdu.NOT_NOW
                    if (a.p1 == 0x11) w.stop.now = true
                    val done = w.answer ?: return alive()
                    work = null
                    rest = done
                    part(a.most)
                }
                else -> Apdu.BAD_COMMAND
            }
            else -> Apdu.BAD_CLASS
        }
    }

    private fun alive() = byteArrayOf(if (brain.waiting) 2 else 1) + Apdu.status(0x9100)

    private fun begin(request: ByteArray, asksAgain: Boolean, most: Int): ByteArray? {
        work?.stop?.now = true
        val mine = Work(asksAgain).also { work = it }
        jobs.offer(Runnable {
            val answer = brain.answer(request, mine.stop)
            synchronized(this) {
                if (work !== mine) return@synchronized
                mine.answer = answer
                if (!mine.asksAgain) {
                    work = null
                    rest = answer
                    send(part(most))
                }
            }
        })
        return if (asksAgain) alive() else null
    }

    /** As much as the other end takes at once. It fetches what is left. */
    private fun part(most: Int): ByteArray {
        val n = minOf(rest.size, if (most == 0) 256 else most)
        val now = rest.copyOf(n)
        rest = rest.copyOfRange(n, rest.size)
        return now + if (rest.isEmpty()) Apdu.OK else byteArrayOf(0x61, (if (rest.size > 255) 0 else rest.size).toByte())
    }

    companion object {
        /** The name of every FIDO key. */
        val NAME = byteArrayOf(0xA0.toByte(), 0x00, 0x00, 0x06, 0x47, 0x2F, 0x00, 0x01)
        private val VERSION = "FIDO_2_0".toByteArray(Charsets.US_ASCII)
        private const val MESSAGE = 0x10
        private const val AGAIN = 0x11
    }
}
