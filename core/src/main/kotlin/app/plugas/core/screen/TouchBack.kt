// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.screen

import app.plugas.core.HidDescriptors
import app.plugas.core.TouchState

/** How the computer wants to hear of fingers, best first, and where. */
data class TouchWay(val kind: Kind, val port: Int) {
    enum class Kind {
        /** Reports of a touch screen, as over USB. */
        HID,

        /** Places in the picture. */
        PLACES,
    }

    companion object {
        /** What this screen says it can do. No port: only the computer opens one. */
        const val OFFER = "input_category_list=GENERIC, HIDC;generic_cap_list=SingleTouch, MultiTouch;hidc_cap_list=MultiTouch/USB;port=none"

        /** What the computer picked of [OFFER]. Null if that is nothing we can do, or it has opened no port. */
        fun of(words: String): TouchWay? {
            val said = HashMap<String, List<String>>()
            for (part in words.split(';')) said[part.substringBefore('=').trim().lowercase()] = part.substringAfter('=', "").split(',').map { it.trim().lowercase() }
            val port = said["port"]?.singleOrNull()?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val categories = said["input_category_list"].orEmpty()
            val hid = said["hidc_cap_list"].orEmpty()
            val generic = said["generic_cap_list"].orEmpty()
            return when {
                "hidc" in categories && ("multitouch/usb" in hid || "multitouch" in hid) -> TouchWay(Kind.HID, port)
                "generic" in categories && ("multitouch" in generic || "singletouch" in generic) -> TouchWay(Kind.PLACES, port)
                else -> null
            }
        }
    }
}

/**
 * Fingers on the picture, packed the way the "user input back channel" of Wi-Fi Display carries them.
 * Places run from 0 to [HidDescriptors.TOUCH_MAX] across the picture as the computer sent it, whatever way
 * it is turned on the phone. Not for several threads at once.
 */
class TouchBack(private val kind: TouchWay.Kind, private val size: ScreenSize, private val send: (ByteArray) -> Unit) {
    private class Finger(var x: Int, var y: Int)

    private val state = TouchState()
    private val fingers = LinkedHashMap<Int, Finger>()
    private var introduced = 0L

    /** Before anything is touched, so that the computer has its new device ready. */
    fun begin(millis: Long) {
        if (kind != TouchWay.Kind.HID) return
        introduced = millis
        send(hid(1, HidDescriptors.TOUCH))
    }

    fun down(pointer: Int, x: Int, y: Int, millis: Long) {
        // The computer answers nothing, so whether it heard the introduction is unknown. Now and then once more, while nothing is held.
        if (fingers.isEmpty() && millis - introduced > AGAIN_MILLIS) begin(millis)
        if (!state.down(pointer, x, y)) return
        fingers[pointer] = Finger(x, y)
        send(if (kind == TouchWay.Kind.HID) hid(0, state.report(millis)) else places(DOWN, listOf(pointer)))
    }

    /** Takes all of them first, then [moved] says it once. */
    fun move(pointer: Int, x: Int, y: Int) {
        val f = fingers[pointer] ?: return
        f.x = x
        f.y = y
        state.move(pointer, x, y)
    }

    fun moved(millis: Long) {
        if (fingers.isEmpty()) return
        send(if (kind == TouchWay.Kind.HID) hid(0, state.report(millis)) else places(MOVE, fingers.keys.toList()))
    }

    fun up(pointer: Int, millis: Long) {
        if (pointer !in fingers) return
        val report = state.up(pointer, millis)
        if (kind != TouchWay.Kind.HID) send(places(UP, listOf(pointer))) else if (report != null) send(hid(0, report))
        fingers.remove(pointer)
    }

    /** Lifts whatever is held. */
    fun release(millis: Long) {
        for (p in fingers.keys.toList()) up(p, millis)
    }

    private fun places(what: Int, who: List<Int>): ByteArray {
        val body = ByteArray(1 + who.size * 5)
        body[0] = who.size.toByte()
        for ((i, p) in who.withIndex()) {
            val f = fingers.getValue(p)
            val at = 1 + i * 5
            body[at] = p.toByte()
            put(body, at + 1, scale(f.x, size.width))
            put(body, at + 3, scale(f.y, size.height))
        }
        return packet(0, byteArrayOf(what.toByte(), (body.size shr 8).toByte(), body.size.toByte()) + body)
    }

    private fun scale(v: Int, most: Int) = (v.coerceIn(0, HidDescriptors.TOUCH_MAX).toLong() * (most - 1) / HidDescriptors.TOUCH_MAX).toInt()

    companion object {
        private const val DOWN = 0
        private const val UP = 1
        private const val MOVE = 2
        private const val AGAIN_MILLIS = 15_000L

        /** What the root helper says for us if the app is gone, so that no finger stays down. */
        fun farewell(kind: TouchWay.Kind): ByteArray = if (kind == TouchWay.Kind.HID) hid(0, TouchState.RELEASE) else
            packet(0, byteArrayOf(UP.toByte(), 0, 26, HidDescriptors.TOUCH_FINGERS.toByte()) + ByteArray(25) { if (it % 5 == 0) (it / 5).toByte() else 0 })

        /** [usage] 1 is what the device is, 0 is a report. Over "USB", a screen for several fingers. */
        private fun hid(usage: Int, data: ByteArray) =
            packet(1, byteArrayOf(1, 3, usage.toByte(), (data.size shr 8).toByte(), data.size.toByte()) + data)

        /** Version 0 and no time, the category, the length of everything, then the content. The length is always even. */
        private fun packet(category: Int, content: ByteArray): ByteArray {
            val length = (4 + content.size + 1) / 2 * 2
            val p = ByteArray(length)
            p[1] = category.toByte()
            put(p, 2, length)
            content.copyInto(p, 4)
            return p
        }

        private fun put(b: ByteArray, at: Int, v: Int) {
            b[at] = (v shr 8).toByte()
            b[at + 1] = v.toByte()
        }

        /** From where the finger is on the picture as shown to where that is in the picture as it came. Both from 0 to 1. */
        fun unturn(x: Float, y: Float, turned: Int): Pair<Float, Float> = when (turned) {
            90 -> y to 1 - x
            180 -> 1 - x to 1 - y
            270 -> 1 - y to x
            else -> x to y
        }
    }
}
