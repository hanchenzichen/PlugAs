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

/** What people look for, in the order the app shows it. */
enum class Category { CONTROL, STORAGE, MEDIA, MUSIC, DEVELOP, SECURITY }

/**
 * One thing a phone can pretend to be.
 *
 * [functions] lists the kernel function drivers that can carry it, best first. The endpoint numbers
 * are what the Linux drivers claim; they feed an estimate only, because the controller decides.
 */
enum class DeviceKind(
    val category: Category,
    val stage: Stage,
    val functions: List<String>,
    val epIn: Int,
    val epOut: Int,
    val interfaces: Int,
) {
    KEYBOARD(Category.CONTROL, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),
    MOUSE(Category.CONTROL, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),
    TOUCHSCREEN(Category.CONTROL, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),
    GAMEPAD(Category.CONTROL, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),

    /** For the computer this is a keyboard. It has a number of its own, so that both can be used at once. */
    SCANNER(Category.CONTROL, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),

    PEN(Category.CONTROL, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),
    WHEEL(Category.CONTROL, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),
    DIAL(Category.CONTROL, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),

    /** Not over USB: by the small lamp that some phones have for television sets. */
    REMOTE(Category.CONTROL, Stage.BUILT_IN, emptyList(), 0, 0, 0),

    DISK(Category.STORAGE, Stage.BUILT_IN, listOf("mass_storage"), 1, 1, 1),
    CDROM(Category.STORAGE, Stage.BUILT_IN, listOf("mass_storage"), 1, 1, 1),

    /** Not over USB: whoever holds a phone against this one reads it. */
    NFC_TAG(Category.STORAGE, Stage.BUILT_IN, emptyList(), 0, 0, 0),

    WEBCAM(Category.MEDIA, Stage.BUILT_IN, listOf("uvc"), 2, 0, 2),

    /** Not over USB: the computer reaches it by Wi-Fi Direct. */
    SCREEN(Category.MEDIA, Stage.BUILT_IN, emptyList(), 0, 0, 0),

    /** A second screen as well, on the cable. Only Linux knows this kind without anything installed. */
    DISPLAY(Category.MEDIA, Stage.BUILT_IN, listOf("ffs"), 0, 1, 1),
    SOUND_CARD(Category.MEDIA, Stage.BUILT_IN, listOf("uac2", "uac1"), 2, 1, 3),

    MIDI(Category.MUSIC, Stage.BUILT_IN, listOf("midi", "midi2"), 1, 1, 2),

    SERIAL(Category.DEVELOP, Stage.BUILT_IN, listOf("acm"), 2, 1, 2),

    /** For the computer this is a serial port on which a receiver talks. */
    GPS(Category.DEVELOP, Stage.BUILT_IN, listOf("acm"), 2, 1, 2),
    NETWORK(Category.DEVELOP, Stage.SYSTEM, listOf("ncm", "rndis", "gsi", "ecm", "eem"), 2, 1, 2),

    /** Not over USB: it calls out over Bluetooth Low Energy, and whoever is near may listen. */
    BEACON(Category.DEVELOP, Stage.BUILT_IN, emptyList(), 0, 0, 0),
    PRINTER(Category.DEVELOP, Stage.BUILT_IN, listOf("ffs"), 2, 2, 2),

    SENSORS(Category.DEVELOP, Stage.BUILT_IN, listOf("ffs"), 1, 0, 1),

    SECURITY_KEY(Category.SECURITY, Stage.BUILT_IN, listOf("hid"), 1, 1, 1),
    SMART_CARD(Category.SECURITY, Stage.BUILT_IN, listOf("ffs"), 1, 1, 1),
    ;

    companion object {
        val builtIn: List<DeviceKind> = values().filter { it.stage == Stage.BUILT_IN }

        /**
         * What the root helper can plug in. A device joins here once the lab has proven it, and
         * becomes [Stage.BUILT_IN] when the app has a screen for it. Only add at the end: the place
         * in this list is part of the number by which Windows remembers a combination.
         */
        val pluggable: List<DeviceKind> =
            listOf(KEYBOARD, MOUSE, GAMEPAD, DISK, CDROM, SERIAL, MIDI, TOUCHSCREEN, SCANNER, WEBCAM, SOUND_CARD, SECURITY_KEY, PEN, WHEEL, DIAL, GPS, PRINTER, SMART_CARD, SENSORS, DISPLAY)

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

    /** See [Room]: nobody has agreed to a try yet, there is no second place, or the phone restarted. */
    USB_UNTRIED,
    USB_ONE_ONLY,
    USB_RESTARTED,
    PROBE_FAILED,
    NO_DIRECT,
    OLD_ANDROID,

    /** Older ones can't tie a key to a finger or the screen lock. */
    BEFORE_ANDROID_11,
    NO_NFC,
    NO_INFRARED,
    NO_LOW_ENERGY,
    NO_SENSORS,
}

data class Verdict(val support: Support, val reason: Reason = Reason.NONE, val function: String? = null)

enum class ComboProblem { NOTHING_SELECTED, NOT_BUILT_IN, NOT_SUPPORTED, TWO_DISKS, PRINTER_ALONE, HID_SLOTS, ENDPOINTS_MAYBE }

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
        // Android's own way of sharing the network doesn't need a gadget of ours.
        if (kind.stage != Stage.SYSTEM) when (report.room) {
            Room.OPEN -> Unit
            Room.UNTRIED -> return Verdict(Support.NO, Reason.USB_UNTRIED)
            Room.SINGLE, Room.REFUSED -> return Verdict(Support.NO, Reason.USB_ONE_ONLY)
            Room.RESTARTED -> return Verdict(Support.NO, Reason.USB_RESTARTED)
        } else if (report.room != Room.OPEN) {
            val there = report.gadgets.flatMap { it.functions }.map { it.substringBefore('.') }
            return Verdict(Support.YES, Reason.NONE, kind.functions.firstOrNull { it in there })
        }
        var best = Verdict(Support.NO, Reason.DRIVER_MISSING)
        for (f in kind.functions) {
            when (report.probes[f]) {
                ProbeResult.OK, ProbeResult.PRESENT -> return Verdict(Support.YES, Reason.NONE, f)
                ProbeResult.SLOTS_FULL -> best = Verdict(Support.NO, Reason.HID_SLOTS_FULL, f)
                ProbeResult.CRASHED -> best = Verdict(Support.UNKNOWN, Reason.PROBE_CRASHED, f)
                ProbeResult.REFUSED -> best = Verdict(Support.NO, Reason.USB_ONE_ONLY, f)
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
        // Linux takes the whole device for the printer, and everything beside it falls silent.
        if (DeviceKind.PRINTER in kinds && kinds.size > 1) problems.add(ComboProblem.PRINTER_ALONE)
        val hid = kinds.count { "hid" in it.functions }
        if (hid > 0 && hid + report.hidInUse > HID_SLOTS) problems.add(ComboProblem.HID_SLOTS)
        if (kinds.sumOf { it.epIn } > TYPICAL_ENDPOINTS || kinds.sumOf { it.epOut } > TYPICAL_ENDPOINTS) {
            problems.add(ComboProblem.ENDPOINTS_MAYBE)
        }
        return ComboCheck(problems)
    }
}
