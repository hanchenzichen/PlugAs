// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** The app's end of the pipe to the root helper. Calls block, so use them off the main thread. */
class HelperClient(private val process: Process, private val listener: Listener) {
    interface Listener {
        /** State of the USB port as the kernel names it, for example "configured". */
        fun onState(state: String)
        fun onData(kind: DeviceKind, data: ByteArray)
        /** The computer stopped reading, so waiting input was dropped. */
        fun onStalled(kind: DeviceKind)
        fun onLog(line: String)
        /** The trial time ran out. The phone is back to normal unless [error] says otherwise. */
        fun onTrialOver(error: PlugException?)
        /** The helper unplugged by itself. After [PlugError.RESTORE_INCOMPLETE] the device is still there. */
        fun onEnded(why: PlugException)
        /** The helper ended. By then it, or its watchdog, has given the USB port back. */
        fun onClosed()
    }

    private val output = DataOutputStream(process.outputStream.buffered())
    private val waiting = ConcurrentHashMap<Int, CompletableFuture<ByteArray>>()
    private val nextId = AtomicInteger(1)
    @Volatile private var closed = false
    @Volatile private var retired = false

    /** Waits for the helper's greeting. A root prompt may be on screen, so allow a generous [seconds]. */
    fun connect(seconds: Long) {
        val greeted = CompletableFuture<Unit>()
        thread(name = "helper-errors", isDaemon = true) {
            try {
                process.errorStream.bufferedReader().forEachLine { listener.onLog(it) }
            } catch (_: IOException) {
            }
        }
        thread(name = "helper-input", isDaemon = true) {
            try {
                val input = process.inputStream.buffered()
                awaitGreeting(input)
                greeted.complete(Unit)
                receive(DataInputStream(input))
            } catch (e: IOException) {
                greeted.completeExceptionally(e)
            } finally {
                closed = true
                for (w in waiting.values) w.completeExceptionally(IOException("helper ended"))
                waiting.clear()
                if (!retired) listener.onClosed()
            }
        }
        try {
            greeted.get(seconds, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            close()
            throw IOException("no root helper: ${e.cause?.message}", e)
        } catch (e: TimeoutException) {
            close()
            process.destroy()
            throw IOException("root helper did not answer", e)
        }
    }

    /** Looks only, unless the user has [agreed] that a USB device is made for a try. */
    fun scan(agreed: Boolean = false): ScanReport = Wire.decodeScan(call(Wire.SCAN, Wire.body { writeBoolean(agreed) }, 60))

    /** What Android's Bluetooth itself wrote about refusing us. */
    fun whyBluetooth(): String = Wire.decodeText(call(Wire.WHY_BLUETOOTH, ByteArray(0), 20))

    fun plug(request: PlugRequest) {
        call(Wire.PLUG, Wire.encode(request), 60)
    }

    fun unplug() {
        call(Wire.UNPLUG, ByteArray(0), 60)
    }

    /** Ends the trial: the device stays until it is unplugged. */
    fun keep() {
        call(Wire.KEEP, ByteArray(0), 60)
    }

    fun check(kind: DeviceKind): CheckReport = Wire.decodeCheck(call(Wire.CHECK, Wire.text(kind.name), 120))

    /** Presses Caps Lock an even number of times, so it ends as it was. Needs a plugged-in keyboard. */
    fun measure(presses: Int): Delay = Wire.decodeDelay(call(Wire.MEASURE, Wire.body { writeInt(presses) }, 60))

    fun recover() {
        call(Wire.RECOVER, ByteArray(0), 60)
    }

    fun forgetCrashes() {
        call(Wire.FORGET, ByteArray(0), 60)
    }

    fun images(): List<ImageFile> = Wire.decodeImages(call(Wire.LIST_IMAGES, ByteArray(0), 60))

    fun createImage(name: String, size: Long): ImageFile = Wire.decodeImages(
        call(Wire.CREATE_IMAGE, Wire.body { writeUTF(name); writeLong(size) }, 600)
    ).single()

    /** The phone's Wi-Fi offers a screen from now on. [network] is the name of our own Wi-Fi Direct network. */
    fun openScreen(network: String) {
        call(Wire.SCREEN_OPEN, Wire.text(network), 60)
    }

    /** Lets one computer in. What it sends comes to [Listener.onData], and nothing at all once it is gone. */
    fun joinScreen(network: String, address: String, port: Int) {
        call(Wire.SCREEN_JOIN, Wire.body { writeUTF(network); writeUTF(address); writeInt(port) }, 60)
    }

    /**
     * Opens a way back to the computer that is showing its picture. From then on what is sent as
     * [DeviceKind.TOUCHSCREEN] goes there, and [farewell] when it ends, whatever the reason.
     */
    fun touchScreen(port: Int, farewell: ByteArray) {
        call(Wire.SCREEN_TOUCH, Wire.body { writeInt(port); writeShort(farewell.size); write(farewell) }, 60)
    }

    fun leaveScreen() {
        call(Wire.SCREEN_LEAVE, ByteArray(0), 60)
    }

    fun closeScreen() {
        call(Wire.SCREEN_CLOSE, ByteArray(0), 60)
    }

    /** Fire and forget: key presses must not wait for an answer. */
    fun send(kind: DeviceKind, data: ByteArray) {
        if (closed) return
        try {
            Wire.write(output, Wire.SEND, 0, Wire.encodeData(kind, data))
        } catch (_: IOException) {
            // The input thread reports the end of the helper.
        }
    }

    /** Ends the helper, which first gives the USB port back. */
    fun close() {
        try {
            process.outputStream.close()
        } catch (_: IOException) {
        }
    }

    /** The same while there is nothing for it to do, so that its end is no news. */
    fun retire() {
        retired = true
        close()
    }

    private fun call(type: Int, body: ByteArray, seconds: Long): ByteArray {
        val id = nextId.getAndIncrement()
        val future = CompletableFuture<ByteArray>()
        waiting[id] = future
        if (closed) {
            waiting.remove(id)
            throw IOException("helper ended")
        }
        try {
            Wire.write(output, type, id, body)
            return future.get(seconds, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } catch (e: TimeoutException) {
            throw IOException("no answer to request $type", e)
        } finally {
            waiting.remove(id)
        }
    }

    private fun receive(input: DataInputStream) {
        while (true) {
            val frame = Wire.read(input)
            when (frame.type) {
                Wire.OK -> waiting[frame.id]?.complete(frame.body)
                Wire.ERROR -> waiting[frame.id]?.completeExceptionally(Wire.decodeError(frame.body))
                Wire.EVENT_STATE -> listener.onState(Wire.decodeText(frame.body))
                Wire.EVENT_DATA -> Wire.decodeData(frame.body).let { listener.onData(it.first, it.second) }
                Wire.EVENT_STALLED -> listener.onStalled(DeviceKind.valueOf(Wire.decodeText(frame.body)))
                Wire.EVENT_TRIAL_OVER ->
                    listener.onTrialOver(if (frame.body.isEmpty()) null else Wire.decodeError(frame.body))
                Wire.EVENT_ENDED -> listener.onEnded(Wire.decodeError(frame.body))
                Wire.EVENT_LOG -> listener.onLog(Wire.decodeText(frame.body))
            }
        }
    }

    /** A root manager may print a notice of its own first, so everything before the greeting is skipped. */
    private fun awaitGreeting(input: InputStream) {
        val window = StringBuilder()
        while (window.length < 65536) {
            val c = input.read()
            if (c < 0) throw IOException(window.toString().trim().takeLast(300).ifEmpty { "root was refused" })
            window.append(c.toChar())
            if (window.endsWith(Wire.MAGIC)) return
        }
        throw IOException("unexpected output")
    }
}
