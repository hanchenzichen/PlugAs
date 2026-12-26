// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.screen

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * One computer that shows its picture on this phone. Everything it sends comes in through [heard] in the
 * blocks of `native/plugscreen.c` and is only looked at here, in the app, which has neither root nor a
 * network. [send] takes what goes back.
 */
class ScreenSession(name: String, best: ScreenMode, upright: List<ScreenSize>, touch: Boolean, private val send: (ByteArray) -> Unit, private val events: Events) {
    interface Events {
        /** Called once. */
        fun onPlaying()
        fun onMode(size: ScreenSize?)

        /** See [WfdSink.Events]. May come more than once, and before the picture. */
        fun onTouch(way: TouchWay?)

        /** See [StreamReader.Events]. On a thread of its own, which may take its time: old pictures are then left out. */
        fun onPicture(data: ByteArray, micros: Long, key: Boolean)
        fun onSound(data: ByteArray, micros: Long)

        /** Called once, last. */
        fun onEnd(why: String)
    }

    private val talk = Pipe()
    private val packets = ArrayBlockingQueue<ByteArray>(QUEUE)

    /** What came last and is not a whole block yet. */
    private var rest = ByteArray(0)
    @Volatile private var ended = false
    private var lastAsked = 0L

    /** When something came last. A computer has to ask now and then whether the screen is still there. */
    @Volatile private var lastHeard = System.nanoTime()

    private val sink = WfdSink(talk, object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()))
        override fun write(b: ByteArray) = send(b)
        override fun write(b: ByteArray, off: Int, len: Int) = send(b.copyOfRange(off, off + len))
    }, name, best, PORT, upright, touch, object : WfdSink.Events {
        override fun onMode(size: ScreenSize?) = events.onMode(size)
        override fun onPlaying() = events.onPlaying()
        override fun onTouch(way: TouchWay?) = events.onTouch(way)
    })

    private val reader = StreamReader(object : StreamReader.Events {
        override fun onPicture(data: ByteArray, micros: Long, key: Boolean) = events.onPicture(data, micros, key)
        override fun onSound(data: ByteArray, micros: Long) = events.onSound(data, micros)
        override fun onLoss() = freshPicture()
    })

    /** Packets that never came or came when there was no room. */
    val lost: Int get() = reader.lost

    init {
        thread(name = "screen-talk", isDaemon = true) {
            end(try {
                sink.run()
                "closed"
            } catch (e: IOException) {
                e.message ?: "$e"
            } catch (e: RuntimeException) {
                "$e"
            })
        }
        thread(name = "screen-picture", isDaemon = true) {
            while (!ended) {
                if (System.nanoTime() - lastHeard > SILENCE_NANOS) end("silent")
                val p = packets.poll(300, TimeUnit.MILLISECONDS) ?: continue
                try {
                    reader.packet(p, p.size)
                } catch (e: RuntimeException) {
                    // A packet that breaks the reader breaks nothing else. The next picture is asked for anew.
                    end("$e")
                }
            }
        }
    }

    /** Whatever came over the wire. Never waits. One thread at a time. */
    fun heard(data: ByteArray) {
        if (ended) return
        lastHeard = System.nanoTime()
        val all = if (rest.isEmpty()) data else rest + data
        var at = 0
        while (at + 4 <= all.size) {
            val length = (all[at + 1].toInt() and 0xFF shl 16) or (all[at + 2].toInt() and 0xFF shl 8) or (all[at + 3].toInt() and 0xFF)
            if (length > LARGEST) return end("block of $length bytes")
            if (at + 4 + length > all.size) break
            val content = all.copyOfRange(at + 4, at + 4 + length)
            when (all[at].toInt().toChar()) {
                'T' -> talk.add(content)
                // Without room it counts as lost, and the reader notices the gap.
                'P' -> packets.offer(content)
                'E' -> return end(String(content, Charsets.US_ASCII))
            }
            at += 4 + length
        }
        rest = all.copyOfRange(at, all.size)
    }

    /** After something was lost, but not over and over. */
    fun freshPicture() {
        val now = System.nanoTime()
        if (now - lastAsked < ASK_NANOS) return
        lastAsked = now
        try {
            sink.freshPicture()
        } catch (_: IOException) {
        }
    }

    /** The wire is gone, and whoever held it had no last word. */
    fun cut() = end("cut")

    /** Says goodbye to the computer. The wire is cut a moment later by whoever holds it. */
    fun leave() {
        try {
            sink.leave()
        } catch (_: IOException) {
        }
        end("left")
    }

    private fun end(why: String) {
        synchronized(this) {
            if (ended) return
            ended = true
        }
        talk.finish()
        events.onEnd(why)
    }

    /** What the computer says, for a thread that waits for it. */
    private class Pipe : InputStream() {
        private val lock = Object()
        private var data = ByteArray(0)
        private var at = 0
        private var over = false

        fun add(more: ByteArray) = synchronized(lock) {
            if (data.size - at + more.size > TALK_LIMIT) over = true else data = data.copyOfRange(at, data.size) + more
            at = 0
            lock.notifyAll()
        }

        fun finish() = synchronized(lock) {
            over = true
            lock.notifyAll()
        }

        override fun read(): Int = synchronized(lock) {
            while (at >= data.size && !over) lock.wait()
            if (over) -1 else data[at++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val first = read()
            if (first < 0) return -1
            b[off] = first.toByte()
            return synchronized(lock) {
                val more = minOf(len - 1, data.size - at)
                System.arraycopy(data, at, b, off + 1, more)
                at += more
                more + 1
            }
        }
    }

    companion object {
        /** Where the picture arrives. Any would do, and this one is not in use for anything else. */
        const val PORT = 19000
        private const val QUEUE = 4000
        private const val LARGEST = 64 * 1024
        private const val TALK_LIMIT = 256 * 1024
        private const val SILENCE_NANOS = 70_000_000_000L
        private const val ASK_NANOS = 200_000_000L
    }
}
