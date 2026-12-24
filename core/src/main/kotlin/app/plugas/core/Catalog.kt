// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

/** How far PlugAs itself can use a device kind, independent of what the phone supports. */
enum class Stage {
    /** Built in: plug it and use it inside this app. */
    BUILT_IN,

    /** Android already offers it; PlugAs only points there, so two programs never fight over USB. */
    SYSTEM,

    /** On the roadmap; shown so that the list is complete, but it can't be switched on yet. */
    PLANNED,
}

enum class Group { INPUT, STORAGE, NETWORK, SOUND, CAMERA, SECURITY, OTHER }

/**
 * One thing a phone can pretend to be.
 *
 * [functions] lists the kernel function drivers that can carry it, best first. The endpoint numbers
 * are what the Linux drivers claim; they feed an estimate only, because the controller decides.
 */
enum class DeviceKind(
    val group: Group,
    val stage: Stage,
    val functions: List<String>,
    val epIn: Int,
    val epOut: Int,
    val interfaces: Int,
) {
    KEYBOARD(Group.INPUT, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),
    MOUSE(Group.INPUT, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),
    GAMEPAD(Group.INPUT, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),
    TOUCHSCREEN(Group.INPUT, Stage.PLANNED, listOf("hid"), 1, 1, 1),
    SCANNER(Group.INPUT, Stage.PLANNED, listOf("hid"), 1, 1, 1),

    DISK(Group.STORAGE, Stage.BUILT_IN, listOf("mass_storage"), 1, 1, 1),
    CDROM(Group.STORAGE, Stage.BUILT_IN, listOf("mass_storage"), 1, 1, 1),

    SERIAL(Group.NETWORK, Stage.BUILT_IN, listOf("acm"), 2, 1, 2),
    NETWORK(Group.NETWORK, Stage.SYSTEM, listOf("ncm", "rndis", "gsi", "ecm", "eem"), 2, 1, 2),

    MIDI(Group.SOUND, Stage.BUILT_IN, listOf("midi", "midi2"), 1, 1, 2),
    SOUND_CARD(Group.SOUND, Stage.PLANNED, listOf("uac2", "uac1"), 2, 1, 3),

    WEBCAM(Group.CAMERA, Stage.SYSTEM, listOf("uvc"), 2, 0, 2),

    SECURITY_KEY(Group.SECURITY, Stage.PLANNED, listOf("hid"), 1, 1, 1),
    SMART_CARD(Group.SECURITY, Stage.PLANNED, listOf("ccid"), 2, 1, 1),

    PRINTER(Group.OTHER, Stage.PLANNED, listOf("printer"), 1, 1, 1),
    ;

    companion object {
        val builtIn: List<DeviceKind> = values().filter { it.stage == Stage.BUILT_IN }

        /**
         * What the root helper can already plug in. A device joins here once the lab has proven it,
         * and becomes [Stage.BUILT_IN] when the app has a screen for it. Only add at the end: the
         * place in this list is part of the number by which Windows remembers a combination.
         */
        val pluggable: List<DeviceKind> = builtIn + TOUCHSCREEN

        /** Function types the detector may test. Vendor and system ones are never touched. */
        val probeTypes: List<String> = values().flatMap { it.functions }.distinct() - "gsi"
    }
}

enum class Support { YES, NO, UNKNOWN }

enum class Reason {
    NONE,
    NO_ROOT,
    NO_CONFIGFS,
    NO_CONTROLLER,
    DRIVER_MISSING,
    HID_SLOTS_FULL,
    PROBE_CRASHED,
    GADGET_REFUSED,
    PROBE_FAILED,
}

data class Verdict(val support: Support, val reason: Reason = Reason.NONE, val function: String? = null)

enum class ComboProblem { NOTHING_SELECTED, NOT_BUILT_IN, NOT_SUPPORTED, TWO_DISKS, HID_SLOTS, ENDPOINTS_MAYBE }

data class ComboCheck(val problems: List<ComboProblem>) {
    /** ENDPOINTS_MAYBE is only an estimate, so it warns and does not block. */
    val blocked: Boolean get() = problems.any { it != ComboProblem.ENDPOINTS_MAYBE }
}

object Compatibility {
    /** The kernel has four HID slots for all gadgets together, unused ones included. */
    const val HID_SLOTS = 4

    /** Common phone controllers have 15 usable endpoints each way; the FIFO can still run out first. */
    const val TYPICAL_ENDPOINTS = 15

    fun verdict(kind: DeviceKind, report: ScanReport): Verdict {
        if (!report.configFs) return Verdict(Support.NO, Reason.NO_CONFIGFS)
        if (report.controllers.isEmpty()) return Verdict(Support.NO, Reason.NO_CONTROLLER)
        var best = Verdict(Support.NO, Reason.DRIVER_MISSING)
        for (f in kind.functions) {
            when (report.probes[f]) {
                ProbeResult.OK, ProbeResult.PRESENT -> return Verdict(Support.YES, Reason.NONE, f)
                ProbeResult.SLOTS_FULL -> best = Verdict(Support.NO, Reason.HID_SLOTS_FULL, f)
                ProbeResult.CRASHED -> best = Verdict(Support.UNKNOWN, Reason.PROBE_CRASHED, f)
                ProbeResult.REFUSED -> best = Verdict(Support.NO, Reason.GADGET_REFUSED, f)
                ProbeResult.FAILED ->
                    if (best.support == Support.NO) best = Verdict(Support.UNKNOWN, Reason.PROBE_FAILED, f)
                ProbeResult.MISSING, null -> Unit
            }
        }
        return best
    }

    fun check(kinds: Set<DeviceKind>, report: ScanReport): ComboCheck {
        val problems = ArrayList<ComboProblem>()
        if (kinds.isEmpty()) problems.add(ComboProblem.NOTHING_SELECTED)
        if (kinds.any { it.stage != Stage.BUILT_IN }) problems.add(ComboProblem.NOT_BUILT_IN)
        if (kinds.any { verdict(it, report).support == Support.NO }) problems.add(ComboProblem.NOT_SUPPORTED)
        if (DeviceKind.DISK in kinds && DeviceKind.CDROM in kinds) problems.add(ComboProblem.TWO_DISKS)
        val hid = kinds.count { "hid" in it.functions }
        if (hid > 0 && hid + report.hidInUse > HID_SLOTS) problems.add(ComboProblem.HID_SLOTS)
        if (kinds.sumOf { it.epIn } > TYPICAL_ENDPOINTS || kinds.sumOf { it.epOut } > TYPICAL_ENDPOINTS) {
            problems.add(ComboProblem.ENDPOINTS_MAYBE)
        }
        return ComboCheck(problems)
    }
}
