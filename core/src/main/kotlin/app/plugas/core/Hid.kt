// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

/** HID report descriptors, written from the USB HID 1.11 and HID Usage Tables specifications. */
object HidDescriptors {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** Boot-protocol keyboard, 8-byte report without a report ID, so BIOS setup screens accept it. */
    val KEYBOARD = bytes(
        0x05, 0x01, // Usage Page (Generic Desktop)
        0x09, 0x06, // Usage (Keyboard)
        0xA1, 0x01, // Collection (Application)
        0x05, 0x07, //   Usage Page (Keyboard)
        0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01,
        0x75, 0x01, 0x95, 0x08, 0x81, 0x02, // 8 modifier bits
        0x75, 0x08, 0x95, 0x01, 0x81, 0x01, // reserved byte
        0x05, 0x08, 0x19, 0x01, 0x29, 0x05,
        0x75, 0x01, 0x95, 0x05, 0x91, 0x02, // 5 LED bits
        0x75, 0x03, 0x95, 0x01, 0x91, 0x01, // LED padding
        0x05, 0x07, 0x19, 0x00, 0x2A, 0xFF, 0x00,
        0x15, 0x00, 0x26, 0xFF, 0x00,
        0x75, 0x08, 0x95, 0x06, 0x81, 0x00, // 6 key slots
        0xC0
    )

    const val POINTER_ID_MOUSE = 1
    const val POINTER_ID_CONSUMER = 2
    const val POINTER_REPORT_LENGTH = 6

    /** Relative mouse (report 1) and media keys (report 2) in one function, to save HID slots. */
    val POINTER = bytes(
        0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, // Mouse, Application
        0x85, POINTER_ID_MOUSE,
        0x09, 0x01, 0xA1, 0x00, //   Pointer, Physical
        0x05, 0x09, 0x19, 0x01, 0x29, 0x05, 0x15, 0x00, 0x25, 0x01,
        0x75, 0x01, 0x95, 0x05, 0x81, 0x02, // 5 buttons
        0x75, 0x03, 0x95, 0x01, 0x81, 0x01, // padding
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38,
        0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06, // X, Y, wheel
        0x05, 0x0C, 0x0A, 0x38, 0x02, 0x95, 0x01, 0x81, 0x06, // AC Pan (horizontal wheel)
        0xC0, 0xC0,
        0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, // Consumer Control, Application
        0x85, POINTER_ID_CONSUMER,
        0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03,
        0x75, 0x10, 0x95, 0x01, 0x81, 0x00, // one 16-bit usage
        0xC0
    )

    const val GAMEPAD_REPORT_LENGTH = 7

    /** 16 buttons, a hat switch and four 8-bit axes. */
    val GAMEPAD = bytes(
        0x05, 0x01, 0x09, 0x05, 0xA1, 0x01, // Game Pad, Application
        0x05, 0x09, 0x19, 0x01, 0x29, 0x10, 0x15, 0x00, 0x25, 0x01,
        0x75, 0x01, 0x95, 0x10, 0x81, 0x02, // 16 buttons
        0x05, 0x01, 0x09, 0x39, 0x15, 0x01, 0x25, 0x08,
        0x35, 0x00, 0x46, 0x3B, 0x01, 0x65, 0x14,
        0x75, 0x04, 0x95, 0x01, 0x81, 0x42, // hat, null state 0
        0x65, 0x00, 0x45, 0x00,
        0x75, 0x04, 0x95, 0x01, 0x81, 0x01, // padding
        0x09, 0x30, 0x09, 0x31, 0x09, 0x32, 0x09, 0x35,
        0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x04, 0x81, 0x02, // X, Y, Z, Rz
        0xC0
    )

    const val TOUCH_ID = 1
    const val TOUCH_ID_LIMIT = 2
    const val TOUCH_FINGERS = 5
    const val TOUCH_MAX = 32767
    const val TOUCH_REPORT_LENGTH = 1 + TOUCH_FINGERS * 6 + 3

