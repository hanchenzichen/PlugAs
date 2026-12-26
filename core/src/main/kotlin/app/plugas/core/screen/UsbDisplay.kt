// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.screen

import app.plugas.core.PipeDevice
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/**
 * The phone as a screen on the cable, in the words of "Generic USB Display" that Linux knows since 5.13
 * (`include/drm/gud.h`). The computer sends rectangles of its picture, packed with LZ4 where that helps.
 *
 * This half is what the root helper needs: fixed answers, and how much is about to come. Everything
 * that looks into a picture is in [UsbDisplay], in the app.
 */
object Gud {
    /** By this number Linux finds screens of this kind. It belongs to the protocol, not to a maker. */
    const val VENDOR = 0x1D50
    const val PRODUCT = 0x614D

    private const val GET_STATUS = 0
    private const val GET_DESCRIPTOR = 1
    private const val GET_FORMATS = 0x40
    private const val GET_PROPERTIES = 0x41
    private const val GET_CONNECTORS = 0x50
    private const val GET_CONNECTOR_PROPERTIES = 0x51
    private const val FORCE_DETECT = 0x53
    private const val GET_CONNECTOR_STATUS = 0x54
    private const val GET_MODES = 0x55
    private const val GET_EDID = 0x56
    const val SET_BUFFER = 0x60
    const val SET_STATE_CHECK = 0x61
    const val SET_STATE_COMMIT = 0x62
    const val SET_CONTROLLER = 0x63
    const val SET_DISPLAY = 0x64

    private const val MAGIC = 0x1D50614D
    const val RGB565 = 0x40

    /** The longest side, and how much comes in one piece: enough that few are needed, and little to hold. */
    const val LONGEST = 1920
    private const val SHORTEST = 320
    const val PIECE = 2 shl 20

    private const val INVALID = 4
    private const val ROTATION: Short = 50
    private const val PROPERTY_BYTES = 10
    private const val LONG_CM = 15
    private const val SHORT_CM = 7
    private const val MODE_BYTES = 24
    const val STATE_BYTES = MODE_BYTES + 2
    const val BUFFER_BYTES = 25

    /**
     * The sizes to choose from for a phone whose sides are [long] and [short]: its own shape first, in two
     * sizes because phones are small, then those that everybody knows, each lying and standing.
     */
    fun sizes(long: Int, short: Int, upright: Boolean): List<ScreenSize> {
        val own = if (long < 2 * SHORTEST || short < SHORTEST || short > long) emptyList() else listOf(LONGEST, 1280).map { side ->
            // Never more dots than the phone has, and sides that every decoder and desktop can halve.
            val l = minOf(side, long) / 8 * 8
            ScreenSize(l, (l.toLong() * short / long / 8 * 8).toInt(), 60)
        }.filter { it.height >= SHORTEST }
        val lying = (own + ScreenSize(1920, 1080, 60) + ScreenSize(1280, 720, 60)).distinct()
        val standing = lying.map { ScreenSize(it.height, it.width, it.fps) }
        return if (upright) standing + lying else lying + standing
    }

    /** What to say to a question on the control pipe, or null to refuse. [refused] is about the last thing that we were told. */
    fun answer(ask: PipeDevice.Setup, sizes: List<ScreenSize>, refused: Boolean): ByteArray? = when (ask.request) {
        GET_STATUS -> byteArrayOf(if (refused) INVALID.toByte() else 0)
        GET_DESCRIPTOR -> bytes(30) {
            putInt(MAGIC).put(1)
            // After each order the computer asks whether it was understood.
            putInt(1)
            // LZ4.
            put(1)
            putInt(PIECE)
            putInt(SHORTEST).putInt(LONGEST).putInt(SHORTEST).putInt(LONGEST)
        }
        // Half the bytes of full colours, and the cable is the narrow place.
        GET_FORMATS -> byteArrayOf(RGB565.toByte())
        // Kotlin can't send an answer without a single byte, so there is one property each: it isn't turned
        // around, and one that means nothing, which computers skip.
        GET_PROPERTIES -> bytes(PROPERTY_BYTES) { putShort(ROTATION).putLong(1) }
        GET_CONNECTOR_PROPERTIES -> bytes(PROPERTY_BYTES) { putShort(-1).putLong(0) }
        // As large as a phone, or a desktop would draw everything far too small.
        GET_EDID -> Edid.of("PlugAs Screen", sizes, if (sizes[0].upright) SHORT_CM else LONG_CM, if (sizes[0].upright) LONG_CM else SHORT_CM)
        // One plug, of a kind that says nothing special.
        GET_CONNECTORS -> ByteArray(5)
        GET_CONNECTOR_STATUS -> byteArrayOf(1)
        GET_MODES -> bytes(MODE_BYTES * sizes.size) { sizes.forEachIndexed { i, s -> mode(this, s, i == 0) } }
        FORCE_DETECT, SET_BUFFER, SET_STATE_CHECK, SET_STATE_COMMIT, SET_CONTROLLER, SET_DISPLAY -> if (ask.toComputer) null else ByteArray(0)
        else -> null
    }

