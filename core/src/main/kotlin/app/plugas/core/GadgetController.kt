// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import app.plugas.core.screen.Gud
import app.plugas.core.key.KeyHid
import java.io.File
import java.io.IOException

/** Runs a fixed program with separate arguments, never a shell line made from data. */
typealias Exec = (List<String>) -> String

data class Plugged(
    val request: PlugRequest,
    val controller: String,
    /** The phone's own gadget that has to come back afterwards; empty if none was connected. */
    val systemGadget: String,
    val nodes: Map<DeviceKind, File>,
)

data class SystemPort(val gadget: String, val state: String, val functions: List<String>) {
    override fun toString() = if (gadget.isEmpty()) "nothing connected" else "$gadget $state ${functions.joinToString(" ")}"
}

/**
 * Switches the USB port between the phone's own identity and ours.
 *
 * The rule that keeps ADB and file transfer safe: the phone's gadget (usually g1) is only ever
 * disconnected from the controller and connected again. Nothing inside it is created, changed or
 * deleted. Our gadget is a separate directory that is built completely before the switch, so a
 * mistake in it can't cost the phone its connection. ConfigFS lives in memory, so a restart always
 * brings back the original state.
 */
class GadgetController(
    private val paths: Paths,
    private val journal: Journal,
    private val scanner: Scanner,
    private val controllerHint: () -> String,
    private val exec: Exec,
    private val startWatchdog: (ours: File, system: File?, controller: String) -> Watchdog,
    private val log: (String) -> Unit,
) {
    private val ours = File(paths.gadgets, NAME)
    private var watchdog: Watchdog? = null

    @Volatile var plugged: Plugged? = null
        private set

    fun plug(request: PlugRequest): Plugged {
        if (plugged != null) throw PlugException(PlugError.ALREADY_PLUGGED, plugged.toString())
        if (!paths.gadgets.isDirectory) throw PlugException(PlugError.NO_CONFIGFS, paths.gadgets.path)
        val room = scanner.room()
        if (room != Room.OPEN) throw PlugException(PlugError.USB_CLOSED, "$room")
        if (request.kinds.isEmpty() || request.kinds.any { it !in DeviceKind.pluggable }) {
            throw PlugException(PlugError.BAD_REQUEST, request.kinds.toString())
        }
        val image = checkImage(request)
        for ((kind, program) in listOf(DeviceKind.WEBCAM to paths.plugcam, DeviceKind.SOUND_CARD to paths.plugsnd) + DeviceKind.pluggable.filter { PipeDevice.of(it) != null }.map { it to paths.plugwait }) {
            if (kind in request.kinds && !program.canExecute()) throw PlugException(PlugError.NO_PROGRAM, program.path)
        }
        if (hasLeftovers()) recover()

        val gadgets = scanner.readGadgets()
        val controller = pickController(gadgets)
            ?: throw PlugException(PlugError.NO_CONTROLLER, paths.controllers.path)
        val system = gadgets.firstOrNull { it.controller == controller }?.name.orEmpty()

        try {
            build(request, image)
        } catch (e: IOException) {
            dismantle()
            throw PlugException(PlugError.BUILD_FAILED, e.message.orEmpty(), e)
        }

        if (system.isNotEmpty()) journal.rememberController(controller)
        journal.beginSession(request.kinds.joinToString(",") { it.name })
        val systemDir = if (system.isEmpty()) null else File(paths.gadgets, system)
        watchdog = try {
            startWatchdog(ours, systemDir, controller)
        } catch (e: IOException) {
            // Without the safety net nothing is switched.
            dismantle()
            journal.endSession()
            throw PlugException(PlugError.BUILD_FAILED, e.message.orEmpty(), e)
        }
        try {
            if (systemDir != null) {
                try {
                    GadgetFs.write(File(systemDir, "UDC"), "")
                } catch (e: IOException) {
                    throw PlugException(PlugError.SYSTEM_UNBIND_FAILED, e.message.orEmpty(), e)
                }
            }
            try {
                bind(ours, controller)
            } catch (e: IOException) {
                throw PlugException(PlugError.BIND_FAILED, e.message.orEmpty(), e)
            }
            val nodes = findNodes(request.kinds)
            return Plugged(request, controller, system, nodes).also { plugged = it }
        } catch (failure: Exception) {
            // Whatever it was, foreseen or not, the phone must not be left without its own USB.
            val e = failure as? PlugException ?: PlugException(PlugError.INTERNAL, failure.toString(), failure)
            log("plug failed, going back: ${e.message}")
            val restored = try {
                restore(system, controller)
            } catch (r: PlugException) {
                log("${r.message}")
                false
            }
            if (!restored) throw PlugException(PlugError.RESTORE_INCOMPLETE, e.message.orEmpty(), e)
            throw e
        }
    }

    /** Call only after every device node is closed: old kernels crash if one outlives its gadget. */
    fun unplug(keepGadget: Boolean = false) {
        val p = plugged ?: throw PlugException(PlugError.NOT_PLUGGED, "")
        // Stays set until the phone is back to normal, so that a failed attempt can be repeated.
        if (!restore(p.systemGadget, p.controller, keepGadget)) {
            throw PlugException(PlugError.RESTORE_INCOMPLETE, "${p.systemGadget} -> ${p.controller}")
        }
        plugged = null
        // Nothing was connected when we started. Offer the phone's own gadget the port anyway.
        if (p.systemGadget.isEmpty()) recover()
    }

    /** Disconnects from the computer but keeps the gadget, which wakes writers that are stuck. */
    fun disconnect() {
        if (plugged == null) return
        try {
            GadgetFs.write(File(ours, "UDC"), "")
        } catch (e: IOException) {
            log("disconnect: ${e.message}")
        }
    }

    /** Clears up what an earlier session left behind and reconnects the phone's own gadget. */
    fun recover(): Boolean {
        if (plugged != null) return true
        // Nothing of ours was ever in there, and there it is better not to touch anything.
        if (scanner.room().let { it == Room.SINGLE || it == Room.REFUSED }) throw PlugException(PlugError.USB_CLOSED, "recover")
        if (!hasLeftovers()) {
            // The watchdog puts the phone's USB back, but these are left to us.
            PipeFiles.clear(paths, exec)
            if (systemConnected()) return true
        }
        val gadgets = scanner.readGadgets()
        val controller = pickController(gadgets) ?: return false
        dismantle()
        if (systemConnected()) return true
        // Android always calls its own gadget g1; fall back to one that is ready to connect.
        val system = gadgets.filter { it.name != NAME && it.linked.isNotEmpty() }
            .let { list -> list.firstOrNull { it.name == "g1" } ?: list.firstOrNull() }
        if (system != null) return restore(system.name, controller)
        askAndroid()
        return waitFor(SYSTEM_TRIES) { systemConnected() }
    }

    private fun pickController(gadgets: List<GadgetInfo>) =
        Controllers.pick(paths, gadgets, controllerHint(), journal.controller())

    /** False if something else disconnected our gadget. */
    fun holdsPort(): Boolean = GadgetFs.read(File(ours, "UDC")).isNotEmpty()

    fun hasLeftovers(): Boolean = plugged == null && GadgetFs.inUse(ours)

    fun state(): String {
        val p = plugged ?: return STATE_NONE
        return GadgetFs.read(File(paths.controllers, "${p.controller}/state")).ifEmpty { STATE_UNKNOWN }
    }

    /** How much goes into one packet at the speed that phone and computer have agreed on. */
    fun packetSize(): Int = when (GadgetFs.read(File(paths.controllers, "${plugged?.controller}/current_speed"))) {
        "low-speed", "full-speed" -> 64
        "super-speed", "super-speed-plus" -> 1024
        else -> 512
    }

    /** The phone's own gadget and how its connection to the computer stands. */
    fun systemPort(): SystemPort {
        val g = scanner.readGadgets().firstOrNull { it.name != NAME && it.controller.isNotEmpty() }
            ?: return SystemPort("", STATE_NONE, emptyList())
        val state = GadgetFs.read(File(paths.controllers, "${g.controller}/state")).ifEmpty { STATE_UNKNOWN }
        return SystemPort(g.name, state, g.linked)
    }

    /**
     * True if the computer sends something on this node that has to be read: serial data, or the
     * keyboard lights on kernels that can't route them over the control pipe.
     */
    fun sendsBack(kind: DeviceKind): Boolean = kind == DeviceKind.SERIAL || kind == DeviceKind.GPS ||
        "hid" in kind.functions && GadgetFs.read(File(ours, "functions/${functionName(kind)}/no_out_endpoint")) != "1"

    private fun systemConnected(): Boolean =
        scanner.readGadgets().any { it.name != NAME && it.controller.isNotEmpty() }

    private fun restore(system: String, controller: String, keepGadget: Boolean = false): Boolean {
        if (keepGadget) disconnect() else dismantle()
        val back = system.isEmpty() || reconnect(File(paths.gadgets, system), controller)
        val released = GadgetFs.read(File(ours, "UDC")).isEmpty()
        if (back && released) {
            watchdog?.finish()
            watchdog = null
            journal.endSession()
        }
        return back && released
    }

    private fun reconnect(gadget: File, controller: String): Boolean {
        val udc = File(gadget, "UDC")
        for (attempt in 0 until 10) {
            // Android may have reconnected by itself in the meantime, which is just as good.
            if (GadgetFs.read(udc).isNotEmpty()) return true
            try {
                bind(gadget, controller)
                return true
            } catch (e: IOException) {
                log("reconnect ${gadget.name}: ${e.message}")
                Thread.sleep(200)
            }
        }
        askAndroid()
        return waitFor(SYSTEM_TRIES) { GadgetFs.read(udc).isNotEmpty() }
    }

    /**
     * Android may have emptied its gadget while it was disconnected, or a part of it, such as ADB,
     * isn't ready. Switching Android's own USB setting off and on makes it set everything up again.
     */
    private fun askAndroid() {
        fun svc(vararg words: String): String = try {
            exec(listOf("svc", "usb") + words)
        } catch (e: IOException) {
            log("svc usb ${words.first()}: ${e.message}")
            ""
        }
        log("asking Android to set up USB again")
        val functions = svc("getFunctions").lines().last().trim()
        svc("resetUsbGadget")
        if (waitFor(10) { systemConnected() }) return
        svc("setFunctions")
        if (functions.matches(Regex("[a-z0-9_]+(,[a-z0-9_]+)*"))) svc("setFunctions", functions)
    }

    private fun waitFor(tries: Int, done: () -> Boolean): Boolean {
        for (attempt in 0 until tries) {
            if (done()) return true
            Thread.sleep(200)
        }
        return done()
    }

    private fun bind(gadget: File, controller: String) {
        val udc = File(gadget, "UDC")
        GadgetFs.write(udc, controller)
        if (GadgetFs.read(udc) != controller) throw IOException("${udc.path}: the kernel did not keep $controller")
    }

    private fun checkImage(request: PlugRequest): File? {
        if (DeviceKind.DISK !in request.kinds && DeviceKind.CDROM !in request.kinds) return null
        val image = request.image ?: throw PlugException(PlugError.BAD_IMAGE, "none chosen")
        val file = try {
            Images.require(paths, image.path)
        } catch (e: IOException) {
            throw PlugException(PlugError.BAD_IMAGE, e.message.orEmpty(), e)
        }
        if (DeviceKind.CDROM in request.kinds && file.length() !in Images.CD_SIZES) {
            throw PlugException(PlugError.CD_SIZE, "${file.length()} bytes")
        }
        if (DeviceKind.DISK in request.kinds && image.writable) checkSpace(file)
        // Two writers on one file system would destroy it.
        val target = file.path
        for (g in GadgetFs.list(paths.gadgets)) for (f in GadgetFs.list(File(g, "functions"))) {
            for (lun in GadgetFs.list(f).filter { it.name.startsWith("lun.") }) {
                val used = GadgetFs.read(File(lun, "file"))
                if (g.name != NAME && used.isNotEmpty() && File(used).canonicalPath == target) {
                    throw PlugException(PlugError.IMAGE_IN_USE, g.name)
                }
            }
        }
        return file
    }

    /** An image may take less space than its size says. The computer could then fill up the phone. */
    private fun checkSpace(image: File) {
        val taken = try {
            exec(listOf("stat", "-c", "%b %B", image.path)).split(' ').map { it.toLong() }.let { it[0] * it[1] }
        } catch (e: Exception) {
            return log("space taken by the image: $e")
        }
        val missing = image.length() - taken
        if (missing > 0 && image.usableSpace - missing < Images.RESERVE) {
            throw PlugException(PlugError.NO_SPACE, "the image may still grow by $missing bytes")
        }
    }

    private fun build(request: PlugRequest, image: File?) {
        val kinds = request.kinds
        if (!ours.exists()) GadgetFs.mkdir(ours)
        // The Linux Foundation's numbers for a gadget made of several functions.
        GadgetFs.write(File(ours, "idVendor"), if (DeviceKind.DISPLAY in kinds) "0x%04x".format(Gud.VENDOR) else "0x1d6b")
        GadgetFs.write(File(ours, "idProduct"), if (DeviceKind.DISPLAY in kinds) "0x%04x".format(Gud.PRODUCT) else "0x0104")
        // Windows remembers a device by its numbers, so every combination gets a serial number of its own, and
        // a revision as far as the four digits go.
        GadgetFs.write(File(ours, "bcdDevice"), "0x%04x".format(revision(kinds)))
        GadgetFs.write(File(ours, "bcdUSB"), "0x0200")
        // "See the interface association": needed for functions with more than one interface. Only for those,
        // because the firmware of many computers then doesn't take a keyboard for one before a system runs.
        val associated = kinds.any { it.interfaces > 1 }
        GadgetFs.write(File(ours, "bDeviceClass"), if (associated) "0xEF" else "0x00")
        GadgetFs.write(File(ours, "bDeviceSubClass"), if (associated) "0x02" else "0x00")
        GadgetFs.write(File(ours, "bDeviceProtocol"), if (associated) "0x01" else "0x00")

        val strings = File(ours, "strings/$ENGLISH")
        GadgetFs.mkdir(strings)
        GadgetFs.write(File(strings, "manufacturer"), "PlugAs")
        GadgetFs.write(File(strings, "product"), "PlugAs " + ordered(kinds).joinToString("+") { usbName(it) })
        // Deliberately not the phone's serial number.
        GadgetFs.write(File(strings, "serialnumber"), serial(kinds))

        val config = File(ours, "configs/c.1")
        GadgetFs.mkdir(config)
        GadgetFs.write(File(config, "MaxPower"), "100")
        val configStrings = File(config, "strings/$ENGLISH")
        GadgetFs.mkdir(configStrings)
        GadgetFs.write(File(configStrings, "configuration"), "PlugAs")

        for (kind in ordered(kinds)) {
            if (kind == DeviceKind.SOUND_CARD) {
                val sound = SoundCard.build(File(ours, "functions"), "sound", journal.crashedProbes())
                GadgetFs.link(File(config, sound.name), sound)
                continue
            }
            val function = File(ours, "functions/${functionName(kind)}")
            GadgetFs.mkdir(function)
            configure(kind, function, request, image)
            // The kernel wants to know what the device looks like before it is connected.
            PipeDevice.of(kind, request.panel)?.let { pipes[kind] = PipeFiles.mount(paths, kind, it, function.name.substringAfter('.'), exec) }
            GadgetFs.link(File(config, function.name), function)
        }
    }

    /** The devices that go through FunctionFS, while a gadget is there. */
    val pipes = HashMap<DeviceKind, PipeFiles>()

    /** Takes our gadget apart. The files of FunctionFS must be closed by now, all but the one we hold. */
    private fun dismantle() {
        GadgetFs.dismantle(ours).forEach { log("clean-up: $it") }
        for (p in pipes.values) p.remove()
        pipes.clear()
        PipeFiles.clear(paths, exec)
    }

    private fun configure(kind: DeviceKind, dir: File, request: PlugRequest, image: File?) {
        when (kind) {
            DeviceKind.KEYBOARD, DeviceKind.SCANNER ->
                hid(dir, protocol = 1, subclass = 1, length = 8, HidDescriptors.KEYBOARD)
            DeviceKind.MOUSE ->
                hid(dir, protocol = 0, subclass = 0, HidDescriptors.POINTER_REPORT_LENGTH, HidDescriptors.POINTER)
            DeviceKind.GAMEPAD ->
                hid(dir, protocol = 0, subclass = 0, HidDescriptors.GAMEPAD_REPORT_LENGTH, HidDescriptors.GAMEPAD)
            DeviceKind.TOUCHSCREEN ->
                hid(dir, protocol = 0, subclass = 0, HidDescriptors.TOUCH_REPORT_LENGTH, HidDescriptors.TOUCH)
            DeviceKind.PEN ->
                hid(dir, protocol = 0, subclass = 0, HidDescriptors.PEN_REPORT_LENGTH, HidDescriptors.PEN)
            DeviceKind.WHEEL ->
                hid(dir, protocol = 0, subclass = 0, HidDescriptors.WHEEL_REPORT_LENGTH, HidDescriptors.WHEEL)
            DeviceKind.DIAL ->
                hid(dir, protocol = 0, subclass = 0, HidDescriptors.POINTER_REPORT_LENGTH, HidDescriptors.DIAL)
            // Its questions come through an endpoint of their own, as the standard for security keys wants it.
            DeviceKind.SECURITY_KEY ->
                hid(dir, protocol = 0, subclass = 0, KeyHid.PACKET, HidDescriptors.SECURITY_KEY, lights = false)
            DeviceKind.DISK, DeviceKind.CDROM -> {
                val cdrom = kind == DeviceKind.CDROM
                val readOnly = cdrom || request.image?.writable != true
                val lun = File(dir, "lun.0")
                // These must be set before the file: the kernel locks them once a medium is in.
                GadgetFs.write(File(lun, "removable"), "1")
                GadgetFs.write(File(lun, "cdrom"), if (cdrom) "1" else "0")
                GadgetFs.write(File(lun, "ro"), if (readOnly) "1" else "0")
                GadgetFs.writeOptional(File(lun, "nofua"), "0")
                GadgetFs.write(File(lun, "file"), image!!.path)
            }
            DeviceKind.MIDI -> GadgetFs.write(File(dir, "id"), MIDI_ID)
            DeviceKind.WEBCAM -> Webcam.build(dir)
            else -> Unit
        }
    }

    private fun hid(dir: File, protocol: Int, subclass: Int, length: Int, descriptor: ByteArray, lights: Boolean = true) {
        GadgetFs.write(File(dir, "protocol"), protocol.toString())
        GadgetFs.write(File(dir, "subclass"), subclass.toString())
        GadgetFs.write(File(dir, "report_length"), length.toString())
        // Lights such as Caps Lock then travel over the control pipe, so nobody has to read them.
        // Unread lights on an endpoint of their own can stall the keyboard on some computers.
        if (lights) GadgetFs.writeOptional(File(dir, "no_out_endpoint"), "1")
        GadgetFs.write(File(dir, "report_desc"), descriptor)
    }

    /** Device numbers depend on what else exists on the phone, so they are read and never assumed. */
    private fun findNodes(kinds: Set<DeviceKind>): Map<DeviceKind, File> {
        val nodes = LinkedHashMap<DeviceKind, File>()
        for (kind in kinds) {
            fun number(name: String) = GadgetFs.read(File(ours, "functions/${functionName(kind)}/$name"))
            val node = when (kind) {
                DeviceKind.KEYBOARD, DeviceKind.MOUSE, DeviceKind.GAMEPAD, DeviceKind.TOUCHSCREEN, DeviceKind.SCANNER, DeviceKind.SECURITY_KEY,
                DeviceKind.PEN, DeviceKind.WHEEL, DeviceKind.DIAL ->
                    File(paths.dev, "hidg" + number("dev").substringAfter(':'))
                DeviceKind.SERIAL, DeviceKind.GPS -> File(paths.dev, "ttyGS" + number("port_num"))
                DeviceKind.MIDI -> File(paths.dev, "snd/midiC${midiCard()}D0")
                DeviceKind.WEBCAM -> File(paths.dev, videoNode())
                DeviceKind.PRINTER, DeviceKind.SMART_CARD, DeviceKind.SENSORS, DeviceKind.DISPLAY -> pipes.getValue(kind).dir
                DeviceKind.SOUND_CARD -> File(paths.dev, "snd/pcmC${soundCard()}D0c")
                else -> null
            } ?: continue
            waitFor(node)
            if (kind == DeviceKind.SERIAL || kind == DeviceKind.GPS) makeRaw(node)
            leaveAnswers(kind, node)
            nodes[kind] = node
        }
        return nodes
    }

    /** Otherwise the port behaves like a text console: it echoes input and rewrites line breaks. */
    private fun makeRaw(node: File) {
        try {
            exec(listOf("stty", "-F", node.path, "raw", "-echo"))
        } catch (e: IOException) {
            log("serial port stays in console mode: ${e.message}")
        }
    }

    /**
     * Newer kernels let a computer that asks for a report wait for 2.5 seconds, and can crash if the cable
     * goes in the middle of that. With the answer already there neither happens. A phone where this fails
     * works as before.
     */
    private fun leaveAnswers(kind: DeviceKind, node: File) {
        val answers = HidDescriptors.answers(kind)
        if (answers.isEmpty() || !paths.plughid.canExecute()) return
        try {
            exec(listOf(paths.plughid.path, node.path) + answers.flatMap { (id, data) -> listOf("$id", data.joinToString("") { "%02x".format(it) }) })
        } catch (e: IOException) {
            // 3 is an older kernel, which answers with zeros at once.
            if ("ended with 3" !in e.message.orEmpty()) log("no answers for $kind: ${e.message}")
        }
    }

    private fun midiCard(): String {
        for (attempt in 0 until 30) {
            for (card in GadgetFs.list(paths.asound).filter { it.name.matches(Regex("card\\d+")) }) {
                if (GadgetFs.read(File(card, "id")) == MIDI_ID) return card.name.removePrefix("card")
            }
            Thread.sleep(100)
        }
        throw PlugException(PlugError.NODE_MISSING, "no sound card for MIDI")
    }

    /** The phone's own cameras are in the same list, but don't hang below a gadget. */
    private fun videoNode(): String {
        for (attempt in 0 until 30) {
            GadgetFs.list(paths.video).firstOrNull { v ->
                v.name.matches(Regex("video\\d+")) && v.canonicalPath.split('/').any { it.startsWith("gadget") }
            }?.let { return it.name }
            Thread.sleep(100)
        }
        throw PlugException(PlugError.NODE_MISSING, "no video node")
    }

    /** The phone's own sound is in the same list, but doesn't hang below a gadget. MIDI is a card without "pcm". */
    private fun soundCard(): String {
        for (attempt in 0 until 30) {
            GadgetFs.list(paths.sound).firstOrNull { c ->
                c.name.matches(Regex("pcmC\\d+D0c")) && c.canonicalPath.split('/').any { it.startsWith("gadget") }
            }?.let { return it.name.removePrefix("pcmC").removeSuffix("D0c") }
            Thread.sleep(100)
        }
        throw PlugException(PlugError.NODE_MISSING, "no sound card")
    }

    /** The number by which the computer's questions about the picture are told from others. */
    fun streamingInterface(): Int {
        val read = GadgetFs.read(File(ours, "functions/${functionName(DeviceKind.WEBCAM)}/streaming/bInterfaceNumber")).toIntOrNull()
        // This is the second of the camera's two interfaces.
        val before = plugged?.request?.kinds.orEmpty().let { ordered(it) }.takeWhile { it != DeviceKind.WEBCAM }
        return read ?: before.sumOf { it.interfaces } + 1
    }

    private fun waitFor(node: File) {
        for (attempt in 0 until 30) {
            if (node.exists()) return
            Thread.sleep(100)
        }
        throw PlugException(PlugError.NODE_MISSING, node.path)
    }

    companion object {
        const val NAME = "plugas"
        const val MIDI_ID = "PlugAs"
        private const val SYSTEM_TRIES = 25
        const val STATE_NONE = "none"
        const val STATE_UNKNOWN = "unknown"
        private const val ENGLISH = "0x409"

        fun functionName(kind: DeviceKind): String = when (kind) {
            DeviceKind.KEYBOARD -> "hid.keyboard"
            DeviceKind.MOUSE -> "hid.mouse"
            DeviceKind.GAMEPAD -> "hid.gamepad"
            DeviceKind.TOUCHSCREEN -> "hid.touch"
            DeviceKind.SCANNER -> "hid.scanner"
            DeviceKind.DISK, DeviceKind.CDROM -> "mass_storage.disk"
            DeviceKind.SERIAL -> "acm.serial"
            DeviceKind.MIDI -> "midi.midi"
            DeviceKind.WEBCAM -> "uvc.camera"
            DeviceKind.SECURITY_KEY -> "hid.key"
            DeviceKind.PEN -> "hid.pen"
            DeviceKind.WHEEL -> "hid.wheel"
            DeviceKind.DIAL -> "hid.dial"
            DeviceKind.GPS -> "acm.gps"
            DeviceKind.PRINTER -> "ffs.plugas-printer"
            DeviceKind.SMART_CARD -> "ffs.plugas-card"
            DeviceKind.SENSORS -> "ffs.plugas-sensors"
            DeviceKind.DISPLAY -> "ffs.plugas-display"
            else -> throw PlugException(PlugError.BAD_REQUEST, kind.name)
        }

        private fun usbName(kind: DeviceKind): String = when (kind) {
            DeviceKind.KEYBOARD -> "Keyboard"
            DeviceKind.MOUSE -> "Mouse"
            DeviceKind.GAMEPAD -> "Gamepad"
            DeviceKind.TOUCHSCREEN -> "Touch"
            DeviceKind.SCANNER -> "Scanner"
            DeviceKind.DISK -> "Disk"
            DeviceKind.CDROM -> "CD-ROM"
            DeviceKind.SERIAL -> "Serial"
            DeviceKind.MIDI -> "MIDI"
            DeviceKind.WEBCAM -> "Camera"
            DeviceKind.SOUND_CARD -> "Sound"
            DeviceKind.SECURITY_KEY -> "Key"
            DeviceKind.PEN -> "Pen"
            DeviceKind.WHEEL -> "Wheel"
            DeviceKind.DIAL -> "Dial"
            DeviceKind.GPS -> "GPS"
            DeviceKind.PRINTER -> "Printer"
            DeviceKind.SMART_CARD -> "Card"
            DeviceKind.SENSORS -> "Sensors"
            DeviceKind.DISPLAY -> "Screen"
            else -> kind.name
        }

        /** Windows also remembers the order of the parts, so it has to stay when the app sorts them anew. */
        private fun ordered(kinds: Set<DeviceKind>) = kinds.sortedBy {
            // MIDI is a sound device too, and Linux looks for all the sound where the first of them is.
            if (it == DeviceKind.SOUND_CARD) DeviceKind.pluggable.indexOf(DeviceKind.MIDI) * 2 - 1 else DeviceKind.pluggable.indexOf(it) * 2
        }

        private fun number(kinds: Set<DeviceKind>) = 1 + kinds.sumOf { 1 shl DeviceKind.pluggable.indexOf(it) }

        /** Never the same for two combinations. */
        fun serial(kinds: Set<DeviceKind>) = number(kinds).let { if (it <= 9999) "PLUGAS%04X".format(revision(kinds)) else "PLUGAS-%X".format(it) }

        /** Stable for one combination and at most four decimal digits, as the field is BCD. */
        fun revision(kinds: Set<DeviceKind>): Int {
            val n = (number(kinds) - 1) % 9999 + 1
            return ((n / 1000 % 10) shl 12) or ((n / 100 % 10) shl 8) or ((n / 10 % 10) shl 4) or (n % 10)
        }
    }
}
