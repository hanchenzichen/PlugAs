// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.screen

import app.plugas.core.Paths
import app.plugas.core.PlugError
import app.plugas.core.PlugException
import java.io.File
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/**
 * The part of the second screen that needs root, and nothing more: telling the phone's Wi-Fi that it is
 * a screen for as long as this is open, and starting the program that holds the wire to one computer.
 * That program gives up root before it listens. What the computer says is passed on to the app unread.
 */
class ScreenHost(private val paths: Paths, private val log: (String) -> Unit, private val toApp: (ByteArray) -> Unit) {
    private var gate: Process? = null
    private var line: Line? = null
    private var joined = ""

    /** The way back, for fingers. A program of its own, so that it can't disturb the picture. */
    @Volatile private var back: Line? = null

    val isOpen: Boolean get() = gate != null

    /** Tells the Wi-Fi of this phone to offer a screen. [network] is the name of our own Wi-Fi Direct network. */
    fun open(network: String) {
        close()
        if (!NETWORK.matches(network)) throw PlugException(PlugError.BAD_REQUEST, "network $network")
        // As root first. Newer phones want to see the user of adb instead, which is known to work there.
        for (who in listOf("root", "shell")) {
            gate = start(who, network) ?: continue
            return
        }
        throw PlugException(PlugError.SCREEN_REFUSED, "the Wi-Fi took no screen")
    }

    private fun start(who: String, network: String): Process? {
        val answer = ArrayBlockingQueue<String>(1)
        // Who it is has to be settled before it starts, see plugshell.c.
        val first = if (who == "shell") listOf(paths.plugshell.path) else emptyList()
        val p = try {
            ProcessBuilder(first + paths.screenGate + listOf(who, network)).redirectErrorStream(true).start()
        } catch (e: IOException) {
            log("screen as $who: $e")
            return null
        }
        thread(name = "screen-gate", isDaemon = true) {
            try {
                p.inputStream.bufferedReader().forEachLine { if (it == READY) answer.offer(it) else if (!it.startsWith("\t")) log("screen as $who: ${it.take(300)}") }
            } catch (_: IOException) {
            }
            answer.offer("")
        }
        if (answer.poll(GATE_SECONDS, TimeUnit.SECONDS) == READY) return p
        log("screen as $who: refused")
        end(p)
        return null
    }

    /**
     * Opens the wire to the one computer that the user has agreed to, and to nobody else. [address] may be
     * empty if it is not known; then it is the only one on this network. Only Wi-Fi Direct will do.
     */
    fun join(network: String, address: String, port: Int) {
        if (!isOpen) throw PlugException(PlugError.NOT_PLUGGED, "screen")
        leave()
        if (!INTERFACE.matches(network) || !File(paths.networks, network).exists()) throw PlugException(PlugError.BAD_REQUEST, "network $network")
        if (address.isNotEmpty() && !ADDRESS.matches(address)) throw PlugException(PlugError.BAD_REQUEST, "address")
        if (port !in 1..65535) throw PlugException(PlugError.BAD_REQUEST, "port $port")
        joined = network
        line = Line(ProcessBuilder(paths.plugscreen.path, network, address.ifEmpty { "-" }, "$port", "${ScreenSession.PORT}").start(), toApp)
    }

    /**
     * Opens a way back to the computer that has joined, and to nobody else: only the port is the computer's
     * to pick. Nothing that comes from there is passed on. [farewell] is sent last, whatever ends it.
     */
    fun touch(port: Int, farewell: ByteArray) {
        val to = line?.peer(ANSWER_MILLIS) ?: throw PlugException(PlugError.NOT_PLUGGED, "screen")
        if (port !in 1..65535 || farewell.size > MOST_FAREWELL) throw PlugException(PlugError.BAD_REQUEST, "touch")
        endTouch()
        val b = Line(ProcessBuilder(paths.plugscreen.path, joined, to, "$port", "back", farewell.joinToString("") { "%02x".format(it) }).start()) {}
        if (b.peer(ANSWER_MILLIS) == null) {
            b.close()
            throw PlugException(PlugError.INTERNAL, "the computer takes no touch")
        }
        back = b
    }

