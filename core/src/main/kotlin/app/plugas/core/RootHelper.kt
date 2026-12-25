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

    /** Held while USB is being switched, because a trial can end while a request is being answered. */
    private val switching = Any()

    /** When the trial ends, in [System.nanoTime]; null if the device stays. */
    @Volatile private var trialEnd: Long? = null

    @Volatile private var hostReady = false
    @Volatile private var running = true

    /** Returns when the app goes away. By then the phone has its own USB identity back. */
    fun serve() {
        synchronized(output) {
            output.write(Wire.MAGIC.toByteArray(Charsets.US_ASCII))
            output.flush()
        }
        thread(name = "usb-state", isDaemon = true) { watchState() }
        try {
            while (true) handle(Wire.read(input))
        } catch (_: IOException) {
            // The app closed the pipe, was stopped or crashed.
        } finally {
            running = false
            try {
                synchronized(switching) { if (controller.plugged != null) unplug() }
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
            reply(frame.id, synchronized(switching) { answer(frame) })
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
            Wire.encode(scanner.scan().copy(facts = facts()))
        }
        Wire.PLUG -> {
            plug(Wire.decodePlug(frame.body))
            ByteArray(0)
        }
        Wire.UNPLUG -> {
            if (controller.plugged != null) unplug()
            ByteArray(0)
        }
        Wire.KEEP -> {
            trialEnd = null
            ByteArray(0)
        }
        Wire.CHECK -> Wire.encode(check(DeviceKind.valueOf(Wire.decodeText(frame.body))))
        Wire.MEASURE -> Wire.encode(measure(Wire.reader(frame.body).readInt()))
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
        trialEnd = if (request.trialSeconds > 0) System.nanoTime() + request.trialSeconds * 1_000_000_000L else null
    }

    private fun endTrial() {
        val failure = synchronized(switching) {
            val end = trialEnd ?: return
            // Kept or unplugged by hand at the last moment.
            if (System.nanoTime() - end < 0 || controller.plugged == null) return
            trialEnd = null
            try {
                unplug()
                null
            } catch (e: PlugException) {
                e
            }
        }
        event(Wire.EVENT_TRIAL_OVER, failure?.let { Wire.encodeError(it) } ?: ByteArray(0))
    }

    /** Settings that explain USB trouble. Serial numbers, accounts and the like are never asked for. */
    private fun facts(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (name in FACTS) property(name).take(100).let { if (it.isNotEmpty()) out[name] = it }
        for ((name, command) in listOf("su" to listOf("su", "-v"), "page" to listOf("getconf", "PAGESIZE"))) {
            // Only nice to know, so a command that hangs must not hold up the scan.
            val answer = ArrayBlockingQueue<String>(1)
            thread(name = "fact-$name", isDaemon = true) { runCatching { answer.offer(exec(command)) } }
            answer.poll(2, TimeUnit.SECONDS)?.let { out[name] = it.lines().first().take(100) }
        }
        return out
    }

    /**
     * Plugs [kind] in, waits for the computer, lets go again and compares the phone's own USB before
     * and after. This is the risky part of PlugAs, so it is worth trying once before relying on it.
     */
    private fun check(kind: DeviceKind): CheckReport {
        if (controller.plugged != null) throw PlugException(PlugError.ALREADY_PLUGGED, "check")
        val lines = ArrayList<CheckLine>()
        var since = System.nanoTime()
        fun note(step: CheckStep, result: CheckResult, detail: String) {
            val now = System.nanoTime()
            lines.add(CheckLine(step, result, detail, (now - since) / 1_000_000))
            since = now
        }
        val before = controller.systemPort()
        val setting = property(USB_STATE)
        note(CheckStep.BEFORE, if (before.gadget.isEmpty()) CheckResult.SKIPPED else CheckResult.PASSED, "$before [$setting]")
        try {
            plug(PlugRequest(setOf(kind)))
            note(CheckStep.PLUG, CheckResult.PASSED, "")
        } catch (e: PlugException) {
            note(CheckStep.PLUG, CheckResult.FAILED, e.message.orEmpty())
        }
        if (controller.plugged != null) {
            val seen = waitUntil(CHECK_SECONDS) { controller.state() == READY }
            note(CheckStep.COMPUTER, if (seen) CheckResult.PASSED else CheckResult.SKIPPED, controller.state())
            if (seen) {
                waitUntil(2) { hostReady }
                val channel = synchronized(channels) { channels[kind] }
                val moves = if (kind == DeviceKind.MOUSE) MouseReport.move(0, 60, 0) + MouseReport.move(0, -60, 0) else letGo(kind)
                for (m in moves) channel?.send(m)
                val arrived = channel != null && waitUntil(3) { channel.delivered >= moves.size }
                note(CheckStep.INPUT, if (arrived) CheckResult.PASSED else CheckResult.FAILED, "${channel?.delivered ?: 0} of ${moves.size}")
            }
            try {
                unplug()
                note(CheckStep.UNPLUG, CheckResult.PASSED, "")
            } catch (e: PlugException) {
                note(CheckStep.UNPLUG, CheckResult.FAILED, e.message.orEmpty())
            }
        }
        // The computer has to find the phone again too, not only the kernel.
        val back = waitUntil(CHECK_SECONDS) {
            val now = controller.systemPort()
            now.gadget == before.gadget && now.functions == before.functions && property(USB_STATE) == setting &&
                (before.state != READY || now.state == READY)
        }
        note(CheckStep.BACK, if (back) CheckResult.PASSED else CheckResult.FAILED, "${controller.systemPort()} [${property(USB_STATE)}]")
        return CheckReport(kind, lines)
    }

    /** Typing has to wait while this runs, so it ends after a few seconds whatever happens. */
    private fun measure(presses: Int): Delay {
        val keyboard = synchronized(channels) { channels[DeviceKind.KEYBOARD] }
        if (keyboard == null || !hostReady) throw PlugException(PlugError.BAD_REQUEST, "no computer on the keyboard")
        val press = KeyboardReport.press(0, Key.CAPS_LOCK)
        val out = ArrayList<Int>()
        val end = System.nanoTime() + MEASURE_SECONDS * 1_000_000_000L
        val lights = keyboard.lights()
        var pressed = 0
        while (pressed < presses && System.nanoTime() - end < 0) {
            lights.clear()
            val start = System.nanoTime()
            keyboard.send(press)
            val answer = lights.poll(1, TimeUnit.SECONDS)
            keyboard.send(KeyboardReport.RELEASE)
            pressed++
            // No light: a phone or a game console, for example. Trying on would tell nothing.
            if (answer == null) break
            out.add(((answer - start) / 1000).toInt())
            // Uneven pauses, so that the presses don't fall into step with the computer's polling.
            Thread.sleep(15L + pressed * 7 % 20)
        }
        if (pressed % 2 == 1) {
            keyboard.send(press)
            keyboard.send(KeyboardReport.RELEASE)
        }
        return Delay(out)
    }

    private fun waitUntil(seconds: Int, done: () -> Boolean): Boolean {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() - end < 0) {
            if (done()) return true
            Thread.sleep(200)
        }
        return done()
    }

    /**
     * Order matters. Disconnecting first frees writers that wait for the computer; closing the
     * nodes next means that none is open when the gadget is deleted.
     */
    private fun unplug() {
        hostReady = false
        trialEnd = null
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
            if (trialEnd != null) endTrial()
            Thread.sleep(300)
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

        /** When Caps Lock changed its light, in [System.nanoTime]. It may be on from the start. */
        private val capsChanges = ArrayBlockingQueue<Long>(50)
        private var capsOn: Boolean? = null
        @Volatile private var reader = if (controller.sendsBack(kind)) listen() else null

        val name: String get() = kind.name
        val isClosed: Boolean get() = !writer.isAlive && reader?.isAlive != true

        /** Something was dropped, so the computer may believe that a key is still down. */
        @Volatile private var dropped = false
        @Volatile private var writingSince = 0L

        /** Reports that the kernel has taken so far. */
        @Volatile var delivered = 0
            private set

        private fun listen() = thread(name = "read-$kind", isDaemon = true) { readLoop() }

        /** Usually nobody has to read the lights, so that starts with the first call. */
        fun lights(): ArrayBlockingQueue<Long> {
            if (reader == null) {
                reader = listen()
                // The first press must not come before the reader waits.
                Thread.sleep(100)
            }
            return capsChanges
        }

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
            delivered++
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
                            if (n > 0 && kind == DeviceKind.KEYBOARD) {
                                val on = buffer.get(0).toInt() and CAPS_LIGHT != 0
                                if (on != capsOn) capsChanges.offer(System.nanoTime())
                                capsOn = on
                            }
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
        private const val USB_STATE = "sys.usb.state"
        private const val CHECK_SECONDS = 12
        private const val MEASURE_SECONDS = 10

        /** The bit of the Caps Lock light in what a computer sends to a keyboard. */
        private const val CAPS_LIGHT = 2
        private val FACTS = listOf(
            "ro.board.platform", "sys.usb.controller", "sys.usb.config", USB_STATE, "persist.sys.usb.config",
            "init.svc.vendor.usb-gadget-hal", "ro.usb.uvc.enabled",
        )
        private const val QUEUE = 5000
        private const val STALL_NANOS = 2_000_000_000L

        /** What tells the computer that nothing is pressed any more. */
        private fun letGo(kind: DeviceKind): List<ByteArray> = when (kind) {
            DeviceKind.KEYBOARD, DeviceKind.SCANNER -> listOf(KeyboardReport.RELEASE)
            DeviceKind.MOUSE -> listOf(MouseReport.of(0), ConsumerKey.RELEASE)
            DeviceKind.GAMEPAD -> listOf(GamepadState().report())
            DeviceKind.TOUCHSCREEN -> listOf(TouchState.RELEASE)
            DeviceKind.MIDI -> listOf(Midi.ALL_NOTES_OFF)
            else -> emptyList()
        }

        /** A tool that takes longer than this has hung, and giving USB back must not wait for it. */
        private const val EXEC_SECONDS = 40L

        /** Reserving space for a large image may honestly take a while. */
        private fun limit(command: List<String>) = if (command.first() == "fallocate") 500L else EXEC_SECONDS

        fun run(command: List<String>, seconds: Long = limit(command)): String {
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            process.outputStream.close()
            thread(name = "exec-limit", isDaemon = true) {
                if (!process.waitFor(seconds, TimeUnit.SECONDS)) process.destroyForcibly()
            }
            val text = process.inputStream.bufferedReader().use { it.readText() }
            val code = process.waitFor()
            if (code != 0) throw IOException("${command.first()} ended with $code: ${text.trim().take(500)}")
            return text.trim()
        }
    }
}
