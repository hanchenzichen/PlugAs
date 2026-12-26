// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import app.plugas.core.screen.ScreenSize
import java.io.DataInputStream
import java.io.DataOutputStream

enum class ProbeResult {
    /** The kernel created a test instance. */
    OK,

    /** Already set up by the phone maker, so it was not tested again. */
    PRESENT,

    /** The kernel has no such driver. */
    MISSING,

    /** All four HID slots are taken. */
    SLOTS_FULL,

    /** The phone restarted during an earlier test of this one, so it is skipped from then on. */
    CRASHED,

    /** The kernel doesn't even allow an empty gadget next to the phone's own one. */
    REFUSED,
    FAILED,
}

data class ControllerInfo(val name: String, val state: String, val maxSpeed: String)

data class GadgetInfo(val name: String, val controller: String, val functions: List<String>, val linked: List<String>)

data class ScanReport(
    val kernel: String,
    val selinux: String,
    val configFs: Boolean,
    val controllers: List<ControllerInfo>,
    val gadgets: List<GadgetInfo>,
    val probes: Map<String, ProbeResult>,
    val probeErrors: Map<String, String>,
    val hidInUse: Int,
    /** Set when an earlier session ended without cleaning up, for example because the phone restarted. */
    val lastFailure: String,
    /** A few settings of the phone that explain USB trouble. Nothing in here identifies the phone. */
    val facts: Map<String, String> = emptyMap(),
    /** Whether PlugAs may use USB on this phone at all. */
    val room: Room = Room.OPEN,
    /** The phone has to be restarted before a cable goes in, see [Room]. */
    val restartFirst: Boolean = false,
    /** Why the kernel stopped last time, if the phone kept it. */
    val lastWords: String = "",
)

/**
 * What to plug in. [image] is used by DISK and CDROM only, and [panel], the phone's own screen as it
 * is held, by DISPLAY. With [trialSeconds], the helper goes back
 * by itself after that time unless it is told to keep the device, whatever happens to the app.
 */
data class PlugRequest(val kinds: Set<DeviceKind>, val image: DiskImage? = null, val trialSeconds: Int = 0, val panel: ScreenSize? = null)

data class DiskImage(val path: String, val writable: Boolean)

data class ImageFile(val path: String, val size: Long)

enum class CheckStep { BEFORE, PLUG, COMPUTER, INPUT, UNPLUG, BACK }

enum class CheckResult { PASSED, FAILED, SKIPPED }

data class CheckLine(val step: CheckStep, val result: CheckResult, val detail: String, val millis: Long)

/** What came out of plugging a device in and going back, tried once without the user doing anything. */
data class CheckReport(val kind: DeviceKind, val lines: List<CheckLine>) {
    val passed: Boolean get() = lines.none { it.result == CheckResult.FAILED }

    /** For the diagnostic report. */
    fun text(): String = "check with $kind: " + (if (passed) "passed" else "FAILED") +
        lines.joinToString("") { "\n  ${it.step} ${it.result} ${it.millis} ms ${it.detail}".trimEnd() }
}

/**
 * How long a key takes to the computer and back, in millionths of a second. A computer answers Caps
 * Lock by switching the light on the keyboard, so the way there alone is shorter than this.
 */
data class Delay(val micros: List<Int>) {
    /** The time that [percent] of the presses stayed within, or null without any answer. */
    fun within(percent: Int): Int? = micros.sorted().let { it.getOrNull((it.size * percent + 99) / 100 - 1) }
}

/** Raised for anything the user should read about. [code] picks the wording, [detail] is technical. */
class PlugException(val code: PlugError, val detail: String, cause: Throwable? = null) :
    Exception("$code: $detail", cause)

enum class PlugError {
    NO_CONFIGFS,
    NO_CONTROLLER,
    ALREADY_PLUGGED,
    NOT_PLUGGED,
    BAD_REQUEST,

    /** Nothing may be done with this phone's USB, see [Room]. */
    USB_CLOSED,
    BAD_IMAGE,
    CD_SIZE,
    IMAGE_IN_USE,
    BUILD_FAILED,
    SYSTEM_UNBIND_FAILED,
    BIND_FAILED,
    NODE_MISSING,
    NODE_STUCK,
    NO_PROGRAM,
    CAMERA_ENDED,
    SOUND_ENDED,
    RESTORE_INCOMPLETE,
    NO_SPACE,

