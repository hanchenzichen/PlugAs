// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.key

import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/**
 * How a security key talks over USB: messages cut into packets of 64 bytes, and channels, so that
 * several programs on the computer can use it one after the other.
 *
 * [heard] never waits. The answer is worked out on a thread of its own, because somebody has to put a
 * finger on the phone meanwhile, and the computer is told ten times a second that it goes on.
 */
class KeyHid(private val brain: Brain, private val send: (ByteArray) -> Unit) {
    /** What the messages mean. */
    interface Brain {
        /** May wait for the user, but not once [stop] is set. Never throws. */
        fun answer(request: ByteArray, stop: Stop): ByteArray

        /** True while it waits for the user and not for the phone. */
        val waiting: Boolean
    }

    /** Set, from any thread, when nobody wants the answer any more. Whoever waits looks at it often. */
    class Stop {
        @Volatile var now = false
    }

    private class Message(val channel: Int, val command: Int, val size: Int) {
        val data = ByteArray(size)
        var have = 0
        var next = 0
        var touched = System.nanoTime()
    }

    /** One request being worked on. */
    private class Work(val channel: Int) {
        val stop = Stop()
    }

    private val random = SecureRandom()
    private val channels = LinkedHashSet<Int>()
    private var coming: Message? = null
    private var work: Work? = null
    private val jobs = LinkedBlockingQueue<Runnable>()

    @Volatile private var open = true
    private val worker = thread(name = "key", isDaemon = true) { while (open) jobs.take().run() }
    private val clock = thread(name = "key-clock", isDaemon = true) {
        try {
            while (open) {
                Thread.sleep(TICK)
                tick()
            }
        } catch (_: InterruptedException) {
        }
    }

    /** Unplugged. Whatever is being asked is no longer asked. */
    fun close() {
        open = false
        synchronized(this) {
            forget()
            coming = null
        }
        jobs.offer(Runnable {})
        clock.interrupt()
    }

    /** The computer is gone or starts anew. Its channels are gone with it. */
    fun reset() = synchronized(this) {
        channels.clear()
        coming = null
        forget()
    }

    /** What is being worked on has no one to answer to any more. */
    private fun forget() {
        work?.stop?.now = true
        work = null
    }

    fun heard(packet: ByteArray) {
        if (packet.size == PACKET && open) synchronized(this) { take(packet) }
    }

    private fun take(p: ByteArray) {
        val channel = int(p, 0)
        val first = p[4].toInt() and 0xFF
        if (first and 0x80 == 0) return more(channel, first, p)
        val command = first and 0x7F
        val size = (p[5].toInt() and 0xFF shl 8) or (p[6].toInt() and 0xFF)
        if (channel == 0 || channel != ALL && channel !in channels || channel == ALL && command != INIT) return error(channel, BAD_CHANNEL)
        if (command == INIT) {
            if (size != NONCE) return error(channel, BAD_LENGTH)
            // On a channel in use it means: forget what we talked about.
            if (work?.channel == channel) forget()
            if (coming?.channel == channel) coming = null
            return greet(channel, p.copyOfRange(7, 7 + NONCE))
        }
        if (command == CANCEL) {
            // The request itself is still answered, with the news that it was cancelled.
            if (work?.channel == channel) work?.stop?.now = true
            return
        }
        val busyWith = coming?.channel ?: work?.channel
        if (busyWith != null) {
            // A new message in the middle of the last one is a mistake. From somebody else it is too early.
            if (coming?.channel == channel) {
                coming = null
                error(channel, BAD_SEQUENCE)
            } else {
                error(channel, BUSY)
            }
            return
        }
        if (size > MOST) return error(channel, BAD_LENGTH)
        val message = Message(channel, command, size)
        message.have = minOf(size, PACKET - 7)
        System.arraycopy(p, 7, message.data, 0, message.have)
        if (message.have == size) whole(message) else coming = message
    }

