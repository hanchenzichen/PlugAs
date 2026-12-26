// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import app.plugas.core.nfc.CardReader
import app.plugas.core.screen.Gud
import app.plugas.core.screen.ScreenSize
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/**
 * A device for which the kernel has no driver of its own. Through FunctionFS, the way that Android's
 * ADB goes too, a program tells the kernel what the device looks like and moves the bytes itself.
 */
class PipeDevice(
    val interfaces: List<Interface>,
    /** One long stream each way, where it doesn't matter how it is cut into transfers. */
    val stream: Boolean,
    /**
     * For a device that gets orders on the control pipe: how many bytes will now come through the first
     * pipe, or -1 if the order makes no sense. Orders that do go to the app, in line with the bytes.
     */
    val following: ((Int, ByteArray) -> Int)? = null,
    /** What to say on the control pipe; null refuses. It also gets the newest report of each kind. */
    val answer: (Setup, Map<Int, ByteArray>) -> ByteArray?,
) {
    class Interface(val cls: Int, val sub: Int, val protocol: Int, val name: String, val endpoints: List<Endpoint>, val extra: ByteArray = ByteArray(0))

    /** A pipe to the computer or from it. Interrupt pipes carry a few bytes now and then. */
    class Endpoint(val toComputer: Boolean, val interrupt: Boolean = false)

    /** A question of the computer to one interface. [toComputer] says who sends the data that belong to it. */
    class Setup(val type: Int, val request: Int, val value: Int, val index: Int, val length: Int) {
        val toComputer: Boolean get() = type and 0x80 != 0
    }

    val endpoints: List<Endpoint> get() = interfaces.flatMap { it.endpoints }

    /** The whole look of the device, once for each speed of the cable. */
    fun descriptors(): ByteArray {
        val speeds = listOf(FULL_PACKET, HIGH_PACKET, SUPER_PACKET).map { one(it) }
        val body = ByteArrayOutputStream()
        for (s in speeds) body.write(le(s.first, 4))
        for (s in speeds) body.write(s.second)
        return le(DESCRIPTORS_V2, 4) + le(12 + body.size(), 4) + le(ALL_SPEEDS, 4) + body.toByteArray()
    }

    private fun one(packet: Int): Pair<Int, ByteArray> {
        val out = ByteArrayOutputStream()
        var count = 0
        var address = 0
        for ((n, i) in interfaces.withIndex()) {
            out.write(byteArrayOf(9, 4, n.toByte(), 0, i.endpoints.size.toByte(), i.cls.toByte(), i.sub.toByte(), i.protocol.toByte(), (n + 1).toByte()))
            count++
            if (i.extra.isNotEmpty()) {
                out.write(i.extra)
                count++
            }
            for (e in i.endpoints) {
                address++
                val size = if (e.interrupt) INTERRUPT_PACKET else packet
                out.write(byteArrayOf(7, 5, (address or if (e.toComputer) 0x80 else 0).toByte(), if (e.interrupt) 3 else 2) + le(size, 2))
                out.write(if (!e.interrupt) 0 else if (packet == FULL_PACKET) 32 else 9)
                count++
                if (packet == SUPER_PACKET) {
                    out.write(byteArrayOf(6, 0x30, 0, 0) + le(if (e.interrupt) INTERRUPT_PACKET else 0, 2))
                    count++
                }
            }
        }
        return count to out.toByteArray()
    }

    fun strings(): ByteArray {
        val names = ByteArrayOutputStream()
        for (i in interfaces) names.write(i.name.toByteArray() + 0)
        return le(STRINGS, 4) + le(18 + names.size(), 4) + le(interfaces.size, 4) + le(1, 4) + le(0x409, 2) + names.toByteArray()
    }

    companion object {
        private const val DESCRIPTORS_V2 = 3
        private const val STRINGS = 2
        private const val ALL_SPEEDS = 7
        private const val FULL_PACKET = 64
        private const val HIGH_PACKET = 512
        private const val SUPER_PACKET = 1024
        const val SMALLEST_PACKET = FULL_PACKET
        const val LARGEST_PACKET = SUPER_PACKET
        private const val INTERRUPT_PACKET = 64

        private fun le(value: Int, bytes: Int) = ByteArray(bytes) { (value ushr (8 * it)).toByte() }

        fun of(kind: DeviceKind, panel: ScreenSize? = null): PipeDevice? = when (kind) {
            DeviceKind.PRINTER -> PRINTER
            DeviceKind.SMART_CARD -> CARD_READER
            DeviceKind.SENSORS -> SENSORS
            DeviceKind.DISPLAY -> display(panel ?: ScreenSize(1920, 1080, 60))
            else -> null
        }

        /** Where a message to the app usually has the number of a pipe: this one is about the device as a whole. */
        const val ORDER: Byte = 0x7F

        /** Among the newest reports: whether the last order made no sense. */
        const val REFUSED = 0x100

        private const val GET_ID = 0
        private const val GET_STATUS = 1
        private const val RESET = 2

        /**
         * A printer that speaks the internet printing protocol over the cable, which computers know
         * without a driver. Each interface is a connection of its own; the standard asks for two or more.
         */
        val PRINTER = PipeDevice(
            List(2) { Interface(7, 1, 4, "PlugAs Printer", listOf(Endpoint(toComputer = false), Endpoint(toComputer = true))) },
            stream = true,
        ) { ask, _ ->
            when (ask.request) {
                GET_ID -> PRINTER_ID.toByteArray(Charsets.US_ASCII).let { le(it.size + 2, 2).reversedArray() + it }
                // Paper is there, it is switched on, and nothing is wrong.
                GET_STATUS -> byteArrayOf(0x18)
                RESET -> ByteArray(0)
                else -> null
            }
        }

        /** A reader for chip cards, of the class that every computer knows. */
        val CARD_READER = PipeDevice(
            listOf(Interface(0x0B, 0, 0, "PlugAs Card Reader", listOf(Endpoint(toComputer = false), Endpoint(toComputer = true)), extra = CardReader.DESCRIPTOR)),
            stream = false,
        ) { ask, _ ->
            // Only "stop what you are doing", and by then it is done.
            if (ask.request == 1 && !ask.toComputer) ByteArray(0) else null
        }

        val SENSORS = PipeDevice(
            listOf(Interface(3, 0, 0, "PlugAs Sensors", listOf(Endpoint(toComputer = true, interrupt = true)), extra = Senses.DESCRIPTOR)),
            stream = false,
        ) { ask, last -> Senses.answer(ask, last) }

        /** A screen, for a phone that is held like [panel]. */
        private fun display(panel: ScreenSize): PipeDevice {
            val sizes = Gud.sizes(maxOf(panel.width, panel.height), minOf(panel.width, panel.height), panel.upright)
            return PipeDevice(
                listOf(Interface(0xFF, 0, 0, "PlugAs Screen", listOf(Endpoint(toComputer = false)))),
                stream = false,
                answer = { ask, last -> Gud.answer(ask, sizes, last[REFUSED]?.get(0)?.toInt() == 1) },
                following = Gud::following,
            )
        }

        const val PRINTER_ID = "MFG:PlugAs;MDL:PDF Printer;CMD:PDF,PWGRaster,URF,JPEG;CLS:PRINTER;DES:PlugAs PDF Printer;"
    }
}