    /** Something else took the port away while a device was plugged in. */
    TAKEN_OVER,

    /** The cable has been out for a long time. */
    LEFT_ALONE,

    /** Giving the port back had failed at first and worked in the end. */
    RESTORED_LATE,
    HELPER_LOST,
    BLUETOOTH_OFF,
    BLUETOOTH_DENIED,
    BLUETOOTH_CLOSED,
    BLUETOOTH_BUSY,

    /** Android said no, or nothing at all, and did not say why. */
    BLUETOOTH_REFUSED,
    BLUETOOTH_LOST,

    /** For the second screen: the phone's Wi-Fi is off, isn't allowed, serves another Wi-Fi Direct network, or refuses. */
    WIFI_OFF,
    WIFI_DENIED,
    WIFI_BUSY,
    WIFI_FAILED,

    /** Android's Wi-Fi would not say that this phone is a screen. */
    SCREEN_REFUSED,
    SCREEN_LOST,

    /** This phone can't show the picture that the computer sends. */
    SCREEN_NO_PICTURE,
    SCREEN_AWAY,
    NFC_OFF,
    INTERNAL,
}

/** Messages between the app and the root helper. Both ends come from one APK, so no versioning. */
object Wire {
    const val MAGIC = "PLUGAS-HELPER-1\n"
    const val MAX_FRAME = 1 shl 20

    // Requests
    const val SCAN = 1
    const val PLUG = 2
    const val UNPLUG = 3
    const val SEND = 4
    const val LIST_IMAGES = 5
    const val CREATE_IMAGE = 6
    const val RECOVER = 7
    const val FORGET = 8
    const val KEEP = 9
    const val CHECK = 10
    const val MEASURE = 11
    const val SCREEN_OPEN = 12
    const val SCREEN_JOIN = 13
    const val SCREEN_LEAVE = 14
    const val SCREEN_CLOSE = 15
    const val WHY_BLUETOOTH = 16
    const val SCREEN_TOUCH = 17

    // Replies
    const val OK = 100
    const val ERROR = 101

    // Events
    const val EVENT_STATE = 120
    /** Serial text, a [SoundCard.Message], or for the camera the [PictureSize] that the computer wants; empty for none.
     * For the second screen whatever came over the wire, and nothing at all at its end. */
    const val EVENT_DATA = 121
    const val EVENT_STALLED = 122
    const val EVENT_LOG = 123
    const val EVENT_TRIAL_OVER = 124

    /** The helper unplugged by itself. The body says why, or what went wrong with that. */
    const val EVENT_ENDED = 125

    class Frame(val type: Int, val id: Int, val body: ByteArray)

    fun write(out: DataOutputStream, type: Int, id: Int, body: ByteArray) {
        require(body.size <= MAX_FRAME) { "frame too large" }
        synchronized(out) {
            out.writeInt(body.size)
            out.writeByte(type)
            out.writeInt(id)
            out.write(body)
            out.flush()
        }
    }

    fun read(input: DataInputStream): Frame {
        val size = input.readInt()
        if (size < 0 || size > MAX_FRAME) throw java.io.IOException("bad frame size $size")
        val type = input.readUnsignedByte()
        val id = input.readInt()
        val body = ByteArray(size)
        input.readFully(body)
        return Frame(type, id, body)
    }

    inline fun body(block: DataOutputStream.() -> Unit): ByteArray {
        val bytes = java.io.ByteArrayOutputStream()
        DataOutputStream(bytes).block()
        return bytes.toByteArray()
    }

    fun reader(body: ByteArray) = DataInputStream(java.io.ByteArrayInputStream(body))

    private inline fun <T> DataOutputStream.list(items: Collection<T>, each: (T) -> Unit) {
        writeInt(items.size)
        for (i in items) each(i)
    }

    private inline fun <T> DataInputStream.list(each: () -> T): List<T> {
        val n = readInt()
        val out = ArrayList<T>()
        for (i in 0 until n) out.add(each())
        return out
    }