    private fun more(channel: Int, number: Int, p: ByteArray) {
        val m = coming ?: return
        if (m.channel != channel) return
        if (number != m.next) {
            coming = null
            return error(channel, BAD_SEQUENCE)
        }
        m.next++
        m.touched = System.nanoTime()
        val n = minOf(m.size - m.have, PACKET - 5)
        System.arraycopy(p, 5, m.data, m.have, n)
        m.have += n
        if (m.have == m.size) {
            coming = null
            whole(m)
        }
    }

    private fun whole(m: Message) {
        when (m.command) {
            PING -> say(m.channel, PING, m.data)
            CBOR -> {
                if (m.size == 0) return error(m.channel, BAD_LENGTH)
                val mine = Work(m.channel).also { work = it }
                jobs.offer(Runnable {
                    val answer = brain.answer(m.data, mine.stop)
                    synchronized(this) {
                        if (work === mine) {
                            say(m.channel, CBOR, answer)
                            work = null
                        }
                    }
                })
            }
            else -> error(m.channel, BAD_COMMAND)
        }
    }

    private fun greet(channel: Int, nonce: ByteArray) {
        var fresh = channel
        if (channel == ALL) {
            do fresh = random.nextInt() while (fresh == 0 || fresh == ALL || fresh in channels)
            // Programs never say goodbye. The oldest channel nobody uses now makes room.
            if (channels.size >= CHANNELS) channels.firstOrNull { it != work?.channel && it != coming?.channel }?.let { channels.remove(it) }
            channels.add(fresh)
        }
        // Version 2 of this protocol, then our own, then: only the newer kind of messages.
        say(channel, INIT, nonce + bytes(fresh) + byteArrayOf(2, 1, 0, 0, (CAN_CBOR or NO_OLD).toByte()))
    }

    private fun tick() = synchronized(this) {
        coming?.let { m ->
            if (System.nanoTime() - m.touched > SLOW_NANOS) {
                coming = null
                error(m.channel, TOO_SLOW)
            }
        }
        work?.let { say(it.channel, KEEPALIVE, byteArrayOf(if (brain.waiting) 2 else 1)) }
        Unit
    }

    private fun error(channel: Int, code: Int) = say(channel, ERROR, byteArrayOf(code.toByte()))

    private fun say(channel: Int, command: Int, data: ByteArray) {
        val first = ByteArray(PACKET)
        System.arraycopy(bytes(channel), 0, first, 0, 4)
        first[4] = (command or 0x80).toByte()
        first[5] = (data.size shr 8).toByte()
        first[6] = data.size.toByte()
        var at = minOf(data.size, PACKET - 7)
        System.arraycopy(data, 0, first, 7, at)
        send(first)
        var number = 0
        while (at < data.size) {
            val p = ByteArray(PACKET)
            System.arraycopy(bytes(channel), 0, p, 0, 4)
            p[4] = number++.toByte()
            val n = minOf(data.size - at, PACKET - 5)
            System.arraycopy(data, at, p, 5, n)
            at += n
            send(p)
        }
    }

    companion object {
        const val PACKET = 64

        /** The most a message can hold: a first packet and 128 more. */
        const val MOST = PACKET - 7 + 128 * (PACKET - 5)

        const val PING = 0x01
        const val INIT = 0x06
        const val CBOR = 0x10
        const val CANCEL = 0x11
        const val KEEPALIVE = 0x3B
        const val ERROR = 0x3F

        const val BAD_COMMAND = 0x01
        const val BAD_LENGTH = 0x03
        const val BAD_SEQUENCE = 0x04
        const val TOO_SLOW = 0x05
        const val BUSY = 0x06
        const val BAD_CHANNEL = 0x0B

        const val ALL = -1
        private const val NONCE = 8
        private const val CAN_CBOR = 4
        private const val NO_OLD = 8
        private const val CHANNELS = 64
        private const val TICK = 100L
        private const val SLOW_NANOS = 500_000_000L

        fun int(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF shl 24) or (b[at + 1].toInt() and 0xFF shl 16) or
            (b[at + 2].toInt() and 0xFF shl 8) or (b[at + 3].toInt() and 0xFF)

        fun bytes(n: Int) = byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    }
}