    private val FINGER = bytes(
        0x05, 0x0D, 0x09, 0x22, 0xA1, 0x02, //   Finger, Logical
        0x09, 0x42, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x01, 0x81, 0x02, // touching
        0x95, 0x07, 0x81, 0x03, // padding
        0x09, 0x51, 0x25, TOUCH_FINGERS - 1, 0x75, 0x08, 0x95, 0x01, 0x81, 0x02, // which finger
        0x05, 0x01, 0x26, 0xFF, 0x7F, 0x75, 0x10,
        0x09, 0x30, 0x81, 0x02, 0x09, 0x31, 0x81, 0x02, // X, Y
        0xC0
    )

    /**
     * A touch screen for five fingers. Windows asks the device how many fingers it takes, and
     * older kernels (5.15 and 6.8 among them) can only answer that with zeros, so expect it to work with Linux and
     * Android on the other end and to need a phone test with Windows.
     */
    val TOUCH = bytes(0x05, 0x0D, 0x09, 0x04, 0xA1, 0x01, 0x85, TOUCH_ID) + // Touch Screen, Application
        (1..TOUCH_FINGERS).fold(ByteArray(0)) { all, _ -> all + FINGER } +
        bytes(
            0x05, 0x0D, 0x55, 0x0C, 0x66, 0x01, 0x10, 0x27, 0xFF, 0xFF, 0x00, 0x00,
            0x75, 0x10, 0x95, 0x01, 0x09, 0x56, 0x81, 0x02, // scan time in 0.1 ms
            0x55, 0x00, 0x65, 0x00,
            0x09, 0x54, 0x25, TOUCH_FINGERS, 0x75, 0x08, 0x81, 0x02, // fingers in this report
            0x85, TOUCH_ID_LIMIT, 0x09, 0x55, 0xB1, 0x02, // most fingers at once
            0xC0,
        )
}

object Mod {
    const val CTRL = 0x01
    const val SHIFT = 0x02
    const val ALT = 0x04
    const val GUI = 0x08
}

/** Keyboard usages for the keys the app offers. */
object Key {
    const val ENTER = 0x28
    const val ESC = 0x29
    const val BACKSPACE = 0x2A
    const val TAB = 0x2B
    const val SPACE = 0x2C
    const val F1 = 0x3A
    const val PRINT_SCREEN = 0x46
    const val INSERT = 0x49
    const val HOME = 0x4A
    const val PAGE_UP = 0x4B
    const val DELETE = 0x4C
    const val END = 0x4D
    const val PAGE_DOWN = 0x4E
    const val RIGHT = 0x4F
    const val LEFT = 0x50
    const val DOWN = 0x51
    const val UP = 0x52

    fun letter(c: Char): Int {
        require(c in 'a'..'z')
        return 0x04 + (c - 'a')
    }
}

data class KeyStroke(val usage: Int, val modifiers: Int = 0)

/** Result of turning text into keys. [skipped] holds what a USB keyboard can't type directly. */
data class TypedText(val strokes: List<KeyStroke>, val skipped: String)

/** A USB keyboard sends key positions, not characters, so this assumes a US layout on the computer. */
object UsLayout {
    private const val PLAIN = "1234567890\n\u001B\b\t -=[]\\"
    private const val SHIFTED = "!@#$%^&*()"
    private val punctuation = mapOf(
        ';' to 0x33, '\'' to 0x34, '`' to 0x35, ',' to 0x36, '.' to 0x37, '/' to 0x38,
    )
    private val shiftedPunctuation = mapOf(
        '_' to 0x2D, '+' to 0x2E, '{' to 0x2F, '}' to 0x30, '|' to 0x31,
        ':' to 0x33, '"' to 0x34, '~' to 0x35, '<' to 0x36, '>' to 0x37, '?' to 0x38,
    )

    fun strokeFor(c: Char): KeyStroke? {
        if (c in 'a'..'z') return KeyStroke(0x04 + (c - 'a'))
        if (c in 'A'..'Z') return KeyStroke(0x04 + (c - 'A'), Mod.SHIFT)
        val plain = PLAIN.indexOf(c)
        if (plain >= 0) return KeyStroke(0x1E + plain)
        val shifted = SHIFTED.indexOf(c)
        if (shifted >= 0) return KeyStroke(0x1E + shifted, Mod.SHIFT)
        punctuation[c]?.let { return KeyStroke(it) }
        shiftedPunctuation[c]?.let { return KeyStroke(it, Mod.SHIFT) }
        return null
    }

