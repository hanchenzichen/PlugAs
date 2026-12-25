// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Finds out what this phone can do by asking the kernel to create one unused instance of each
 * function in a gadget that is never connected. The USB link the phone is using stays untouched.
 */
class Scanner(
    private val paths: Paths,
    private val journal: Journal,
    private val property: (String) -> String = { "" },
    private val log: (String) -> Unit,
) {
    private val kernel by lazy { Kernel.id(paths.kernelVersion) }
    private val proof by lazy { Kernel.roomForSecond(paths.classes, GadgetFs.read(paths.release), paths.symbols) }

    /** What is known without touching anything. */
    fun room(): Room = when {
        proof.isEmpty() -> Room.SINGLE
        journal.isRefused(kernel) -> Room.REFUSED
        journal.restart().isNotEmpty() || GADGET in journal.crashedProbes() -> Room.RESTARTED
        journal.isOpen(kernel) -> Room.OPEN
        else -> Room.UNTRIED
    }

    private fun restartReason() = REASONS.map { property(it) }.firstOrNull { it.isNotEmpty() }.orEmpty()

    /** Learns from an earlier boot. Before anything of this one is noted. */
    fun lookBack() = journal.absorbCrash(restartReason(), System.currentTimeMillis() - uptime())

    /** Looks only, until the user has [agreed] to a try or one has worked before. */
    fun scan(agreed: Boolean = false): ScanReport {
        lookBack()
        if (agreed && room() == Room.RESTARTED) journal.trustAgain()
        val before = room()
        if (before == Room.SINGLE) journal.noteOld()
        val configFs = paths.gadgets.isDirectory
        val gadgets = if (configFs) readGadgets() else emptyList()
        val errors = LinkedHashMap<String, String>()
        val probes = LinkedHashMap<String, ProbeResult>()
        if (configFs && (before == Room.OPEN || before == Room.UNTRIED && agreed)) probe(gadgets, probes, errors)
        val room = room()
        val restarted = journal.restart()
        val now = if (configFs) readGadgets() else emptyList()
        now.firstOrNull { it.name != GadgetController.NAME && it.controller.isNotEmpty() }?.let { journal.rememberController(it.controller) }
        return ScanReport(
            kernel = GadgetFs.read(paths.release),
            selinux = when (GadgetFs.read(File("/sys/fs/selinux/enforce"))) {
                "1" -> "enforcing"
                "0" -> "permissive"
                else -> "unknown"
            },
            configFs = configFs,
            controllers = Controllers.all(paths),
            gadgets = now,
            probes = probes,
            probeErrors = errors,
            hidInUse = now.filter { it.name != GadgetController.NAME }
                .sumOf { g -> g.functions.count { it.startsWith("hid.") } },
            lastFailure = journal.lastFailure(),
            room = room,
            restartFirst = room != Room.OPEN && journal.isPoisoned(),
            // Read only if there is something to explain.
            lastWords = if (Kernel.restartedByItself(restartReason())) Kernel.keptWords(paths.lastWords) else "",
            facts = linkedMapOf<String, String>().apply {
                val reason = restartReason()
                if (reason.isNotEmpty()) put("last restart", reason)
                if (restarted.isNotEmpty()) put("restarted by itself after", restarted)
                put("room for a second", proof.ifEmpty { "no proof, so never tried" })
                journal.touches().takeIf { it.isNotEmpty() }?.let { put("usb touched", it.joinToString("") { l -> "\n  $l" }) }
            },
        )
    }

    fun readGadgets(): List<GadgetInfo> = GadgetFs.list(paths.gadgets).filter { it.isDirectory }.map { g ->
        // The strings directory is left out on purpose: phone makers put the serial number in there.
        GadgetInfo(
            name = g.name,
            controller = GadgetFs.read(File(g, "UDC")),
            functions = GadgetFs.list(File(g, "functions")).map { it.name },
            linked = GadgetFs.list(File(g, "configs")).flatMap { c ->
                GadgetFs.list(c).filter { GadgetFs.isLink(it) }.map { it.canonicalFile.name }
            },
        )
    }

    private fun probe(
        gadgets: List<GadgetInfo>,
        probes: MutableMap<String, ProbeResult>,
        errors: MutableMap<String, String>,
    ) {
        val present = gadgets.flatMap { it.functions }.map { it.substringBefore('.') }.toSet()
        val crashed = journal.crashedProbes()
        val dir = File(paths.gadgets, GadgetController.NAME)
        try {
            if (!dir.exists()) {
                journal.beginProbe(GADGET)
                journal.touch("first gadget of our own")
                try {
                    GadgetFs.mkdir(dir)
                } catch (e: IOException) {
                    journal.refuse(kernel)
                    throw e
                } finally {
                    journal.endProbe()
                }
            }
            journal.open(kernel)
            for (type in DeviceKind.probeTypes) {
                probes[type] = when {
                    type in crashed -> ProbeResult.CRASHED
                    // Every HID gadget needs a free slot, so "present" alone would promise too much.
                    type in present && type != "hid" -> ProbeResult.PRESENT
                    else -> probeOne(dir, type, errors)
                }
            }
            if ("gsi" in present) probes["gsi"] = ProbeResult.PRESENT
        } catch (e: IOException) {
            // Some kernels refuse a second gadget altogether, whatever is in it. See [Room].
            log("scan stopped: ${e.message}")
            errors[GADGET] = e.message.orEmpty()
            for (type in DeviceKind.probeTypes) probes[type] = ProbeResult.REFUSED
        } finally {
            GadgetFs.dismantle(dir).forEach { log("scan clean-up: $it") }
        }
    }

    private fun probeOne(dir: File, type: String, errors: MutableMap<String, String>): ProbeResult {
        val instance = File(dir, "functions/$type.probe")
        journal.beginProbe(type)
        try {
            GadgetFs.mkdir(instance)
            GadgetFs.remove(instance)
            return ProbeResult.OK
        } catch (e: IOException) {
            val message = e.message.orEmpty()
            errors[type] = message
            return when {
                // ENODEV from the HID driver means that its four numbers are used up.
                type == "hid" && ("No such device" in message || "No space" in message) -> ProbeResult.SLOTS_FULL
                // ENOSYS is the answer of kernels that can't load modules.
                "No such file" in message || "not implemented" in message -> ProbeResult.MISSING
                else -> ProbeResult.FAILED
            }
        } finally {
            journal.endProbe()
        }
    }

    companion object {
        const val GADGET = "gadget"
        private val REASONS = listOf("sys.boot.reason", "ro.boot.bootreason")
    }
}