/** One mounted FunctionFS. The kernel takes the device away as soon as the control file is closed. */
class PipeFiles private constructor(val dir: File, val device: PipeDevice, private val exec: Exec) {
    lateinit var control: FileChannel
        private set

    fun open(endpoint: Int): FileChannel = FileChannel.open(
        File(dir, "ep${endpoint + 1}").toPath(),
        if (device.endpoints[endpoint].toComputer) StandardOpenOption.WRITE else StandardOpenOption.READ,
    )

    /** The file on which the kernel tells what happens to the device. Never read it without being told that there is news: see `native/plugwait.c`. */
    val news: File get() = File(dir, "ep0")

    private fun describe() {
        control = FileChannel.open(news.toPath(), StandardOpenOption.READ, StandardOpenOption.WRITE)
        for (part in listOf(device.descriptors(), device.strings())) {
            if (control.write(ByteBuffer.wrap(part)) != part.size) throw IOException("${dir.path}: taken only in part")
        }
    }

    /** After every file is closed. */
    fun remove() {
        if (::control.isInitialized) runCatching { control.close() }
        clear(dir, exec)
    }

    companion object {
        private fun place(paths: Paths, kind: DeviceKind) = File(paths.dev, "plugas-${kind.name.lowercase()}")

        /** Call this once the function is there, and before the gadget is connected. */
        fun mount(paths: Paths, kind: DeviceKind, device: PipeDevice, name: String, exec: Exec): PipeFiles {
            val dir = place(paths, kind)
            clear(dir, exec)
            GadgetFs.mkdir(dir)
            exec(listOf("mount", "-t", "functionfs", name, dir.path))
            val files = PipeFiles(dir, device, exec)
            try {
                files.describe()
            } catch (e: IOException) {
                files.remove()
                throw e
            }
            return files
        }

        /** What a helper left behind that was killed. */
        fun clear(paths: Paths, exec: Exec) {
            for (kind in DeviceKind.pluggable) if (PipeDevice.of(kind) != null) clear(place(paths, kind), exec)
        }

        private fun clear(dir: File, exec: Exec) {
            if (!dir.exists()) return
            // It is in memory only, so nothing of it is left after a restart in any case.
            for (attempt in 0 until 10) {
                if (dir.delete()) return
                runCatching { exec(listOf("umount", dir.path)) }
                if (dir.delete()) return
                // Whoever had it open was killed a moment ago and is still on the way out.
                try {
                    Thread.sleep(200)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }

        /** What the kernel tells about the device as a whole. */
        const val EVENT_BYTES = 12
        const val EVENT_ENABLE = 2
        const val EVENT_DISABLE = 3
        const val EVENT_SETUP = 4

        fun type(event: ByteArray) = event[8].toInt()

        fun setup(event: ByteArray): PipeDevice.Setup = ByteBuffer.wrap(event).order(ByteOrder.LITTLE_ENDIAN).run {
            fun word(at: Int) = getShort(at).toInt() and 0xFFFF
            PipeDevice.Setup(get(0).toInt() and 0xFF, get(1).toInt() and 0xFF, word(2), word(4), word(6))
        }
    }
}
