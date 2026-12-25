// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Finds out what this phone can do by asking the kernel to create one unused instance of each
 * function in a gadget that is never connected. The USB link the phone is using stays untouched.
 */
class Scanner(private val paths: Paths, private val journal: Journal, private val log: (String) -> Unit) {

    fun scan(): ScanReport {
        val configFs = paths.gadgets.isDirectory
        val gadgets = if (configFs) readGadgets() else emptyList()
        val errors = LinkedHashMap<String, String>()
        val probes = LinkedHashMap<String, ProbeResult>()
        journal.absorbCrash()
        if (configFs) probe(gadgets, probes, errors)
        val now = if (configFs) readGadgets() else emptyList()
        now.firstOrNull { it.name != GadgetController.NAME && it.controller.isNotEmpty() }?.let { journal.rememberController(it.controller) }
        return ScanReport(
            kernel = GadgetFs.read(File("/proc/sys/kernel/osrelease")),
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
        if (GADGET in crashed) {
            for (type in DeviceKind.probeTypes) probes[type] = ProbeResult.CRASHED
            return
        }
        val dir = File(paths.gadgets, GadgetController.NAME)
        try {
            if (!dir.exists()) {
                journal.beginProbe(GADGET)
                try {
                    GadgetFs.mkdir(dir)
                } finally {
                    journal.endProbe()
                }
            }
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
            // Some makers' kernels refuse a second gadget altogether, whatever is in it.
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
        private const val GADGET = "gadget"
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

    init {
        dir.mkdirs()
    }

    fun beginProbe(type: String) = save(probing, bootId() + "\n" + type)

    fun endProbe() {
        probing.delete()
    }

    fun beginSession(what: String) {
        failure.delete()
        save(session, bootId() + "\n" + what)
    }

    fun endSession() {
        session.delete()
    }

    /** The controller that the phone's own gadget was last seen on, for phones that have several. */
    fun rememberController(name: String) {
        if (controller() != name) save(port, bootId() + "\n" + name)
    }

    /** Empty after a restart: the names may have changed. */
    fun controller(): String = GadgetFs.read(port).lines().let { if (it.size == 2 && it[0] == bootId()) it[1] else "" }

    /** Turns notes from an earlier boot into lasting ones. */
    fun absorbCrash() {
        val probe = lines(probing)
        if (probe.size == 2 && probe[0] != bootId()) {
            save(crashed, (crashedProbes() + probe[1]).joinToString("\n"))
        }
        probing.delete()
        val last = lines(session)
        if (last.size == 2 && last[0] != bootId()) {
            save(failure, last[1])
            session.delete()
        }
    }

    fun crashedProbes(): Set<String> = lines(crashed).toSet()

    fun lastFailure(): String = lines(failure).firstOrNull().orEmpty()

    fun forgetCrashes() {
        crashed.delete()
        failure.delete()
    }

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
}

private fun kernelBootId(): String = GadgetFs.read(File("/proc/sys/kernel/random/boot_id")).ifEmpty { "unknown" }