    fun encode(r: ScanReport): ByteArray = body {
        writeUTF(r.kernel)
        writeUTF(r.selinux)
        writeBoolean(r.configFs)
        list(r.controllers) { writeUTF(it.name); writeUTF(it.state); writeUTF(it.maxSpeed) }
        list(r.gadgets) { g ->
            writeUTF(g.name)
            writeUTF(g.controller)
            list(g.functions) { writeUTF(it) }
            list(g.linked) { writeUTF(it) }
        }
        list(r.probes.entries) { writeUTF(it.key); writeUTF(it.value.name) }
        list(r.probeErrors.entries) { writeUTF(it.key); writeUTF(it.value) }
        writeInt(r.hidInUse)
        writeUTF(r.lastFailure)
        list(r.facts.entries) { writeUTF(it.key); writeUTF(it.value) }
        writeUTF(r.room.name)
        writeBoolean(r.restartFirst)
        writeUTF(r.lastWords)
    }

    fun decodeScan(body: ByteArray): ScanReport = reader(body).run {
        ScanReport(
            kernel = readUTF(),
            selinux = readUTF(),
            configFs = readBoolean(),
            controllers = list { ControllerInfo(readUTF(), readUTF(), readUTF()) },
            gadgets = list { GadgetInfo(readUTF(), readUTF(), list { readUTF() }, list { readUTF() }) },
            probes = list { readUTF() to ProbeResult.valueOf(readUTF()) }.toMap(),
            probeErrors = list { readUTF() to readUTF() }.toMap(),
            hidInUse = readInt(),
            lastFailure = readUTF(),
            facts = list { readUTF() to readUTF() }.toMap(),
            room = Room.valueOf(readUTF()),
            restartFirst = readBoolean(),
            lastWords = readUTF(),
        )
    }

    fun encode(r: PlugRequest): ByteArray = body {
        list(r.kinds) { writeUTF(it.name) }
        writeBoolean(r.image != null)
        if (r.image != null) {
            writeUTF(r.image.path)
            writeBoolean(r.image.writable)
        }
        writeInt(r.trialSeconds)
        writeInt(r.panel?.width ?: 0)
        writeInt(r.panel?.height ?: 0)
    }

    fun decodePlug(body: ByteArray): PlugRequest = reader(body).run {
        val kinds = list { DeviceKind.valueOf(readUTF()) }.toSet()
        PlugRequest(kinds, if (readBoolean()) DiskImage(readUTF(), readBoolean()) else null, readInt(), ScreenSize(readInt(), readInt(), 60).takeIf { it.width > 0 && it.height > 0 })
    }

    fun encode(r: CheckReport): ByteArray = body {
        writeUTF(r.kind.name)
        list(r.lines) { writeUTF(it.step.name); writeUTF(it.result.name); writeUTF(it.detail.take(2000)); writeLong(it.millis) }
    }

    fun decodeCheck(body: ByteArray): CheckReport = reader(body).run {
        CheckReport(
            DeviceKind.valueOf(readUTF()),
            list { CheckLine(CheckStep.valueOf(readUTF()), CheckResult.valueOf(readUTF()), readUTF(), readLong()) },
        )
    }

    fun encode(d: Delay): ByteArray = body { list(d.micros) { writeInt(it) } }

    fun decodeDelay(body: ByteArray): Delay = Delay(reader(body).run { list { readInt() } })

    fun encodeImages(images: List<ImageFile>): ByteArray = body {
        list(images) { writeUTF(it.path); writeLong(it.size) }
    }

    fun decodeImages(body: ByteArray): List<ImageFile> =
        reader(body).run { list { ImageFile(readUTF(), readLong()) } }

    fun encodeError(e: PlugException): ByteArray = body { writeUTF(e.code.name); writeUTF(e.detail.take(4000)) }

    fun decodeError(body: ByteArray): PlugException =
        reader(body).run { PlugException(PlugError.valueOf(readUTF()), readUTF()) }

    fun encodeData(kind: DeviceKind, data: ByteArray): ByteArray = body {
        writeByte(kind.ordinal)
        write(data)
    }

    fun decodeData(body: ByteArray): Pair<DeviceKind, ByteArray> =
        DeviceKind.values()[body[0].toInt()] to body.copyOfRange(1, body.size)

    fun text(s: String): ByteArray = body { writeUTF(s) }

    fun decodeText(body: ByteArray): String = reader(body).readUTF()
}