    fun type(text: String): TypedText {
        val strokes = ArrayList<KeyStroke>(text.length)
        val skipped = StringBuilder()
        for (c in text.replace("\r\n", "\n").replace('\r', '\n')) {
            val stroke = strokeFor(c)
            if (stroke != null) strokes.add(stroke) else skipped.append(c)
        }
        return TypedText(strokes, skipped.toString())
    }

    /** Keys that turn what the computer already has ([old]) into [new]: backspaces, then new text. */
    fun edit(old: String, new: String): TypedText {
        // Only characters that really reached the computer may be deleted there.
        val typedOld = old.filter { strokeFor(it) != null }
        val typedNew = new.filter { strokeFor(it) != null }
        val common = typedOld.commonPrefixWith(typedNew).length
        val strokes = ArrayList<KeyStroke>()
        for (i in common until typedOld.length) strokes.add(KeyStroke(Key.BACKSPACE))
        strokes.addAll(type(typedNew.substring(common)).strokes)
        return TypedText(strokes, new.filter { strokeFor(it) == null })
    }
}

object KeyboardReport {
    val RELEASE = ByteArray(8)

    fun press(modifiers: Int, vararg usages: Int): ByteArray {
        require(usages.size <= 6) { "a boot keyboard report holds at most 6 keys" }
        val r = ByteArray(8)
        r[0] = modifiers.toByte()
        for ((i, u) in usages.withIndex()) r[2 + i] = u.toByte()
        return r
    }

    /** Press and release for every stroke. The release keeps doubled letters apart. */
    fun sequence(strokes: List<KeyStroke>): List<ByteArray> {
        val out = ArrayList<ByteArray>(strokes.size * 2)
        for (s in strokes) {
            out.add(press(s.modifiers, s.usage))
            out.add(RELEASE)
        }
        return out
    }
}

object MouseReport {
    const val LEFT = 1
    const val RIGHT = 2
    const val MIDDLE = 4

    fun of(buttons: Int, dx: Int = 0, dy: Int = 0, wheel: Int = 0, pan: Int = 0): ByteArray = byteArrayOf(
        HidDescriptors.POINTER_ID_MOUSE.toByte(), buttons.toByte(),
        clamp(dx), clamp(dy), clamp(wheel), clamp(pan),
    )

    /** One finger movement can be longer than a report allows, so it is split without losing any. */
    fun move(buttons: Int, dx: Int, dy: Int): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var x = dx
        var y = dy
        do {
            val sx = x.coerceIn(-127, 127)
            val sy = y.coerceIn(-127, 127)
            out.add(of(buttons, sx, sy))
            x -= sx
            y -= sy
        } while (x != 0 || y != 0)
        return out
    }

    private fun clamp(v: Int) = v.coerceIn(-127, 127).toByte()
}

object ConsumerKey {
    const val PLAY_PAUSE = 0xCD
    const val NEXT = 0xB5
    const val PREVIOUS = 0xB6
    const val MUTE = 0xE2
    const val VOLUME_UP = 0xE9
    const val VOLUME_DOWN = 0xEA
    const val BRIGHTNESS_UP = 0x6F
    const val BRIGHTNESS_DOWN = 0x70

    /** Report ID plus one 16-bit usage, as the descriptor declares it. */
    fun report(usage: Int): ByteArray = byteArrayOf(
        HidDescriptors.POINTER_ID_CONSUMER.toByte(), (usage and 0xFF).toByte(), (usage shr 8).toByte(),
    )

    val RELEASE: ByteArray = report(0)
}

