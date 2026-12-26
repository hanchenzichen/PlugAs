// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * The phone's feeling for light and for up and down, as a computer expects it from sensors of its own
 * (HID usage page 0x20). The kernel's driver for keyboards can't answer the questions that go with it,
 * so this goes through [PipeDevice].
 */
object Senses {
    const val LIGHT = 1
    const val MOTION = 2

    /** Every kind of value that a report can have, as computers number them. */
    private const val READY = 1
    private const val NEW_VALUE = 3
    private const val INTEGRATED = 0
    private const val ALL_EVENTS = 1
    private const val FULL_POWER = 1

    /** What the app keeps to, and what the computer is told. */
    const val INTERVAL_MS = 100
    private const val GRAVITY = 9.80665f

    val REPORT_DESCRIPTOR: ByteArray = one(LIGHT, 0x41, 0xE4D1) {
        // Hundredths of a lux
        write(hex("0AD104 1500 27FFFFFF7F 550E 7520 9501 8102"))
    } + one(MOTION, 0x73, 0x1453) {
        // Thousandths of the pull of the earth, three times
        write(hex("160080 26FF7F 550D 7510 9501"))
        // One by one: Linux looks only at the first name of each.
        for (way in 0x53..0x55) write(byteArrayOf(0x0A, way.toByte(), 4, 0x81.toByte(), 2))
    }

    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** One sensor: what can be asked about it, and then what it sends by itself. */
    private fun one(id: Int, usage: Int, sensitivity: Int, values: ByteArrayOutputStream.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        fun usage(u: Int) = out.write(byteArrayOf(0x0A, u.toByte(), (u ushr 8).toByte()))
        // One out of a few states, which have usages of their own.
        fun choice(what: Int, first: Int, count: Int, kind: Int) {
            usage(what)
            out.write(byteArrayOf(0x15, 0, 0x25, (count - 1).toByte(), 0x75, 8, 0x95.toByte(), 1, 0xA1.toByte(), 2))
            for (i in 0 until count) usage(first + i)
            out.write(byteArrayOf(kind.toByte(), 0, 0xC0.toByte()))
        }
        val feature = 0xB1
        val input = 0x81
        out.write(byteArrayOf(5, 0x20, 9, usage.toByte(), 0xA1.toByte(), 0, 0x85.toByte(), id.toByte()))
        choice(0x0309, 0x0830, 3, feature)
        choice(0x0316, 0x0840, 6, feature)
        choice(0x0319, 0x0850, 6, feature)
        choice(0x0201, 0x0800, 7, feature)
        usage(0x030E)
        out.write(hex("1500 27FFFFFF7F 7520 9501 5500 B102"))
        usage(sensitivity)
        out.write(hex("1500 261027 7510 9501 550E B102"))
        choice(0x0201, 0x0800, 7, input)
        choice(0x0202, 0x0810, 6, input)
        out.values()
        out.write(0xC0)
        return out.toByteArray()
    }

    /** The class descriptor that announces [REPORT_DESCRIPTOR]. */
    val DESCRIPTOR: ByteArray get() = byteArrayOf(9, 0x21, 0x11, 1, 0, 1, 0x22, REPORT_DESCRIPTOR.size.toByte(), (REPORT_DESCRIPTOR.size ushr 8).toByte())

    /** The answer to a question of the computer; [last] are the reports that went out last. */
    fun answer(ask: PipeDevice.Setup, last: Map<Int, ByteArray>): ByteArray? {
        val id = ask.value and 0xFF
        return when (ask.type to ask.request) {
            0x81 to 6 -> when (ask.value ushr 8) {
                0x21 -> DESCRIPTOR
                0x22 -> REPORT_DESCRIPTOR
                else -> null
            }
            0xA1 to 1 -> when {
                id != LIGHT && id != MOTION -> null
                ask.value ushr 8 == 1 -> last[id] ?: if (id == LIGHT) light(0f) else motion(0f, 0f, 0f)
                ask.value ushr 8 == 3 -> byteArrayOf(id.toByte(), INTEGRATED.toByte(), ALL_EVENTS.toByte(), FULL_POWER.toByte(), READY.toByte(), INTERVAL_MS.toByte(), 0, 0, 0, 0, 0)
                else -> null
            }
            // What the computer would like: how often and how finely. It gets what the phone has.
            0x21 to 9, 0x21 to 0x0A -> ByteArray(0)
            else -> null
        }
    }

    private fun head(id: Int) = byteArrayOf(id.toByte(), READY.toByte(), NEW_VALUE.toByte())

    fun light(lux: Float): ByteArray {
        val value = (lux.coerceIn(0f, 20_000_000f) * 100.0).roundToLong().toInt()
        return head(LIGHT) + ByteArray(4) { (value ushr (8 * it)).toByte() }
    }

    /**
     * As Android gives it, in metres per second squared. There the table pushes the phone up; a computer
     * counts the pull down, so every sign changes.
     */
    fun motion(x: Float, y: Float, z: Float): ByteArray = head(MOTION) + floatArrayOf(x, y, z).flatMap {
        val value = (-it / GRAVITY * 1000).let { v -> if (v.isNaN()) 0f else v }.roundToInt().coerceIn(-32768, 32767)
        listOf(value.toByte(), (value shr 8).toByte())
    }
}
