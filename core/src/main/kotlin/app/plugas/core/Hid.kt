// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

/** HID report descriptors, written from the USB HID 1.11 and HID Usage Tables specifications. */
object HidDescriptors {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** A number for the reports, or nothing where a function has only one kind of report. */
    private fun number(id: Int) = if (id == 0) ByteArray(0) else bytes(0x85, id)

    /** Boot-protocol keyboard, 8-byte report. */
    fun keyboard(id: Int) = bytes(
        0x05, 0x01, // Usage Page (Generic Desktop)
        0x09, 0x06, // Usage (Keyboard)
        0xA1, 0x01, // Collection (Application)
    ) + number(id) + bytes(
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

    /** Without a report ID, so that BIOS setup screens accept it. */
    val KEYBOARD = keyboard(0)

    const val POINTER_ID_MOUSE = 1
    const val POINTER_ID_CONSUMER = 2
    const val POINTER_REPORT_LENGTH = 6

    /** Relative mouse and media keys. */
    fun pointer(mouse: Int, consumer: Int) = bytes(
        0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, // Mouse, Application
        0x85, mouse,
        0x09, 0x01, 0xA1, 0x00, //   Pointer, Physical
        0x05, 0x09, 0x19, 0x01, 0x29, 0x05, 0x15, 0x00, 0x25, 0x01,
        0x75, 0x01, 0x95, 0x05, 0x81, 0x02, // 5 buttons
        0x75, 0x03, 0x95, 0x01, 0x81, 0x01, // padding
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38,
        0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06, // X, Y, wheel
        0x05, 0x0C, 0x0A, 0x38, 0x02, 0x95, 0x01, 0x81, 0x06, // AC Pan (horizontal wheel)
        0xC0, 0xC0,
        0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, // Consumer Control, Application
        0x85, consumer,
        0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03,
        0x75, 0x10, 0x95, 0x01, 0x81, 0x00, // one 16-bit usage
        0xC0
    )

    /** Both in one function, to save HID slots. */
    val POINTER = pointer(POINTER_ID_MOUSE, POINTER_ID_CONSUMER)

    /** A FIDO security key: packets of 64 bytes both ways. */
    val SECURITY_KEY = bytes(
        0x06, 0xD0, 0xF1, 0x09, 0x01, 0xA1, 0x01, // FIDO Alliance, U2F HID Authenticator Device, Application
        0x09, 0x20, 0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x40, 0x81, 0x02, // to the computer
        0x09, 0x21, 0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x40, 0x91, 0x02, // from the computer
        0xC0
    )

    const val GAMEPAD_REPORT_LENGTH = 9

    /** 16 buttons, a hat switch and four 8-bit axes. */
    fun gamepad(id: Int) = bytes(
        0x05, 0x01, 0x09, 0x05, 0xA1, 0x01, // Game Pad, Application
    ) + number(id) + bytes(
        0x05, 0x09, 0x19, 0x01, 0x29, 0x10, 0x15, 0x00, 0x25, 0x01,
        0x75, 0x01, 0x95, 0x10, 0x81, 0x02, // 16 buttons
        0x05, 0x01, 0x09, 0x39, 0x15, 0x01, 0x25, 0x08,
        0x35, 0x00, 0x46, 0x3B, 0x01, 0x65, 0x14,
        0x75, 0x04, 0x95, 0x01, 0x81, 0x42, // hat, null state 0
        0x65, 0x00, 0x45, 0x00,
        0x75, 0x04, 0x95, 0x01, 0x81, 0x01, // padding
        0x09, 0x30, 0x09, 0x31, 0x09, 0x32, 0x09, 0x35,
        0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x04, 0x81, 0x02, // X, Y, Z, Rz
        // The triggers once more as pedals. Without them games take the right stick for the triggers.
        0x05, 0x02, 0x09, 0xC5, 0x09, 0xC4,
        0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x02, 0x81, 0x02, // brake, accelerator
        0xC0
    )

    val GAMEPAD = gamepad(0)

    const val PEN_REPORT_LENGTH = 10
    const val PEN_ID = 1
    const val PEN_KEYS_ID = 2
    const val PEN_MAX = 32767
    const val PEN_FORCE = 4095

    /**
     * A drawing tablet: where the pen is, how hard it presses, how far it leans, its button and its other
     * end. The number for "Digitizer" and not that for "Pen" says that nothing is shown under the pen, so that
     * the computer spreads it over its own screen. The size is that of a common phone held sideways.
     *
     * The keyboard beside it is for keys like "undo", which such tablets have too. It is needed for another
     * reason as well: Linux before 5.18, and Android with it, takes nothing from a device that is a
     * "Digitizer" and nothing else (seen in the lab with 5.15).
     */
    val PEN = bytes(
        0x05, 0x0D, 0x09, 0x01, 0xA1, 0x01, 0x85, PEN_ID, // Digitizer, Application
        0x09, 0x20, 0xA1, 0x00, //   Stylus, Physical
        0x09, 0x42, 0x09, 0x44, 0x09, 0x45, 0x09, 0x3C, // tip, button, eraser, turned round
        0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x04, 0x81, 0x02,
        0x95, 0x01, 0x81, 0x03,
        0x09, 0x32, 0x81, 0x02, // near
        0x95, 0x02, 0x81, 0x03,
        0x05, 0x01, 0x26, 0xFF, 0x7F, 0x75, 0x10, 0x95, 0x01, 0x55, 0x0E, 0x65, 0x11, // in hundredths of a centimetre
        0x35, 0x00, 0x46, 0x78, 0x05, 0x09, 0x30, 0x81, 0x02, // X over 14 cm
        0x46, 0x08, 0x03, 0x09, 0x31, 0x81, 0x02, // Y over 7.8 cm
        0x05, 0x0D, 0x55, 0x00, 0x65, 0x00, 0x45, 0x00, 0x26, 0xFF, 0x0F, 0x09, 0x30, 0x81, 0x02, // force
        0x15, 0xA6, 0x25, 0x5A, 0x35, 0xA6, 0x45, 0x5A, 0x65, 0x14, 0x75, 0x08, 0x95, 0x02, 0x09, 0x3D, 0x09, 0x3E, 0x81, 0x02, // lean, in degrees
        0xC0, 0xC0,
    ) + keyboard(PEN_KEYS_ID)

    const val WHEEL_REPORT_LENGTH = 6
    const val WHEEL_MAX = 32767

    /** A steering wheel with two pedals, twelve buttons and a hat switch. */
    val WHEEL = bytes(
        0x05, 0x01, 0x09, 0x04, 0xA1, 0x01, // Joystick, Application
        0x05, 0x02, 0x09, 0xC8, 0x16, 0x01, 0x80, 0x26, 0xFF, 0x7F, 0x75, 0x10, 0x95, 0x01, 0x81, 0x02, // steering
        0x09, 0xC4, 0x09, 0xC5, 0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x02, 0x81, 0x02, // accelerator, brake
        0x05, 0x09, 0x19, 0x01, 0x29, 0x0C, 0x25, 0x01, 0x75, 0x01, 0x95, 0x0C, 0x81, 0x02,
        0x05, 0x01, 0x09, 0x39, 0x15, 0x01, 0x25, 0x08, 0x35, 0x00, 0x46, 0x3B, 0x01, 0x65, 0x14,
        0x75, 0x04, 0x95, 0x01, 0x81, 0x42, // hat, null state 0
        0xC0,
    )

    const val DIAL_ID = 3

    /** One full turn of the knob, in tenths of a degree. */
    const val DIAL_TURN = 3600

    /**
     * A knob to turn and press. Its own language is the one that Windows wants for its menu of the same
     * name. Linux understands it too, but no desktop does anything with it. So it is a mouse wheel and
     * volume keys as well, which work everywhere.
     */
    val DIAL = POINTER + bytes(
        0x05, 0x01, 0x09, 0x0E, 0xA1, 0x01, // System Multi-Axis Controller, Application
        0x85, DIAL_ID,
        0x05, 0x0D, 0x09, 0x21, 0xA1, 0x02, //   Puck, Logical
        0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x01, 0xA1, 0x00,
        0x05, 0x09, 0x09, 0x01, 0x81, 0x02, // pressed
        0x05, 0x01, 0x09, 0x37, 0x75, 0x0F, 0x55, 0x0F, 0x65, 0x14, // turned, in tenths of a degree
        0x36, 0xF0, 0xF1, 0x46, 0x10, 0x0E, 0x16, 0xF0, 0xF1, 0x26, 0x10, 0x0E, 0x81, 0x06,
        0xC0, 0xC0, 0xC0,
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
     * A touch screen for five fingers. Windows asks the device how many fingers it takes. Newer kernels
     * give the answer in [answers]; older ones (5.15 and 6.8 among them) can only say zero, so expect it to work
     * with Linux and Android on the other end and to need a phone test with Windows.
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

    /** What a computer gets that asks for a report instead of waiting for one, by its number: nothing pressed, and the most fingers at once. */
    fun answers(kind: DeviceKind): Map<Int, ByteArray> = when (kind) {
        DeviceKind.KEYBOARD, DeviceKind.SCANNER -> mapOf(0 to ByteArray(8))
        DeviceKind.MOUSE -> mapOf(
            0 to ByteArray(1), // Nobody should ask for this one, but then nobody waits either.
            POINTER_ID_MOUSE to bytes(POINTER_ID_MOUSE, 0, 0, 0, 0, 0),
            POINTER_ID_CONSUMER to bytes(POINTER_ID_CONSUMER, 0, 0),
        )
        DeviceKind.GAMEPAD -> mapOf(0 to ByteArray(GAMEPAD_REPORT_LENGTH))
        DeviceKind.TOUCHSCREEN -> mapOf(0 to ByteArray(1), TOUCH_ID to TouchState.RELEASE, TOUCH_ID_LIMIT to bytes(TOUCH_ID_LIMIT, TOUCH_FINGERS))
        DeviceKind.SECURITY_KEY -> mapOf(0 to ByteArray(64))
        DeviceKind.PEN -> mapOf(0 to ByteArray(1), PEN_ID to PenReport.AWAY, PEN_KEYS_ID to PenReport.NO_KEY)
        DeviceKind.WHEEL -> mapOf(0 to WheelState().report())
        DeviceKind.DIAL -> answers(DeviceKind.MOUSE) + (DIAL_ID to DialReport.RELEASE)
        else -> emptyMap()
    }
}

object Mod {
    const val CTRL = 0x01
    const val SHIFT = 0x02
    const val ALT = 0x04
    const val GUI = 0x08

    /** The right Alt key, which types the third character on a key in many countries. */
    const val ALT_GR = 0x40
}

/** Keyboard usages for the keys the app offers. */
object Key {
    const val ENTER = 0x28
    const val ESC = 0x29
    const val BACKSPACE = 0x2A
    const val TAB = 0x2B
    const val SPACE = 0x2C
    const val CAPS_LOCK = 0x39
    const val F1 = 0x3A
    const val PRINT_SCREEN = 0x46
    const val INSERT = 0x49
    const val MENU = 0x65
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

/**
 * A keyboard under several fingers. Keys stay down as long as their finger does. A modifier that was
 * tapped alone stays down until the next key, so that one finger is enough for Ctrl and C.
 */
class KeysDown {
    /** In the order they were pressed, because a report has room for six. */
    private val keys = LinkedHashSet<Int>()
    private var held = 0
    private var waiting = 0

    /** Modifiers that were down when another key was pressed; those are not left waiting. */
    private var used = 0

    /** What the computer sees as pressed. */
    val modifiers: Int get() = held or waiting
    val pressed: Set<Int> get() = keys

    fun press(usage: Int): ByteArray {
        keys.add(usage)
        used = used or held
        return report()
    }

    fun lift(usage: Int): ByteArray {
        keys.remove(usage)
        if (keys.isEmpty()) waiting = 0
        return report()
    }

    fun pressModifier(bit: Int): ByteArray {
        // A second tap takes a waiting one back.
        if (waiting and bit != 0) {
            waiting = waiting and bit.inv()
            used = used or bit
        } else {
            used = used and bit.inv()
        }
        held = held or bit
        return report()
    }

    fun liftModifier(bit: Int): ByteArray {
        held = held and bit.inv()
        if (used and bit == 0) waiting = waiting or bit
        return report()
    }

    fun clear(): ByteArray {
        keys.clear()
        held = 0
        waiting = 0
        used = 0
        return KeyboardReport.RELEASE
    }

    private fun report() = KeyboardReport.press(modifiers, *keys.take(6).toIntArray())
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
        trigger(LEFT_TRIGGER), trigger(RIGHT_TRIGGER),
    )

    /** On a screen they are pressed or not, nothing between. */
    private fun trigger(bit: Int): Byte = if (buttons shr bit and 1 == 1) -1 else 0

    private companion object {
        const val LEFT_TRIGGER = 8
        const val RIGHT_TRIGGER = 9
    }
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

/** What a drawing tablet says. Places run from 0 to [HidDescriptors.PEN_MAX], force from 0 to 1, leaning in degrees. */
object PenReport {
    const val BUTTON = 0x02
    private const val TIP = 0x01
    private const val ERASER = 0x04
    private const val TURNED = 0x08
    private const val NEAR = 0x20

    /** The pen is out of reach. Nothing is held down any more. */
    val AWAY = ByteArray(HidDescriptors.PEN_REPORT_LENGTH).apply { this[0] = HidDescriptors.PEN_ID.toByte() }

    /** A key of the keyboard beside it. */
    fun key(modifiers: Int, usage: Int) = byteArrayOf(HidDescriptors.PEN_KEYS_ID.toByte()) + KeyboardReport.press(modifiers, usage)
    val NO_KEY = byteArrayOf(HidDescriptors.PEN_KEYS_ID.toByte()) + KeyboardReport.RELEASE

    /** [force] of 0 is a pen that floats above. Whatever touches presses at least a little, or drawing programs see nothing. */
    fun of(x: Int, y: Int, force: Float, touching: Boolean, button: Boolean = false, eraser: Boolean = false, leanX: Int = 0, leanY: Int = 0): ByteArray {
        val r = ByteArray(HidDescriptors.PEN_REPORT_LENGTH)
        var flags = NEAR
        if (touching) flags = flags or if (eraser) ERASER else TIP
        if (eraser) flags = flags or TURNED
        if (button) flags = flags or BUTTON
        r[0] = HidDescriptors.PEN_ID.toByte()
        r[1] = flags.toByte()
        put(r, 2, x.coerceIn(0, HidDescriptors.PEN_MAX))
        put(r, 4, y.coerceIn(0, HidDescriptors.PEN_MAX))
        val pressed = if (force.isNaN()) 0 else (force.coerceIn(0f, 1f) * HidDescriptors.PEN_FORCE).toInt()
        put(r, 6, if (touching) pressed.coerceAtLeast(1) else 0)
        r[8] = leanX.coerceIn(-90, 90).toByte()
        r[9] = leanY.coerceIn(-90, 90).toByte()
        return r
    }

    /**
     * Android tells how far a pen leans and to which side, the computer wants it along both edges.
     * [tilt] is 0 upright and half a turn's half lying flat, [turn] is 0 with the tip pointing up the screen.
     */
    fun lean(tilt: Float, turn: Float): Pair<Int, Int> {
        fun degrees(part: Double) = Math.toDegrees(Math.atan(Math.tan(tilt.toDouble().coerceIn(0.0, 1.55)) * part)).let { Math.round(it).toInt() }
        // The tip points up, so the other end leans down the screen, towards the user.
        return degrees(-Math.sin(turn.toDouble())) to degrees(Math.cos(turn.toDouble()))
    }

    private fun put(r: ByteArray, at: Int, v: Int) {
        r[at] = v.toByte()
        r[at + 1] = (v shr 8).toByte()
    }
}

/** A steering wheel: [turn] from -1 far left to 1 far right, pedals from 0 to 1. */
data class WheelState(val turn: Float = 0f, val gas: Float = 0f, val brake: Float = 0f, val buttons: Int = 0, val hat: Int = 0) {
    fun report(): ByteArray {
        val t = (part(turn, -1f) * HidDescriptors.WHEEL_MAX).toInt()
        return byteArrayOf(
            t.toByte(), (t shr 8).toByte(), (part(gas, 0f) * 255).toInt().toByte(), (part(brake, 0f) * 255).toInt().toByte(),
            buttons.toByte(), (buttons shr 8 and 0x0F or (hat and 0x0F shl 4)).toByte(),
        )
    }

    private fun part(v: Float, least: Float) = if (v.isNaN()) 0f else v.coerceIn(least, 1f)
}

object DialReport {
    /** [by] in tenths of a degree, to the right if positive. */
    fun of(pressed: Boolean, by: Int): ByteArray {
        val v = by.coerceIn(-HidDescriptors.DIAL_TURN, HidDescriptors.DIAL_TURN) shl 1 or if (pressed) 1 else 0
        return byteArrayOf(HidDescriptors.DIAL_ID.toByte(), v.toByte(), (v shr 8).toByte())
    }

    val RELEASE = of(false, 0)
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
