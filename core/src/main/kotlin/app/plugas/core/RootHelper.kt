// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The part of PlugAs that runs as root. It talks to the app over stdin and stdout only, so no other
 * app can reach it, and it accepts a fixed set of requests, never a command to run.
 */
class RootHelper(
    input: InputStream,
    output: OutputStream,
    private val paths: Paths,
    private val property: (String) -> String,
    private val exec: Exec = ::run,
) {
    private val input = DataInputStream(input.buffered())
    private val output = DataOutputStream(output.buffered())
    private val journal = Journal(paths.state)
    private val scanner = Scanner(paths, journal, ::log)
    private val controller = GadgetController(
        paths, journal, scanner,
        controllerHint = { property("sys.usb.controller") },
        exec = exec,
        startWatchdog = Watchdog::start,
        log = ::log,
    )
    private val channels = HashMap<DeviceKind, Channel>()

    /** Nodes that would not close. While one is left, its gadget must not be deleted. */
    private val stuck = ArrayList<Channel>()

    @Volatile private var hostReady = false
    @Volatile private var running = true

    /** Returns when the app goes away. By then the phone has its own USB identity back. */
    fun serve() {
        synchronized(output) {
            output.write(Wire.MAGIC.toByteArray(Charsets.US_ASCII))
            output.flush()
        }
        val monitor = thread(name = "usb-state", isDaemon = true) { watchState() }
        try {
            while (true) handle(Wire.read(input))
        } catch (_: IOException) {
            // The app closed the pipe, was stopped or crashed.
        } finally {
            running = false
            monitor.interrupt()
            try {
                if (controller.plugged != null) unplug()
            } catch (e: PlugException) {
                // The watchdog is still armed and takes over as soon as this process ends.
                System.err.println("PlugAs: ${e.message}")
            }
        }
    }

    private fun handle(frame: Wire.Frame) {
        if (frame.type == Wire.SEND) {
            val (kind, data) = Wire.decodeData(frame.body)
            synchronized(channels) { channels[kind] }?.send(data)
            return
        }
        try {
            reply(frame.id, answer(frame))
        } catch (e: PlugException) {
            Wire.write(output, Wire.ERROR, frame.id, Wire.encodeError(e))
        } catch (e: IOException) {
            Wire.write(output, Wire.ERROR, frame.id, Wire.encodeError(PlugException(PlugError.INTERNAL, e.toString())))
        } catch (e: RuntimeException) {
            Wire.write(output, Wire.ERROR, frame.id, Wire.encodeError(PlugException(PlugError.INTERNAL, e.toString())))
        }
    }

    private fun answer(frame: Wire.Frame): ByteArray = when (frame.type) {
        Wire.SCAN -> {
            // An earlier session may have ended badly. The first thing to do then is to heal USB.
            if (controller.hasLeftovers()) controller.recover()
            Wire.encode(scanner.scan())
        }
        Wire.PLUG -> {
            plug(Wire.decodePlug(frame.body))
            ByteArray(0)
        }
        Wire.UNPLUG -> {
            if (controller.plugged != null) unplug()
            ByteArray(0)
        }
        Wire.RECOVER -> {
            if (controller.plugged != null) unplug()
            if (!controller.recover()) throw PlugException(PlugError.RESTORE_INCOMPLETE, "recover")
            ByteArray(0)
        }
        Wire.FORGET -> {
            journal.forgetCrashes()
            ByteArray(0)
        }
        Wire.LIST_IMAGES -> Wire.encodeImages(Images.find(paths))
        Wire.CREATE_IMAGE -> Wire.reader(frame.body).run {
            Wire.encodeImages(listOf(Images.create(paths, readUTF(), readLong(), exec)))
        }
        else -> throw PlugException(PlugError.BAD_REQUEST, "type ${frame.type}")
    }

    private fun reply(id: Int, body: ByteArray) = Wire.write(output, Wire.OK, id, body)

    private fun plug(request: PlugRequest) {
        stuck.removeAll { it.isClosed }
        if (stuck.isNotEmpty()) throw PlugException(PlugError.NODE_STUCK, stuck.joinToString { it.name })
        val plugged = controller.plug(request)
        synchronized(channels) {
            for ((kind, node) in plugged.nodes) channels[kind] = Channel(kind, node)
        }
    }

    /**
     * Order matters. Disconnecting first frees writers that wait for the computer; closing the
     * nodes next means that none is open when the gadget is deleted.
     */
    private fun unplug() {
        hostReady = false
        controller.disconnect()
        val open = synchronized(channels) { channels.values.toList().also { channels.clear() } }
        open.filterNotTo(stuck) { it.close() }
        val wasDisk = controller.plugged?.request?.image?.writable == true
        controller.unplug(keepGadget = stuck.isNotEmpty())
        if (wasDisk) runCatching { exec(listOf("sync")) }
    }

    private fun watchState() {
        var last = ""
        while (running) {
            val state = controller.state()
            // Without a state file there is nothing to wait for, so sending has to be allowed.
            hostReady = state == READY || state == GadgetController.STATE_UNKNOWN
            for (c in synchronized(channels) { channels.values.toList() }) c.checkStall()
            if (state != last) {
                last = state
                event(Wire.EVENT_STATE, Wire.text(state))
            }
            try {
                Thread.sleep(300)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun event(type: Int, body: ByteArray) {
        try {
            Wire.write(output, type, 0, body)
        } catch (_: IOException) {
            // The main loop notices the closed pipe and cleans up.
        }
    }

    private fun log(line: String) = event(Wire.EVENT_LOG, Wire.text(line.take(2000)))

    /**
     * One device node with its own threads, so that a stuck computer never blocks the app.
     * File channels are used because closing one also ends a read or write that is still waiting.
     */
    private inner class Channel(private val kind: DeviceKind, private val node: File) {
        private val queue = ArrayBlockingQueue<ByteArray>(QUEUE)
        @Volatile private var open = true
        @Volatile private var sink: FileChannel? = null
        @Volatile private var source: FileChannel? = null
        private val writer = thread(name = "write-$kind", isDaemon = true) { writeLoop() }
        private val reader =
            if (controller.sendsBack(kind)) thread(name = "read-$kind", isDaemon = true) { readLoop() } else null

        val name: String get() = kind.name
        val isClosed: Boolean get() = !writer.isAlive && reader?.isAlive != true

        /** Something was dropped, so the computer may believe that a key is still down. */
        @Volatile private var dropped = false
        @Volatile private var writingSince = 0L

        fun send(data: ByteArray) {
            // Keys pressed while no computer listens must not arrive later in some other window.
            if (hostReady && open && queue.offer(data)) return
            drop()
        }

        private fun drop() {
            queue.clear()
            dropped = true
        }

        /** A computer that doesn't read for a while won't want the old keys once it does again. */
        fun checkStall() {
            val since = writingSince
            if (since == 0L || System.nanoTime() - since < STALL_NANOS || queue.isEmpty()) return
            drop()
            event(Wire.EVENT_STALLED, Wire.text(kind.name))
        }

        fun close(): Boolean {
            open = false
            queue.clear()
            // Usually both threads end by themselves now, because the port was disconnected.
            writer.join(700)
            for (attempt in 0 until 5) {
                if (isClosed) return true
                writer.interrupt()
                reader?.interrupt()
                runCatching { sink?.close() }
                runCatching { source?.close() }
                writer.join(200)
                reader?.join(200)
            }
            log("$kind: ${node.path} would not close")
            return false
        }

        private fun writeLoop() {
            try {
                while (open) {
                    val next = queue.poll(200, TimeUnit.MILLISECONDS)
                    if (!hostReady) {
                        if (next != null) drop()
                        continue
                    }
                    if (dropped) {
                        dropped = false
                        letGo(kind).forEach { deliver(it) }
                    }
                    val data = next ?: continue
                    if (!deliver(data) && open) {
                        // Computers often reset a new device once. Give it a moment, then try again.
                        Thread.sleep(400)
                        if (!hostReady || !deliver(data)) drop()
                    }
                }
            } catch (_: InterruptedException) {
            } finally {
                runCatching { sink?.close() }
            }
        }

        private fun deliver(data: ByteArray): Boolean = try {
            val channel = sink ?: FileChannel.open(node.toPath(), StandardOpenOption.WRITE).also { sink = it }
            val bytes = ByteBuffer.wrap(data)
            // A keyboard report is one write; a serial port may take a long text in parts.
            writingSince = System.nanoTime()
            while (bytes.hasRemaining() && open) channel.write(bytes)
            true
        } catch (e: IOException) {
            if (open) log("$kind write: $e")
            runCatching { sink?.close() }
            sink = null
            false
        } finally {
            writingSince = 0
        }

        private fun readLoop() {
            val buffer = ByteBuffer.allocate(4096)
            while (open) {
                try {
                    FileChannel.open(node.toPath(), StandardOpenOption.READ).use { channel ->
                        source = channel
                        while (open) {
                            // Through the base class, which every Android version has.
                            (buffer as Buffer).clear()
                            val n = channel.read(buffer)
                            if (n < 0) break
                            // Keyboard lights are only read so that they don't pile up in the kernel.
                            if (n > 0 && kind == DeviceKind.SERIAL) {
                                event(Wire.EVENT_DATA, Wire.encodeData(kind, buffer.array().copyOf(n)))
                            }
                        }
                    }
                } catch (e: IOException) {
                    if (open) log("$kind read: $e")
                }
                try {
                    Thread.sleep(300)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    companion object {
        /** The controller reports this once a computer has accepted the device. */
        const val READY = "configured"
        private const val QUEUE = 5000
        private const val STALL_NANOS = 2_000_000_000L

        /** What tells the computer that nothing is pressed any more. */
        private fun letGo(kind: DeviceKind): List<ByteArray> = when (kind) {
            DeviceKind.KEYBOARD -> listOf(KeyboardReport.RELEASE)
            DeviceKind.MOUSE -> listOf(MouseReport.of(0), ConsumerKey.RELEASE)
            DeviceKind.GAMEPAD -> listOf(GamepadState().report())
            DeviceKind.MIDI -> listOf(Midi.ALL_NOTES_OFF)
            else -> emptyList()
        }

        fun run(command: List<String>): String {
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            process.outputStream.close()
            val text = process.inputStream.bufferedReader().use { it.readText() }
            val code = process.waitFor()
            if (code != 0) throw IOException("${command.first()} ended with $code: ${text.trim().take(500)}")
            return text.trim()
        }
    }
}