    private fun mode(to: ByteBuffer, s: ScreenSize, best: Boolean) {
        val across = s.width + 160
        val down = s.height + 30
        to.putInt((across.toLong() * down * s.fps / 1000).toInt())
        for (v in listOf(s.width, s.width + 48, s.width + 80, across, s.height, s.height + 3, s.height + 8, down)) to.putShort(v.toShort())
        to.putInt(if (best) 1 shl 10 else 0)
    }

    /** How many bytes of picture follow an order, or -1 if it makes no sense. */
    fun following(request: Int, data: ByteArray): Int {
        if (request != SET_BUFFER) return if (request == SET_STATE_CHECK && data.size < STATE_BYTES) -1 else 0
        if (data.size < BUFFER_BYTES) return -1
        val b = Buffer(data)
        return if (b.isSane) b.coming else -1
    }

    /** One rectangle that is about to come. */
    class Buffer(data: ByteArray) {
        val x: Int
        val y: Int
        val width: Int
        val height: Int
        val length: Int
        val packed: Boolean
        private val packedLength: Int

        init {
            val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            x = b.int
            y = b.int
            width = b.int
            height = b.int
            length = b.int
            packed = b.get().toInt() != 0
            packedLength = b.int
        }

        val coming get() = if (packed) packedLength else length
        val isSane
            get() = x in 0..LONGEST && y in 0..LONGEST && width in 1..LONGEST && height in 1..LONGEST &&
                length == width * height * 2 && length <= PIECE && coming in 1..length
    }

    private fun bytes(size: Int, fill: ByteBuffer.() -> Unit) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()
}

/** The computer's picture on the cable, put together again. It knows nothing of Android. */
class UsbDisplay(private val log: (String) -> Unit, private val send: (ByteArray) -> Unit, private val changed: () -> Unit) : Closeable {
    /** One picture, two bytes a dot. Hold [lock] while you look. */
    class Frame(val width: Int, val height: Int) {
        val dots = ByteArray(width * height * 2)
    }

    val lock = Any()

    /** What the computer shows, or null while it shows nothing. */
    var frame: Frame? = null
        private set

    /** Called with each rectangle, from a thread of ours. [changed] only comes when a picture begins, ends or changes its size. */
    @Volatile var onPicture: () -> Unit = {}

    /** Goes up with each rectangle. */
    @Volatile var drawn = 0
        private set

    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var open = true

    private var wanted: Frame? = null
    private var lit = false
    private var next: Gud.Buffer? = null
    private var got = 0
    private val piece = ByteArray(Gud.PIECE)
    private val unpacked = ByteArray(Gud.PIECE)
    private var bad = 0

    private val worker = thread(name = "usb-display", isDaemon = true) {
        try {
            while (open) take(queue.take())
        } catch (_: InterruptedException) {
        }
    }

    /** A message from the root helper: the number of a pipe and what came there. */
    fun heard(data: ByteArray) {
        if (data.isNotEmpty()) queue.add(data)
    }

    override fun close() {
        open = false
        worker.interrupt()
    }

    private fun take(data: ByteArray) {
        when {
            data[0] == PipeDevice.ORDER -> order(data)
            // That a pipe starts anew says nothing more than the empty order before it.
            data[0].toInt() != 0 || data.size == 1 -> Unit
            else -> {
                picture(data)
                send(byteArrayOf(0))
            }
        }
    }