object Controllers {
    fun all(paths: Paths): List<ControllerInfo> = GadgetFs.list(paths.controllers).map {
        ControllerInfo(it.name, GadgetFs.read(File(it, "state")), GadgetFs.read(File(it, "maximum_speed")))
    }

    /**
     * The controller the phone itself uses wins. Some kernels also list a software-only dummy
     * controller, and a gadget bound to that one never reaches the computer.
     */
    fun pick(paths: Paths, gadgets: List<GadgetInfo>, vararg hints: String): String? {
        val names = GadgetFs.list(paths.controllers).map { it.name }
        gadgets.firstOrNull { it.controller in names && it.controller.isNotEmpty() }?.let { return it.controller }
        hints.firstOrNull { it in names }?.let { return it }
        return names.firstOrNull { !it.startsWith("dummy") } ?: names.firstOrNull()
    }
}

/**
 * Small notes on disk that outlive a kernel crash. If the phone restarts in the middle of a risky
 * step, the next start knows which step it was and doesn't walk into it again.
 */
class Journal(private val dir: File, private val bootId: () -> String = ::kernelBootId) {
    private val probing get() = File(dir, "probing")
    private val crashed get() = File(dir, "crashed-probes")
    private val session get() = File(dir, "session")
    private val failure get() = File(dir, "last-failure")
    private val port get() = File(dir, "controller")

    /** One line: [Room.OPEN] or [Room.REFUSED], for which kernel, and in which boot. */
    private val room get() = File(dir, "room")
    private val restarted get() = File(dir, "restarted")
    private val touched get() = File(dir, "touched")

    init {
        dir.mkdirs()
    }

    fun beginProbe(type: String) = save(probing, bootId() + "\n" + type)

    fun endProbe() {
        probing.delete()
    }

    fun beginSession(what: String) {
        failure.delete()
        touch("plugged as $what")
        save(session, bootId() + "\n" + what)
    }

    fun endSession() {
        if (session.exists()) touch("back to the phone's own")
        session.delete()
    }

    /** The controller that the phone's own gadget was last seen on, for phones that have several. */
    fun rememberController(name: String) {
        if (controller() != name) save(port, bootId() + "\n" + name)
    }

    /** Empty after a restart: the names may have changed. */
    fun controller(): String = GadgetFs.read(port).lines().let { if (it.size == 2 && it[0] == bootId()) it[1] else "" }

