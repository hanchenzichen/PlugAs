// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.content.Context
import android.os.Process
import app.plugas.core.CheckReport
import app.plugas.core.Delay
import app.plugas.core.DeviceKind
import app.plugas.core.HelperClient
import app.plugas.core.HelperMain
import app.plugas.core.ImageFile
import app.plugas.core.PlugException
import app.plugas.core.PlugRequest
import app.plugas.core.ScanReport
import java.io.File

/** How the phone reaches the other end. */
enum class Way { USB, BLUETOOTH, DIRECT, NFC }

/** What is known about the other end. */
enum class LinkState { WAITING, NEGOTIATING, CONNECTED, SLEEPING, UNKNOWN }

/**
 * One way to pass for another device. The screens know nothing of it, so that the same keyboard works
 * over every way. All calls wait for an answer and belong on a background thread, except [send].
 */
interface Link {
    fun plug(request: PlugRequest)

    fun unplug()

    /** Returns at once. The bytes are the ones a USB device of this kind sends. */
    fun send(kind: DeviceKind, data: ByteArray)

    /** Times the way there and back. Needs a keyboard in use. */
    fun measure(presses: Int): Delay

    /** Called on any thread. */
    interface Events {
        fun onState(way: Way, state: LinkState)
        fun onData(kind: DeviceKind, data: ByteArray)

        /** The other end stopped listening, so waiting input was dropped. */
        fun onStalled()

        /** The trial time ran out. The phone is back to normal unless [error] says otherwise. */
        fun onTrialOver(error: PlugException?)

        /** The device was unplugged, and nobody asked for it. */
        fun onEnded(why: PlugException)
        fun onLog(line: String)

        /** The link ended by itself, and nothing is plugged in through it any more. */
        fun onClosed(way: Way)
    }
}

/** The cable: everything goes through the root helper, which starts when it is needed first. */
class UsbLink(private val app: Context, private val events: Link.Events, private val onRoot: (Root, String) -> Unit) :
    Link, HelperClient.Listener {
    @Volatile private var client: HelperClient? = null

    /** Looks only, unless the user has [agreed] that a USB device is made for a try. */
    fun scan(agreed: Boolean): ScanReport = connected().scan(agreed)

    /** What Android's Bluetooth wrote about refusing us. Null without root, which is not asked for just for this. */
    fun whyBluetooth(): String? = client?.whyBluetooth()

    fun images(): List<ImageFile> = connected().images()

    fun createImage(name: String, size: Long): ImageFile = connected().createImage(name, size)

    /** Tries plugging in and going back once, by itself. */
    fun check(kind: DeviceKind): CheckReport = connected().check(kind)

    /** Clears everything of ours away and reconnects the phone's own USB. */
    fun recover() = connected().recover()

    fun forgetCrashes() = connected().forgetCrashes()

    override fun plug(request: PlugRequest) = connected().plug(request)

    /** Without a helper there is nothing left to unplug: it gave USB back when it ended. */
    override fun unplug() {
        client?.unplug()
    }

    /** Ends the trial: the device stays until it is unplugged. */
    fun keep() {
        client?.keep()
    }

    override fun send(kind: DeviceKind, data: ByteArray) {
        client?.send(kind, data)
    }

    // For the second screen, which needs root for its first and its last step only.

    /** Gets what comes over the wire, on the thread that reads from the helper. */
    @Volatile private var onScreen: ScreenEnd? = null

    interface ScreenEnd {
        fun heard(data: ByteArray)

        /** The helper ended, and the wire with it. */
        fun helperGone()
    }

    fun openScreen(network: String, end: ScreenEnd) {
        val c = connected()
        onScreen = end
        c.openScreen(network)
    }

    fun joinScreen(network: String, address: String, port: Int) = connected().joinScreen(network, address, port)

    fun touchScreen(port: Int, farewell: ByteArray) = connected().touchScreen(port, farewell)

    fun leaveScreen() {
        client?.leaveScreen()
    }

    /** The phone's Wi-Fi is as before. Without a helper it is already, or its own end saw to it. */
    fun closeScreen() {
        val open = onScreen != null
        onScreen = null
        if (open) client?.closeScreen()
    }

    override fun measure(presses: Int): Delay = connected().measure(presses)

    /** Shows the root manager's question the first time. */
    private fun connected(): HelperClient {
        client?.let { return it }
        onRoot(Root.ASKING, "")
        try {
            val state = File(app.filesDir, "root").apply { mkdirs() }
            // Work profiles and second users have shared storage of their own.
            val user = Process.myUid() / 100000
            val command = HelperMain.command(app.applicationInfo.sourceDir, state.path, "/data/media/$user", app.applicationInfo.nativeLibraryDir.orEmpty())
            val process = ProcessBuilder("su", "-c", command).start()
            val fresh = HelperClient(process, this)
            fresh.connect(60)
            client = fresh
            onRoot(Root.GRANTED, "")
            return fresh
        } catch (e: Exception) {
            onRoot(Root.REFUSED, e.message.orEmpty())
            throw e
        }
    }

    // From the helper, on its own threads.

    override fun onState(state: String) = events.onState(Way.USB, when (state) {
        "configured" -> LinkState.CONNECTED
        "suspended" -> LinkState.SLEEPING
        "unknown" -> LinkState.UNKNOWN
        "not attached", "none", "" -> LinkState.WAITING
        else -> LinkState.NEGOTIATING
    })

    override fun onData(kind: DeviceKind, data: ByteArray) {
        if (kind == DeviceKind.SCREEN) onScreen?.heard(data) else events.onData(kind, data)
    }

    override fun onStalled(kind: DeviceKind) = events.onStalled()

    override fun onTrialOver(error: PlugException?) = events.onTrialOver(error)

    override fun onEnded(why: PlugException) = events.onEnded(why)

    override fun onLog(line: String) = events.onLog(line)

    /** Ends the helper while there is nothing for it to do. The next call starts another one. */
    fun rest() {
        val c = client ?: return
        client = null
        c.retire()
    }

    override fun onClosed() {
        client = null
        onScreen?.helperGone()
        events.onClosed(Way.USB)
    }
}
