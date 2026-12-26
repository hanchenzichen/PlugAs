// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.util.ArrayDeque

/** One report on its way to the other end. [data] comes without the number, which Bluetooth sends by itself. */
class NumberedReport(val kind: DeviceKind, val id: Int, val data: ByteArray)

/**
 * What the phone is over Bluetooth. Everything goes into one descriptor that never changes, because
 * the other end reads it once, while pairing, and remembers it.
 *
 * The touch screen is left out on purpose: Linux, and with it Android, hands a device that has one to
 * its touch screen driver, which then ignores the mouse and the gamepad next to it (seen in the lab).
 */
object WirelessHid {
    /** The numbers of keyboard and mouse are fixed by the standard, for ends that only know those two. */
    const val KEYBOARD_ID = 1
    const val MOUSE_ID = 2
    const val CONSUMER_ID = 3
    const val GAMEPAD_ID = 4

    val kinds: Set<DeviceKind> = setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE, DeviceKind.GAMEPAD, DeviceKind.SCANNER, DeviceKind.DIAL)

    val DESCRIPTOR: ByteArray = HidDescriptors.keyboard(KEYBOARD_ID) +
        HidDescriptors.pointer(MOUSE_ID, CONSUMER_ID) +
        HidDescriptors.gamepad(GAMEPAD_ID)

    /** Turns a report made for a cable into the one for Bluetooth, or null if it makes no sense there. */
    fun report(kind: DeviceKind, data: ByteArray): NumberedReport? = when (kind) {
        DeviceKind.KEYBOARD, DeviceKind.SCANNER -> NumberedReport(kind, KEYBOARD_ID, data)
        DeviceKind.GAMEPAD -> NumberedReport(kind, GAMEPAD_ID, data)
        // The knob is a mouse wheel and volume keys there. Its own language is not in the descriptor, which can't change any more.
        DeviceKind.MOUSE, DeviceKind.DIAL -> when (data.firstOrNull()?.toInt()) {
            HidDescriptors.POINTER_ID_MOUSE -> NumberedReport(kind, MOUSE_ID, data.copyOfRange(1, data.size))
            HidDescriptors.POINTER_ID_CONSUMER -> NumberedReport(kind, CONSUMER_ID, data.copyOfRange(1, data.size))
            else -> null
        }
        else -> null
    }

    /**
     * The same for an end that asked for the simple language of a BIOS: buttons and movement of the
     * mouse only, and nothing at all from what that language has no words for.
     */
    fun simple(report: NumberedReport): NumberedReport? = when (report.id) {
        KEYBOARD_ID -> report
        MOUSE_ID -> NumberedReport(report.kind, MOUSE_ID, report.data.copyOf(3))
        else -> null
    }

    /** "Nothing pressed" for everything the phone may have been used as. */
    fun released(kinds: Set<DeviceKind>): List<NumberedReport> = kinds.flatMap { kind ->
        when (kind) {
            DeviceKind.KEYBOARD, DeviceKind.SCANNER -> listOf(KeyboardReport.RELEASE)
            DeviceKind.MOUSE, DeviceKind.DIAL -> listOf(MouseReport.of(0), ConsumerKey.RELEASE)
            DeviceKind.GAMEPAD -> listOf(GamepadState().report())
            else -> emptyList()
        }.mapNotNull { report(kind, it) }
    }

    /** What to say when the other end asks for a report instead of waiting for it, or null if there is no such report. */
    fun answer(id: Int): ByteArray? = released(kinds).firstOrNull { it.id == id }?.data
}

/**
 * Reports waiting to be sent. A finger moves more often than the radio can speak, so movements that
 * are still waiting become one. Nothing that is pressed or let go is ever left out.
 */
class Outbox {
    private val waiting = ArrayDeque<NumberedReport>()

    /** False if so much is waiting that something must be wrong. Nothing was added then. */
    @Synchronized
    fun add(report: NumberedReport): Boolean {
        val last = waiting.peekLast()
        val joined = if (last != null && last.id == report.id) join(last, report) else null
        when {
            joined != null -> {
                waiting.removeLast()
                waiting.addLast(joined)
            }
            waiting.size >= LIMIT -> return false
            else -> waiting.addLast(report)
        }
        (this as Object).notifyAll()
        return true
    }

    /** Waits up to [millis] for the next one. */
    @Synchronized
    fun take(millis: Long): NumberedReport? {
        if (waiting.isEmpty()) (this as Object).wait(millis)
        return waiting.pollFirst()
    }

    @Synchronized
    fun clear() = waiting.clear()

    @get:Synchronized
    val size: Int get() = waiting.size

    companion object {
        /** A long text is two reports for each letter. */
        const val LIMIT = 20_000

        /** Both in one, or null if something would get lost. */
        fun join(a: NumberedReport, b: NumberedReport): NumberedReport? {
            val x = a.data
            val y = b.data
            if (a.id != b.id || x.size != y.size) return null
            return when (a.id) {
                // The same buttons, and still short enough for one report.
                WirelessHid.MOUSE_ID -> {
                    if (x[0] != y[0]) return null
                    val sum = ByteArray(x.size)
                    sum[0] = x[0]
                    for (i in 1 until x.size) {
                        val v = x[i] + y[i]
                        if (v !in -127..127) return null
                        sum[i] = v.toByte()
                    }
                    NumberedReport(b.kind, b.id, sum)
                }
                // The same buttons and cross; only the last place of the sticks counts.
                WirelessHid.GAMEPAD_ID -> b.takeIf { (0..2).all { x[it] == y[it] } }
                else -> null
            }
        }
    }
}
