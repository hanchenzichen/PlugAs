// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.print

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Joins the pipes of a cable to an [IppServer]. Pipes go in pairs: an even one from the computer and
 * the next one back. See [app.plugas.core.PipeDevice].
 */
class UsbPrinter(private val server: IppServer, pairs: Int, private val log: (String) -> Unit, private val send: (ByteArray) -> Unit) : Closeable {
    @Volatile private var open = true
    private val lines = List(pairs) { Line(2 * it) }

    /** A message from the root helper. */
    fun heard(data: ByteArray) {
        val pipe = data.firstOrNull()?.toInt() ?: return
        lines.getOrNull(pipe / 2)?.takeIf { pipe % 2 == 0 }?.queue?.add(data)
    }

    override fun close() {
        open = false
        for (l in lines) l.runner.interrupt()
    }

    private class Anew : IOException("the cable was pulled")

    private inner class Line(private val pipe: Int) {
        /** The helper sends no more than it was told that there is room for. */
        val queue = LinkedBlockingQueue<ByteArray>()

        private val input = object : InputStream() {
            private var block = ByteArray(0)
            private var at = 0

            /**
             * The connection is over, however often someone still tries to read the rest of a document:
             * what comes next belongs to the next connection.
             */
            private var gone = false

            fun begin() {
                gone = false
            }

            private fun more() {
                if (gone) throw Anew()
                while (at >= block.size) {
                    val next = try {
                        queue.take()
                    } catch (_: InterruptedException) {
                        // Unplugged. For whoever reads this is the same as a cable that was pulled.
                        gone = true
                        throw Anew()
                    }
                    if (next.size == 1) {
                        at = block.size
                        gone = true
                        throw Anew()
                    }
                    block = next
                    at = 1
                    send(byteArrayOf(pipe.toByte()))
                }
            }

            override fun read(): Int {
                more()
                return block[at++].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                more()
                val n = minOf(len, block.size - at)
                block.copyInto(b, off, at, at + n)
                at += n
                return n
            }

            /** After nonsense, whatever still comes in the same breath belongs to it. */
            fun skip() {
                at = block.size
                while (true) {
                    val next = queue.poll(1, TimeUnit.SECONDS) ?: return
                    if (next.size == 1) return
                    send(byteArrayOf(pipe.toByte()))
                }
            }
        }

        private val output = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))
            override fun write(b: ByteArray, off: Int, len: Int) {
                for (from in 0 until len step BLOCK) {
                    val size = minOf(BLOCK, len - from)
                    send(ByteArray(size + 1).also {
                        it[0] = (pipe + 1).toByte()
                        b.copyInto(it, 1, off + from, off + from + size)
                    })
                }
            }
        }

        private fun run() {
            while (open) {
                input.begin()
                try {
                    server.serve(input, output)
                } catch (_: Anew) {
                } catch (_: InterruptedException) {
                    return
                } catch (e: Exception) {
                    log("printer: $e")
                    try {
                        Http.answer(output, "400 Bad Request", "text/plain", ByteArray(0))
                        input.skip()
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }
        }

        /** Last, because it needs all of the above. */
        val runner = thread(name = "print-$pipe", isDaemon = true) { run() }
    }

    private companion object {
        const val BLOCK = 16384
    }
}