    private fun order(data: ByteArray) {
        if (data.size < 2) {
            // The computer is gone, or starts anew.
            next = null
            wanted = null
            lit = false
            return show(null)
        }
        val body = data.copyOfRange(2, data.size)
        when (data[1].toInt() and 0xFF) {
            Gud.SET_BUFFER -> {
                next = if (body.size < Gud.BUFFER_BYTES) null else Gud.Buffer(body).takeIf { it.isSane }
                got = 0
            }
            Gud.SET_STATE_CHECK -> if (body.size >= Gud.STATE_BYTES) {
                val b = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
                val width = b.getShort(4).toInt()
                val height = b.getShort(12).toInt()
                if (width in 1..Gud.LONGEST && height in 1..Gud.LONGEST) {
                    // The same size again keeps what is there: the computer sends only what changes.
                    wanted = synchronized(lock) { frame }?.takeIf { it.width == width && it.height == height } ?: Frame(width, height)
                }
            }
            Gud.SET_STATE_COMMIT -> if (lit) show(wanted)
            Gud.SET_DISPLAY -> {
                lit = body.isNotEmpty() && body[0].toInt() != 0
                show(if (lit) wanted else null)
            }
        }
    }

    private fun show(f: Frame?) {
        synchronized(lock) {
            if (frame === f) return
            frame = f
        }
        changed()
    }

    private fun picture(data: ByteArray) {
        val b = next ?: return
        val size = minOf(data.size - 1, b.coming - got)
        System.arraycopy(data, 1, piece, got, size)
        got += size
        if (got < b.coming) return
        next = null
        val from = if (!b.packed) piece else if (Lz4.unpack(piece, b.coming, unpacked) == b.length) unpacked else null
        // Between "this is the size" and "light it up" the first picture may already come.
        val to = synchronized(lock) { frame } ?: wanted
        if (from == null || to == null || b.x + b.width > to.width || b.y + b.height > to.height) {
            if (bad++ == 0) log("usb display: a piece that doesn't fit, ${b.coming} bytes for ${b.width}x${b.height} at ${b.x},${b.y} on ${to?.width}x${to?.height}")
            return
        }
        synchronized(lock) {
            for (line in 0 until b.height) System.arraycopy(from, line * b.width * 2, to.dots, ((b.y + line) * to.width + b.x) * 2, b.width * 2)
        }
        drawn++
        onPicture()
    }
}

/** Undoes LZ4 (the block format). Everything that it is told is checked, because it comes from outside. */
object Lz4 {
    /** Unpacks the first [length] bytes of [from] and says how many there were, or -1 if they make no sense. */
    fun unpack(from: ByteArray, length: Int, to: ByteArray): Int {
        var at = 0
        var out = 0
        while (at < length) {
            val token = from[at++].toInt() and 0xFF
            var plain = token ushr 4
            if (plain == 15) {
                while (true) {
                    if (at >= length) return -1
                    val more = from[at++].toInt() and 0xFF
                    plain += more
                    if (plain > to.size) return -1
                    if (more != 255) break
                }
            }
            if (plain > length - at || plain > to.size - out) return -1
            System.arraycopy(from, at, to, out, plain)
            at += plain
            out += plain
            // The last part has nothing to repeat.
            if (at == length) return out
            if (length - at < 2) return -1
            val back = (from[at].toInt() and 0xFF) or ((from[at + 1].toInt() and 0xFF) shl 8)
            at += 2
            if (back == 0 || back > out) return -1
            var again = (token and 15) + 4
            if (again == 19) {
                while (true) {
                    if (at >= length) return -1
                    val more = from[at++].toInt() and 0xFF
                    again += more
                    if (again > to.size) return -1
                    if (more != 255) break
                }
            }
            if (again > to.size - out) return -1
            // What is repeated may reach into itself, so double what is there until it is enough.
            var there = back
            val start = out - back
            var left = again
            while (left > 0) {
                val some = minOf(there, left)
                System.arraycopy(to, start, to, out, some)
                out += some
                left -= some
                there += some
            }
        }
        return -1
    }
}