data class GamepadState(
    val buttons: Int = 0,
    /** 0 is centred, 1 is up, then clockwise to 8. */
    val hat: Int = 0,
    val x: Int = 0,
    val y: Int = 0,
    val z: Int = 0,
    val rz: Int = 0,
) {
    fun report(): ByteArray = byteArrayOf(
        (buttons and 0xFF).toByte(), ((buttons shr 8) and 0xFF).toByte(),
        (hat and 0x0F).toByte(),
        x.coerceIn(-127, 127).toByte(), y.coerceIn(-127, 127).toByte(),
        z.coerceIn(-127, 127).toByte(), rz.coerceIn(-127, 127).toByte(),
    )
}

/**
 * Keeps track of the fingers on the screen. Every report names all of them, and a lifted finger is
 * named once more so that the computer sees it go. Positions run from 0 to [HidDescriptors.TOUCH_MAX].
 */
class TouchState {
    private class Finger(val pointer: Int, var x: Int, var y: Int)

    /** The place in the array is the number the computer knows the finger by. */
    private val fingers = arrayOfNulls<Finger>(HidDescriptors.TOUCH_FINGERS)

    /** False if five fingers are down already; the extra one is ignored until it lifts. */
    fun down(pointer: Int, x: Int, y: Int): Boolean {
        if (fingers.any { it?.pointer == pointer }) return move(pointer, x, y)
        val free = fingers.indexOfFirst { it == null }
        if (free < 0) return false
        fingers[free] = Finger(pointer, limit(x), limit(y))
        return true
    }

    fun move(pointer: Int, x: Int, y: Int): Boolean {
        val f = fingers.firstOrNull { it?.pointer == pointer } ?: return false
        f.x = limit(x)
        f.y = limit(y)
        return true
    }

    /** Where the fingers are now. [millis] is any clock that runs evenly. */
    fun report(millis: Long): ByteArray = encode(millis, emptyList())

    /** Lifts one finger and gives the report that says so, or null if it was never counted. */
    fun up(pointer: Int, millis: Long): ByteArray? {
        val i = fingers.indexOfFirst { it?.pointer == pointer }
        if (i < 0) return null
        return encode(millis, listOf(i)).also { fingers[i] = null }
    }

    private fun encode(millis: Long, lifted: List<Int>): ByteArray {
        val r = ByteArray(HidDescriptors.TOUCH_REPORT_LENGTH)
        r[0] = HidDescriptors.TOUCH_ID.toByte()
        var at = 1
        var count = 0
        for ((i, f) in fingers.withIndex()) {
            if (f == null) continue
            r[at] = if (i in lifted) 0 else 1
            r[at + 1] = i.toByte()
            put(r, at + 2, f.x)
            put(r, at + 4, f.y)
            at += 6
            count++
        }
        put(r, r.size - 3, (millis * 10 and 0xFFFF).toInt())
        r[r.size - 1] = count.toByte()
        return r
    }

    private fun limit(v: Int) = v.coerceIn(0, HidDescriptors.TOUCH_MAX)

    companion object {
        private fun put(r: ByteArray, at: Int, v: Int) {
            r[at] = v.toByte()
            r[at + 1] = (v shr 8).toByte()
        }

        /** All five fingers up, whatever was down before. */
        val RELEASE = ByteArray(HidDescriptors.TOUCH_REPORT_LENGTH).also { r ->
            r[0] = HidDescriptors.TOUCH_ID.toByte()
            for (i in 0 until HidDescriptors.TOUCH_FINGERS) r[2 + i * 6] = i.toByte()
            r[r.size - 1] = HidDescriptors.TOUCH_FINGERS.toByte()
        }
    }
}

object Midi {
    fun noteOn(note: Int, velocity: Int = 100, channel: Int = 0) =
        byteArrayOf((0x90 or channel).toByte(), note.toByte(), velocity.toByte())

    fun noteOff(note: Int, channel: Int = 0) =
        byteArrayOf((0x80 or channel).toByte(), note.toByte(), 0)

    fun control(controller: Int, value: Int, channel: Int = 0) =
        byteArrayOf((0xB0 or channel).toByte(), controller.toByte(), value.toByte())

    val ALL_NOTES_OFF: ByteArray = control(123, 0)
}