    /** False if there is no way back. */
    fun point(data: ByteArray): Boolean {
        (back ?: return false).send(data)
        return true
    }

    private fun endTouch() {
        back?.close()
        back = null
    }

    /** Never waits: a computer that takes nothing more loses the line. */
    fun send(data: ByteArray) {
        line?.send(data)
    }

    /** When this returns, everything that came over the wire has been passed on. */
    fun leave() {
        endTouch()
        line?.close()
        line = null
    }

    /** The Wi-Fi is told what it was told before. */
    fun close() {
        leave()
        gate?.let { end(it) }
        gate = null
    }

    /** The end of its input is the sign to put everything back. */
    private fun end(p: Process) {
        try {
            p.outputStream.close()
        } catch (_: IOException) {
        }
        if (p.waitFor(GATE_SECONDS, TimeUnit.SECONDS)) return
        log("screen: the Wi-Fi did not answer")
        p.destroyForcibly()
    }

    private class Line(private val process: Process, private val heard: (ByteArray) -> Unit) {
        private val queue = ArrayBlockingQueue<ByteArray>(QUEUE)
        private val met = CompletableFuture<String?>()
        private val reader = thread(name = "screen-in", isDaemon = true) { readLoop() }
        private val writer = thread(name = "screen-out", isDaemon = true) { writeLoop() }

        /** The computer's address once connected, or null if that comes to nothing. */
        fun peer(millis: Long): String? = try {
            met.get(millis, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            null
        }

        /** The program's first words, from before it listens to anybody: "C", a length of 4, and the address. */
        private fun meet(first: ByteArray) {
            val a = first.map { it.toInt() and 0xFF }
            met.complete(if (a.size >= 8 && a.subList(0, 4) == listOf('C'.code, 0, 0, 4)) a.subList(4, 8).joinToString(".") else null)
        }

        fun send(data: ByteArray) {
            if (data.isNotEmpty() && !queue.offer(data)) process.destroyForcibly()
        }

        private fun readLoop() {
            val buffer = ByteArray(65536)
            try {
                while (true) {
                    val n = process.inputStream.read(buffer)
                    if (n < 0) break
                    if (n <= 0) continue
                    val said = buffer.copyOf(n)
                    if (!met.isDone) meet(said)
                    heard(said)
                }
            } catch (_: IOException) {
            }
            met.complete(null)
            // The app must hear of the end, however it came.
            heard(ByteArray(0))
        }

        private fun writeLoop() {
            try {
                while (true) {
                    val next = queue.take()
                    if (next.isEmpty()) break
                    process.outputStream.write(next)
                    process.outputStream.flush()
                }
            } catch (_: IOException) {
                // The program ended, and the reader says so.
            } catch (_: InterruptedException) {
            }
            runCatching { process.outputStream.close() }
        }

        fun close() {
            // First what waits, a goodbye for example, then the end.
            if (!queue.offer(ByteArray(0))) process.destroyForcibly()
            if (!process.waitFor(1000, TimeUnit.MILLISECONDS)) process.destroyForcibly()
            writer.interrupt()
            reader.join(1000)
        }
    }

    companion object {
        /** What the gate says once the Wi-Fi offers a screen. */
        const val READY = "ready"
        private const val GATE_SECONDS = 12L
        private const val QUEUE = 200
        private const val ANSWER_MILLIS = 4000L
        private const val MOST_FAREWELL = 256
        private val NETWORK = Regex("[A-Za-z0-9-]{1,32}")

        /** Names of Wi-Fi Direct networks. The Wi-Fi at home and the mobile network never match. */
        private val INTERFACE = Regex("p2p[A-Za-z0-9_-]{1,12}")
        private val ADDRESS = Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}")
    }
}