    /** Turns notes from an earlier boot into lasting ones. */
    fun absorbCrash(reason: String = "", started: Long = System.currentTimeMillis()) {
        val byItself = Kernel.restartedByItself(reason)
        val used = lines(touched)
        if (used.size > 1 && used[0] != bootId() && used[0] != OLD) {
            // Hours later it had most likely another cause, unless the device was still plugged in.
            val since = started - (runCatching { TIME.parse(used.last().take(TIME_LENGTH))?.time }.getOrNull() ?: 0)
            if (byItself && (since < SOON_MILLIS || session.exists())) save(restarted, used.last())
            // Told once. The lines stay for the report.
            save(touched, (listOf(OLD) + used.drop(1)).joinToString("\n"))
        }
        val probe = lines(probing)
        if (probe.size == 2 && probe[0] != bootId()) {
            save(crashed, (crashedProbes() + probe[1]).joinToString("\n"))
        }
        probing.delete()
        val last = lines(session)
        if (last.size == 2 && last[0] != bootId()) {
            if (byItself) save(failure, last[1])
            session.delete()
        }
    }

    fun crashedProbes(): Set<String> = lines(crashed).toSet()

    fun lastFailure(): String = lines(failure).firstOrNull().orEmpty()

    fun forgetCrashes() {
        crashed.delete()
        failure.delete()
        restarted.delete()
    }

    /** The user agrees to another try. Parts that crashed the phone on their own are still left out. */
    fun trustAgain() {
        val rest = crashedProbes() - Scanner.GADGET
        if (rest.isEmpty()) crashed.delete() else save(crashed, rest.joinToString("\n"))
        failure.delete()
        restarted.delete()
    }

    fun isOpen(kernel: String) = lines(room).let { it.size == 3 && it[0] == Room.OPEN.name && it[1] == kernel }

    fun isRefused(kernel: String) = lines(room).let { it.size == 3 && it[0] == Room.REFUSED.name && it[1] == kernel }

    fun open(kernel: String) {
        if (!isOpen(kernel)) save(room, listOf(Room.OPEN.name, kernel, bootId()).joinToString("\n"))
    }

    fun refuse(kernel: String) = save(room, listOf(Room.REFUSED.name, kernel, bootId()).joinToString("\n"))

    /** Up to 0.5.0 every check tried, so an earlier version may have been refused since the phone started. */
    fun noteOld() {
        if (!room.exists()) save(room, listOf(Room.SINGLE.name, "-", if (controller().isEmpty()) "-" else bootId()).joinToString("\n"))
    }

    /** A second gadget was refused since the phone started, so the next cable may make it restart. */
    fun isPoisoned() = lines(room).let { it.size == 3 && it[0] != Room.OPEN.name && it[2] == bootId() }

    /** Notes with the time that USB is about to be changed, to tell later whether a restart had to do with it. */
    fun touch(what: String) {
        val old = lines(touched)
        save(touched, (listOf(bootId()) + (old.drop(1) + "${TIME.format(Date())} $what").takeLast(TOUCHES)).joinToString("\n"))
    }

    fun touches(): List<String> = lines(touched).drop(1)

    /** What was done with USB before the phone restarted by itself; empty if it did not. */
    fun restart(): String = lines(restarted).firstOrNull().orEmpty()

    private fun lines(f: File): List<String> = GadgetFs.read(f).lines().filter { it.isNotEmpty() }

    /** Synced, because the whole point is to survive the next instant. */
    private fun save(f: File, text: String) {
        try {
            FileOutputStream(f).use {
                it.write(text.toByteArray())
                it.fd.sync()
            }
        } catch (_: IOException) {
        }
    }

    private companion object {
        const val TOUCHES = 12

        /** In place of a boot: what happened then has been looked at. */
        const val OLD = "earlier"
        val TIME = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
        const val TIME_LENGTH = 19
        const val SOON_MILLIS = 15 * 60_000L
    }
}

/** Milliseconds since the phone started. Unlike Java's clock it goes on while the phone sleeps. */
internal fun uptime(): Long = GadgetFs.read(File("/proc/uptime")).substringBefore(' ').toDoubleOrNull()
    ?.let { (it * 1000).toLong() } ?: (System.nanoTime() / 1_000_000)

private fun kernelBootId(): String = GadgetFs.read(File("/proc/sys/kernel/random/boot_id")).ifEmpty { "unknown" }
