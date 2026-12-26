// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import app.plugas.core.screen.ScreenHost
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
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
    /** After this many seconds without a cable the phone gets its own USB back. */
    private val awaySeconds: Int = 600,
) {
    private val input = DataInputStream(input.buffered())
    private val output = DataOutputStream(output.buffered())
    private val journal = Journal(paths.state)
    private val scanner = Scanner(paths, journal, property, ::log)
    private val controller = GadgetController(
        paths, journal, scanner,
        controllerHint = { property("sys.usb.controller") },
        exec = exec,
        startWatchdog = Watchdog::start,
        log = ::log,
    )
    private val channels = HashMap<DeviceKind, Port>()
    private val screen = ScreenHost(paths, ::log) { event(Wire.EVENT_DATA, Wire.encodeData(DeviceKind.SCREEN, it)) }

    /** Nodes that would not close. While one is left, its gadget must not be deleted. */
    private val stuck = ArrayList<Port>()

    /** Held while USB is being switched, because a trial can end while a request is being answered. */
    private val switching = Any()

    /** When the trial ends, by [uptime]; null if the device stays. */
    @Volatile private var trialEnd: Long? = null

    @Volatile private var hostReady = false
    @Volatile private var running = true

    /** Returns when the app goes away. By then the phone has its own USB identity back. */
    fun serve() {
        turn = waitForTurn() ?: return System.err.println("PlugAs: another helper is still at work")
        reallyServe()
    }

    /** Never let go of on purpose: the kernel does it once this process is really gone. */
    private var turn: FileChannel? = null

    /** Started again right after it was closed, the app must not switch USB while the last helper still tidies up. */
    private fun waitForTurn(): FileChannel? {
        paths.state.mkdirs()
        val file = FileChannel.open(File(paths.state, "lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        for (attempt in 0 until 200) {
            if (file.tryLock() != null) return file
            Thread.sleep(200)
        }
        file.close()
        return null
    }

    private fun reallyServe() {
        synchronized(output) {
            output.write(Wire.MAGIC.toByteArray(Charsets.US_ASCII))
            output.flush()
        }
        scanner.lookBack()
        thread(name = "usb-state", isDaemon = true) { watchState() }
        try {
            while (true) handle(Wire.read(input))
        } catch (_: IOException) {
            // The app closed the pipe, was stopped or crashed.
        } finally {
            running = false
            // USB first: it is what the phone misses most.
            try {
                synchronized(switching) { if (controller.plugged != null) unplug() }
            } catch (e: PlugException) {
                // The watchdog is still armed and takes over as soon as this process ends.
                System.err.println("PlugAs: ${e.message}")
            }
            screen.close()
        }
    }

    private fun handle(frame: Wire.Frame) {
        if (frame.type == Wire.SEND) {
            val (kind, data) = Wire.decodeData(frame.body)
            if (kind == DeviceKind.SCREEN) return screen.send(data)
            if (kind == DeviceKind.TOUCHSCREEN && screen.point(data)) return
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
            val report = scanner.scan(agreed = Wire.reader(frame.body).readBoolean())
            Wire.encode(report.copy(facts = facts() + report.facts))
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
        Wire.SCREEN_OPEN -> {
            screen.open(Wire.decodeText(frame.body))
            ByteArray(0)
        }
        Wire.SCREEN_JOIN -> {
            Wire.reader(frame.body).run { screen.join(readUTF(), readUTF(), readInt()) }
            ByteArray(0)
        }
        Wire.SCREEN_TOUCH -> {
            Wire.reader(frame.body).run { screen.touch(readInt(), ByteArray(readUnsignedShort()).also { readFully(it) }) }
            ByteArray(0)
        }
        Wire.SCREEN_LEAVE -> {
            screen.leave()
            ByteArray(0)
        }
        Wire.SCREEN_CLOSE -> {
            screen.close()
            ByteArray(0)
        }
        Wire.WHY_BLUETOOTH -> Wire.text(whyBluetooth())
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
            for ((kind, node) in plugged.nodes) {
                channels[kind] = when (kind) {
                    DeviceKind.WEBCAM -> Camera(node, controller.streamingInterface()).start()
                    DeviceKind.SOUND_CARD -> Sound(node).start()
                    else -> controller.pipes[kind]?.let { Pipes(kind, it) } ?: Channel(kind, node)
                }
            }
        }
        trialEnd = if (request.trialSeconds > 0) uptime() + request.trialSeconds * 1000L else null
        synchronized(idle) { idle.notifyAll() }
    }

    private fun endTrial() {
        val failure = synchronized(switching) {
            val end = trialEnd ?: return
            // Kept or unplugged by hand at the last moment.
            if (uptime() < end || controller.plugged == null) return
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

    /** What Android's Bluetooth wrote about refusing a keyboard. Only its own lines on that are asked for. */
    private fun whyBluetooth(): String {
        val allowed = "bluetooth.profile.hid.device.enabled"
        val lines = try {
            exec(listOf("logcat", "-d", "-v", "brief", "-t", "3000", "-s") + BLUETOOTH_TAGS.map { "$it:D" }).lines()
        } catch (e: IOException) {
            listOf("logcat: ${e.message}")
        }
        return ("$allowed=${property(allowed)}\n" + lines.filter { ": " in it }.takeLast(40).joinToString("\n") { it.take(200) }).take(8000)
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
                // A camera or a microphone has nothing to send before somebody asks for it.
                val moves = if (kind == DeviceKind.MOUSE) MouseReport.move(0, 60, 0) + MouseReport.move(0, -60, 0) else LetGo.of(kind)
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

    private fun measure(presses: Int): Delay {
        val keyboard = synchronized(channels) { channels[DeviceKind.KEYBOARD] } as? Channel
        if (keyboard == null || !hostReady) throw PlugException(PlugError.BAD_REQUEST, "no computer on the keyboard")
        return DelayTest.run(presses, keyboard.lights()) { keyboard.send(it) }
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
     * nodes next means that none is open when the gadget is deleted. The camera and the sound card are
     * the other way round: their nodes go away with the connection, and nothing may hold them by then.
     */
    private fun unplug() {
        hostReady = false
        trialEnd = null
        controller.plugged?.request?.image?.takeIf { it.writable }?.let { settle(File(it.path)) }
        val open = synchronized(channels) { channels.values.toList().also { channels.clear() } }
        val (programs, others) = open.partition { it is Program }
        programs.filterNotTo(stuck) { it.close() }
        controller.disconnect()
        others.filterNotTo(stuck) { it.close() }
        val wasDisk = controller.plugged?.request?.image?.writable == true
        try {
            controller.unplug(keepGadget = stuck.isNotEmpty())
        } catch (e: PlugException) {
            failedAt = uptime()
            throw e
        }
        if (wasDisk) runCatching { exec(listOf("sync")) }
    }

    /** Waits until the computer has written nothing for a moment, for whoever pulls the drive too early. */
    private fun settle(image: File) {
        for (attempt in 0 until 75) {
            // The file first: a write in between would otherwise seem to come from the future, and not from just now.
            val written = image.lastModified()
            if (System.currentTimeMillis() - written >= QUIET_MILLIS) return
            if (attempt == 0) log("the computer is still writing, waiting")
            Thread.sleep(200)
        }
    }

    private fun watchState() {
        var last = ""
        while (running) {
            try {
                last = lookAtState(last)
            } catch (e: RuntimeException) {
                // This also ends trials, so it has to go on whatever happens.
                log("state: $e")
            }
            // Nothing is plugged in and the app has been told: then this wakes the phone for nothing.
            if (last == GadgetController.STATE_NONE) synchronized(idle) {
                if (controller.plugged == null) idle.wait(60_000)
            } else Thread.sleep(300)
        }
    }

    private val idle = Object()

    private fun lookAtState(last: String): String {
        val state = controller.state()
        // Without a state file there is nothing to wait for, so sending has to be allowed.
        hostReady = state == READY || state == GadgetController.STATE_UNKNOWN
        for (c in synchronized(channels) { channels.values.toList() }) c.checkStall()
        if (state != last) event(Wire.EVENT_STATE, Wire.text(state))
        if (trialEnd != null) endTrial()
        lookAfter(state)
        return state
    }

    /** Since when the cable has been out after a computer was there, by [uptime]; 0 if it isn't. */
    private var awaySince = 0L
    private var everReady = false

    /** When the phone's own USB last failed to come back, by [uptime]; 0 if it didn't. */
    @Volatile private var failedAt = 0L

    /** Gives the phone its USB back when nobody would do it: the port was taken away, or nobody came back. */
    private fun lookAfter(state: String) {
        if (controller.plugged == null) {
            awaySince = 0
            everReady = false
            failedAt = 0
            return
        }
        // Whoever unplugged has been told. From then on it is tried again quietly until it works.
        val again = failedAt != 0L
        if (again && uptime() - failedAt < RETRY_MILLIS) return
        everReady = everReady || state == READY
        awaySince = if (!everReady || state != AWAY) 0 else if (awaySince == 0L) uptime() else awaySince
        val lost = synchronized(channels) { channels.values.firstOrNull { it is Program && it.gaveUp } as Program? }
        val why = when {
            again -> PlugError.RESTORED_LATE
            !controller.holdsPort() -> PlugError.TAKEN_OVER
            // Without its program the camera keeps everything from the computer, the other devices too.
            lost != null -> lost.failure
            awaySince != 0L && uptime() - awaySince >= awaySeconds * 1000L -> PlugError.LEFT_ALONE
            else -> return
        }
        val outcome = synchronized(switching) {
            // Unplugged by hand at the last moment, or that was tried and failed.
            if (controller.plugged == null || !again && failedAt != 0L || why == PlugError.TAKEN_OVER && controller.holdsPort()) return
            try {
                unplug()
                PlugException(why, "")
            } catch (e: PlugException) {
                if (again) return
                e
            }
        }
        event(Wire.EVENT_ENDED, Wire.encodeError(outcome))
    }

    private fun event(type: Int, body: ByteArray) {
        try {
            Wire.write(output, type, 0, body)
        } catch (_: IOException) {
            // The main loop notices the closed pipe and cleans up.
        }
    }

    private fun log(line: String) = event(Wire.EVENT_LOG, Wire.text(line.take(2000)))

    /** What takes the app's data for one device. */
    private interface Port {
        val name: String
        val isClosed: Boolean

        /** Reports that the kernel has taken so far. */
        val delivered: Int
        fun send(data: ByteArray)
        fun checkStall()

        /** False if it still holds the device node after a while. */
        fun close(): Boolean
    }

    /**
     * A device that has a program of its own between its node and us, because Kotlin can't talk to the
     * kernel in structures. The program ends by itself when this process does.
     */
    private abstract inner class Program(final override val name: String, private val node: File) : Port {
        protected val lock = Object()
        @Volatile protected var open = true
            private set
        @Volatile private var process: Process? = null

        /** It ended at once each time. */
        @Volatile var gaveUp = false
            private set
        private lateinit var runner: Thread

        protected abstract val command: List<String>
        abstract val failure: PlugError

        /** Until the program ends. */
        protected abstract fun hear(from: InputStream)

        /** The next thing to write if there is one, after waiting for it a while. */
        protected abstract fun next(): ByteArray?
        protected abstract fun write(out: DataOutputStream, data: ByteArray)

        /** The program ended, and may be started again. */
        protected abstract fun ended()

        override val isClosed: Boolean get() = !runner.isAlive && process?.isAlive != true
        @Volatile final override var delivered = 0
            private set

        fun start() = apply { runner = thread(name = name, isDaemon = true) { runLoop() } }

        override fun checkStall() = Unit

        private fun runLoop() {
            var tries = 0
            while (open && tries < 5) {
                val since = System.nanoTime()
                try {
                    val fresh = ProcessBuilder(command).start()
                    process = fresh
                    // Let go of again at the very moment it started.
                    if (!open) fresh.outputStream.close()
                    val writer = thread(name = "$name-write", isDaemon = true) { writeLoop(fresh) }
                    val complaints = thread(name = "$name-errors", isDaemon = true) {
                        runCatching { fresh.errorStream.bufferedReader().forEachLine { log("$name: $it") } }
                    }
                    hear(fresh.inputStream)
                    writer.join()
                    complaints.join(500)
                    fresh.waitFor()
                } catch (e: IOException) {
                    if (open) log("$name: $e")
                }
                ended()
                // It is not meant to end by itself. If it runs for a while each time, trying again is right.
                if (open) log("$name: the program ended, ${process?.let { runCatching { it.exitValue() }.getOrNull() }}")
                tries = if (System.nanoTime() - since > 10_000_000_000L) 1 else tries + 1
                if (open) Thread.sleep(500)
            }
            gaveUp = open
        }

        private fun writeLoop(target: Process) {
            try {
                val out = DataOutputStream(target.outputStream)
                while (open && target.isAlive) {
                    write(out, next() ?: continue)
                    out.flush()
                    delivered++
                }
            } catch (_: IOException) {
                // The program ended. The other thread sees that too.
            } catch (_: InterruptedException) {
            }
        }

        override fun close(): Boolean {
            open = false
            synchronized(lock) { lock.notifyAll() }
            val running = process
            // The end of its input is the program's sign to let go of the device in good order.
            thread(name = "$name-close", isDaemon = true) { runCatching { running?.outputStream?.close() } }
            if (running?.waitFor(1500, TimeUnit.MILLISECONDS) == false) running.destroyForcibly()
            runner.join(1000)
            if (isClosed) return true
            log("$name: ${node.path} would not close")
            return false
        }
    }

    /** The camera and the pictures for it. Only the newest picture waits, because an old one is worth nothing. */
    private inner class Camera(node: File, streaming: Int) : Program("camera", node) {
        private var waiting: ByteArray? = null

        /** Shown again when nothing new comes. */
        private var last: ByteArray? = null
        @Volatile private var watched = false

        override val failure get() = PlugError.CAMERA_ENDED
        override val command = listOf(paths.plugcam.path, node.path, streaming.toString()) + Webcam.SIZES.map { "${it.width}x${it.height}x${it.fps}" }

        override fun send(data: ByteArray) = synchronized(lock) {
            waiting = data
            lock.notifyAll()
        }

        override fun hear(from: InputStream) = from.bufferedReader().forEachLine { heard(it) }

        override fun ended() = heard("stop")

        private fun heard(line: String) {
            val size = if (line.startsWith("start ")) PictureSize.parse(line.removePrefix("start ")) else null
            when {
                size != null -> watched = true
                line == "stop" -> if (watched) watched = false else return
                line == "ready" -> return
                else -> return log("camera: $line")
            }
            // What is left has the size of an earlier wish, and may be something that nobody should see now.
            synchronized(lock) {
                waiting = null
                last = null
            }
            event(Wire.EVENT_DATA, Wire.encodeData(DeviceKind.WEBCAM, Wire.text(size?.toString().orEmpty())))
        }

        override fun next(): ByteArray? = synchronized(lock) {
            if (waiting == null) lock.wait(REPEAT_MILLIS)
            if (waiting != null) last = waiting
            waiting = null
            // A picture that never changes is repeated now and then, or programs take the camera for dead.
            last
        }.takeIf { watched }

        override fun write(out: DataOutputStream, data: ByteArray) {
            out.writeInt(data.size)
            out.write(data)
        }
    }

    /** The sound card. What the program sends goes on to the app as it is: see [SoundCard.Message]. */
    private inner class Sound(node: File) : Program("sound", node) {
        /** The microphone's sound for the program. */
        private val queue = ArrayBlockingQueue<ByteArray>(SOUND_QUEUE)

        /** The computer records now. */
        @Volatile private var recording = false

        override val failure get() = PlugError.SOUND_ENDED
        override val command = listOf(
            paths.plugsnd.path, node.name.filter { it.isDigit() }.dropLast(1),
            SoundCard.SPEAKER_RATE.toString(), SoundCard.SPEAKER_CHANNELS.toString(),
            SoundCard.MICROPHONE_RATE.toString(), SoundCard.MICROPHONE_CHANNELS.toString(),
        )

        override fun send(data: ByteArray) {
            // Nobody listens any more. What is still on its way must not wait for the next one who does.
            if (!recording || data.size > SoundCard.BLOCK) return
            // Half a sample would turn all that follows into noise.
            if (data.size % (2 * SoundCard.MICROPHONE_CHANNELS) != 0) return
            // Old sound is worth nothing.
            while (!queue.offer(data)) queue.poll()
        }

        override fun hear(from: InputStream) {
            val input = DataInputStream(from.buffered())
            try {
                while (true) {
                    val head = input.readInt()
                    val length = head and 0xFFFFFF
                    if (length > SoundCard.BLOCK) throw IOException("a block of $length bytes")
                    val data = ByteArray(length + 1)
                    data[0] = (head ushr 24).toByte()
                    input.readFully(data, 1, length)
                    val message = SoundCard.Message.parse(data)
                    if (message is SoundCard.Message.Microphone) record(message.on)
                    if (message != null) event(Wire.EVENT_DATA, Wire.encodeData(DeviceKind.SOUND_CARD, data))
                }
            } catch (_: EOFException) {
                // The program ended.
            }
        }

        private fun record(on: Boolean) {
            recording = on
            queue.clear()
        }

        override fun ended() {
            record(false)
            for (line in listOf("Tspeaker off", "Tmicrophone off")) {
                event(Wire.EVENT_DATA, Wire.encodeData(DeviceKind.SOUND_CARD, line.toByteArray(Charsets.US_ASCII)))
            }
        }

        override fun next(): ByteArray? = queue.poll(200, TimeUnit.MILLISECONDS)

        override fun write(out: DataOutputStream, data: ByteArray) = out.write(data)
    }

    /**
     * A device whose pipes we move ourselves: see [PipeDevice]. What the bytes mean is up to the app. A
     * message is the number of a pipe and then its data. A number alone says to the app that the pipe
     * starts anew, and from the app that one message of that pipe has been dealt with, so that a long
     * document never piles up here or there.
     */
    private inner class Pipes(private val kind: DeviceKind, private val files: PipeFiles) : Port {
        @Volatile private var open = true
        @Volatile override var delivered = 0
            private set
        private val channels = CopyOnWriteArrayList<FileChannel>()
        private val pipes = files.device.endpoints
        private val toComputer = List(pipes.size) { ArrayBlockingQueue<ByteArray>(PIPE_QUEUE) }
        private val room = List(pipes.size) { Semaphore(PIPE_AHEAD) }

        /** The size of one packet on this cable, or 0 while no computer has switched the device on. */
        private var packet = 0

        /** Goes up whenever a computer switches the device on or off. */
        private var turns = 0
        private val turning = Object()

        /** At which turn each pipe was last heard, and whether the app knows when that is over. */
        private val heardAt = IntArray(pipes.size)
        private val isFresh = BooleanArray(pipes.size) { true }

        /** Which pipes are waiting for the computer just now. */
        private val reading = arrayOfNulls<FileChannel>(pipes.size)

        /** The newest report of each kind, for a computer that asks instead of waiting. */
        private val last = ConcurrentHashMap<Int, ByteArray>()

        /** How much is about to come through the first pipe, as far as the computer has said so. */
        private var coming = 0

        /** The rest of what was coming will never come. */
        private var given = false

        /** Tells when there is something to read on the control file. */
        @Volatile private var watcher: Process? = null

        /** Last, because they use everything above. */
        private val threads = pipes.indices.map { n -> thread(name = "$kind-$n", isDaemon = true) { if (pipes[n].toComputer) write(n) else read(n) } } +
            thread(name = "$kind-control", isDaemon = true) { control() }

        override val name: String get() = kind.name
        override val isClosed: Boolean get() = threads.none { it.isAlive }
        override fun checkStall() = Unit

        override fun send(data: ByteArray) {
            val pipe = data.firstOrNull()?.toInt() ?: return
            when {
                pipe !in pipes.indices -> Unit
                !pipes[pipe].toComputer -> if (room[pipe].availablePermits() < PIPE_AHEAD) room[pipe].release()
                pipes[pipe].interrupt -> {
                    // Only the newest value counts, and nobody has to be there.
                    if (data.size > 1) last[data[1].toInt()] = data.copyOfRange(1, data.size)
                    while (!toComputer[pipe].offer(data)) toComputer[pipe].poll()
                }
                !toComputer[pipe].offer(data) -> log("$kind: pipe $pipe is full")
            }
        }

        private fun turn(size: Int) {
            val stale = synchronized(turning) {
                // Answers to a computer that is gone.
                for (queue in toComputer) queue.clear()
                packet = size
                turns++
                coming = 0
                given = false
                turning.notifyAll()
                reading.filterIndexed { n, _ -> !isFresh[n] }
            }
            // A read that began a moment too late doesn't break by itself: it would wait for the next connection.
            for (channel in stale) {
                try {
                    channel?.close()
                } catch (_: IOException) {
                }
            }
            if (files.device.following != null) order(ByteArray(0))
        }

        private fun order(data: ByteArray) = event(Wire.EVENT_DATA, Wire.encodeData(kind, byteArrayOf(PipeDevice.ORDER) + data))

        /**
         * The computer says how much comes next. It may have given up in the middle of what came before,
         * and a read that still waits for the rest of that would swallow the beginning of this.
         */
        private fun expect(bytes: Int) {
            val stale = synchronized(turning) {
                val until = System.nanoTime() + 200_000_000
                while (coming > 0) {
                    val left = (until - System.nanoTime()) / 1_000_000
                    if (left <= 0) break
                    turning.wait(left)
                }
                val late = coming > 0
                coming = bytes
                given = late
                if (late) reading[0] else null
            }
            runCatching { stale?.close() }
        }

        /**
         * Waits for a computer, and tells the app when it isn't the same connection as before: half a
         * question must not mix with the next one. One packet at a time then, because a computer doesn't say
         * when a message ends that fills its last packet, and a longer read would wait for ever.
         */
        private fun ready(n: Int, channel: FileChannel): Int {
            synchronized(turning) {
                if (packet > 0 && turns == heardAt[n]) {
                    reading[n] = channel
                    return packet
                }
            }
            fresh(n)
            synchronized(turning) {
                while (packet == 0 && open) turning.wait(1000)
                heardAt[n] = turns
                reading[n] = channel
                return packet
            }
        }

        /** A pipe broke. The news why may come a moment later, and must not be taken for the next connection. */
        private fun broken(n: Int) {
            fresh(n)
            synchronized(turning) {
                if (turns == heardAt[n] && open) turning.wait(1000)
            }
        }

        /**
         * The first data of a connection can overtake the news that there is one: computers switch a device
         * on two or three times in a row and then ask at once.
         */
        private fun settle(n: Int) {
            Thread.sleep(SETTLE_MS)
            synchronized(turning) {
                heardAt[n] = turns
                isFresh[n] = false
            }
        }

        private fun fresh(n: Int) {
            synchronized(turning) {
                if (isFresh[n]) return
                isFresh[n] = true
            }
            event(Wire.EVENT_DATA, Wire.encodeData(kind, byteArrayOf(n.toByte())))
        }

        private fun control() {
            while (open) {
                try {
                    val program = ProcessBuilder(paths.plugwait.path, files.news.path).redirectErrorStream(true).start()
                    watcher = program
                    if (!open) program.destroy()
                    listen(program)
                    program.destroy()
                } catch (e: IOException) {
                    if (open) log("$kind watcher: $e")
                }
                if (!rest()) return
            }
        }

        private fun listen(program: Process) {
            while (open && program.inputStream.read() >= 0) {
                news()
                program.outputStream.write(0)
                program.outputStream.flush()
            }
        }

        /** Reads one piece of news. If there is more, the watcher says so at once. */
        private fun news() {
            val buffer = ByteBuffer.allocate(PipeFiles.EVENT_BYTES)
            try {
                if (files.control.read(buffer) < PipeFiles.EVENT_BYTES) return
                val event = buffer.array()
                when (PipeFiles.type(event)) {
                    PipeFiles.EVENT_ENABLE -> turn(controller.packetSize())
                    PipeFiles.EVENT_DISABLE -> turn(0)
                    PipeFiles.EVENT_SETUP -> answer(PipeFiles.setup(event))
                }
            } catch (e: IOException) {
                if (open && files.control.isOpen) log("$kind control: $e")
            }
        }

        private fun answer(ask: PipeDevice.Setup) {
            val data = files.device.answer(ask, last)
            // Going the wrong way is how FunctionFS says no.
            val answering = ask.toComputer == (data != null)
            val following = files.device.following
            try {
                if (!ask.toComputer && data != null && following != null) {
                    val body = ByteBuffer.allocate(maxOf(1, ask.length))
                    val got = files.control.read(body)
                    val order = body.array().copyOf(minOf(ask.length, maxOf(0, got)))
                    val bytes = following(ask.request, order)
                    last[PipeDevice.REFUSED] = byteArrayOf(if (bytes < 0) 1 else 0)
                    if (bytes > 0) expect(bytes)
                    if (bytes >= 0) order(byteArrayOf(ask.request.toByte()) + order)
                } else if (answering) files.control.write(ByteBuffer.wrap(data?.copyOf(minOf(data.size, ask.length)) ?: ByteArray(1)))
                else files.control.read(ByteBuffer.allocate(maxOf(1, ask.length)))
            } catch (e: IOException) {
                if (data != null && open) log("$kind answer: $e")
            }
        }

        /** One packet, or as much as the computer has promised: that is many times faster. */
        private fun wanted(n: Int, packet: Int): Int = synchronized(turning) {
            if (n != 0 || packet == 0 || coming <= packet) packet else minOf(PIECE, (coming + packet - 1) / packet * packet)
        }

        private fun read(n: Int) = pipe(n) { channel ->
            val buffer = ByteBuffer.allocateDirect(maxOf(PipeDevice.LARGEST_PACKET, if (files.device.following != null) PIECE else 0))
            while (open) {
                room[n].acquire()
                var got = 0
                try {
                    (buffer as Buffer).clear()
                    (buffer as Buffer).limit(wanted(n, ready(n, channel)))
                    if (!open) return@pipe
                    got = channel.read(buffer)
                } catch (e: IOException) {
                    if (!synchronized(turning) { given.also { given = false } }) broken(n)
                    throw e
                } finally {
                    synchronized(turning) { reading[n] = null }
                    if (got <= 0) room[n].release()
                }
                if (got <= 0) continue
                if (isFresh[n]) settle(n)
                val data = ByteArray(got + 1)
                data[0] = n.toByte()
                (buffer as Buffer).flip()
                buffer.get(data, 1, got)
                event(Wire.EVENT_DATA, Wire.encodeData(kind, data))
                // Only now, or the next order could overtake these.
                if (n == 0 && files.device.following != null) synchronized(turning) {
                    coming = maxOf(0, coming - got)
                    turning.notifyAll()
                }
            }
        }

        private fun write(n: Int) = pipe(n) { channel ->
            while (open) {
                val data = toComputer[n].poll(200, TimeUnit.MILLISECONDS) ?: continue
                var at = 1
                while (at < data.size) {
                    // A computer waits for more after a full packet, so the last one is never full.
                    val left = data.size - at
                    val size = if (files.device.stream && left % PipeDevice.SMALLEST_PACKET == 0) left - 1 else left
                    at += channel.write(ByteBuffer.wrap(data, at, size))
                }
                delivered++
            }
        }

        /** Opens a pipe again each time that the computer went away in the middle. */
        private fun pipe(n: Int, work: (FileChannel) -> Unit) {
            while (open) {
                try {
                    files.open(n).use { channel ->
                        channels.add(channel)
                        try {
                            work(channel)
                        } finally {
                            channels.remove(channel)
                        }
                    }
                } catch (_: InterruptedException) {
                    return
                } catch (e: IOException) {
                    if (pipes[n].toComputer) toComputer[n].clear()
                    // Without a computer every pipe ends like this, so only surprises are worth a line.
                    if (open && hostReady) log("$kind pipe $n: $e")
                }
                if (!rest()) return
            }
        }

        private fun rest(): Boolean = try {
            Thread.sleep(200)
            true
        } catch (_: InterruptedException) {
            false
        }

        override fun close(): Boolean {
            open = false
            watcher?.destroy()
            turn(0)
            for (attempt in 0 until 10) {
                if (isClosed) return true
                for (t in threads) t.interrupt()
                for (c in channels) runCatching { c.close() }
                runCatching { files.control.close() }
                for (t in threads) t.join(50)
            }
            log("$kind: a pipe would not close")
            return isClosed
        }
    }

    /**
     * One device node with its own threads, so that a stuck computer never blocks the app.
     * File channels are used because closing one also ends a read or write that is still waiting.
     */
    private inner class Channel(private val kind: DeviceKind, private val node: File) : Port {
        private val queue = ArrayBlockingQueue<ByteArray>(QUEUE)
        @Volatile private var open = true
        @Volatile private var sink: FileChannel? = null
        @Volatile private var source: FileChannel? = null
        private val writer = thread(name = "write-$kind", isDaemon = true) { writeLoop() }

        /** When Caps Lock changed its light, in [System.nanoTime]. It may be on from the start. */
        private val capsChanges = ArrayBlockingQueue<Long>(50)
        private var capsOn: Boolean? = null
        @Volatile private var reader = if (controller.sendsBack(kind)) listen() else null

        override val name: String get() = kind.name
        override val isClosed: Boolean get() = !writer.isAlive && reader?.isAlive != true

        /**
         * A security key is asked the moment the computer knows it, which may be before we have looked at
         * the state again. The computer doesn't ask twice, and who asks is there.
         */
        @Volatile private var asked = false
        private val canSend: Boolean get() = hostReady || asked

        /** Something was dropped, so the computer may believe that a key is still down. */
        @Volatile private var dropped = false
        @Volatile private var writingSince = 0L

        @Volatile override var delivered = 0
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

        override fun send(data: ByteArray) {
            // Keys pressed while no computer listens must not arrive later in some other window.
            if (canSend && open && queue.offer(data)) return
            drop()
        }

        private fun drop() {
            queue.clear()
            dropped = true
        }

        /** A computer that doesn't read for a while won't want the old keys once it does again. */
        override fun checkStall() {
            val since = writingSince
            if (since == 0L || System.nanoTime() - since < STALL_NANOS || queue.isEmpty()) return
            drop()
            // Before a map program opens the port nobody reads where the phone is, and that is no fault.
            if (kind != DeviceKind.GPS) event(Wire.EVENT_STALLED, Wire.text(kind.name))
        }

        override fun close(): Boolean {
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
                    if (!canSend) {
                        if (next != null) drop()
                        continue
                    }
                    if (dropped) {
                        dropped = false
                        LetGo.of(kind).forEach { deliver(it) }
                    }
                    val data = next ?: continue
                    if (!deliver(data) && open) {
                        // Computers often reset a new device once. Give it a moment, then try again.
                        Thread.sleep(400)
                        if (!canSend || !deliver(data)) drop()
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
                            if (n > 0 && kind == DeviceKind.SECURITY_KEY) asked = true
                            if (n > 0 && (kind == DeviceKind.SERIAL || kind == DeviceKind.SECURITY_KEY)) {
                                event(Wire.EVENT_DATA, Wire.encodeData(kind, buffer.array().copyOf(n)))
                            }
                        }
                    }
                } catch (e: IOException) {
                    asked = false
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
        private const val AWAY = "not attached"
        private const val RETRY_MILLIS = 5000L
        private const val QUIET_MILLIS = 1500L

        private const val USB_STATE = "sys.usb.state"
        private const val CHECK_SECONDS = 12

        /** The bit of the Caps Lock light in what a computer sends to a keyboard. */
        private const val CAPS_LIGHT = 2
        private val FACTS = listOf(
            "ro.board.platform", "sys.usb.controller", "sys.usb.config", USB_STATE, "persist.sys.usb.config",
            "init.svc.vendor.usb-gadget-hal", "ro.usb.uvc.enabled",
        )
        private val BLUETOOTH_TAGS = listOf(
            "HidDeviceService", "BluetoothHidDevice", "HidDeviceNativeInterface", "BluetoothHidDeviceServiceJni", "bt_btif_hd", "bt_bta_hd", "bt_hidd",
        )
        private const val QUEUE = 5000
        private const val REPEAT_MILLIS = 400L

        private const val PIPE_QUEUE = 256

        /** Messages that the app may still be busy with before the computer has to wait. */
        private const val PIPE_AHEAD = 256

        /** The kernel wants the memory for one read in one block, so not too much at once. */
        private const val PIECE = 16384
        private const val SETTLE_MS = 100L

        /** A third of a second in blocks of ten milliseconds. */
        private const val SOUND_QUEUE = 32
        private const val STALL_NANOS = 2_000_000_000L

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
