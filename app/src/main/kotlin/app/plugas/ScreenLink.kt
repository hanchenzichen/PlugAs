// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.WindowManager
import app.plugas.core.Delay
import app.plugas.core.DeviceKind
import app.plugas.core.PlugError
import app.plugas.core.PlugException
import app.plugas.core.PlugRequest
import app.plugas.core.screen.Edid
import app.plugas.core.screen.ScreenSize
import app.plugas.core.screen.TouchBack
import app.plugas.core.screen.TouchWay
import app.plugas.core.screen.ScreenSession
import app.plugas.ui.SinceApi
import java.security.SecureRandom
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/** A computer that wants to put its picture on this phone, and how to reach it. */
class ScreenGuest(val name: String, val network: String, val address: String, val port: Int, /** Tells it from others; never shown or logged. */ val id: String = "")

/**
 * The phone as a second screen, over Wi-Fi Direct: the phone opens a small network of its own, without the
 * internet and without the Wi-Fi at home. A computer comes in after Android's own question on this phone,
 * and is only listened to after ours. Then the root helper opens the wire, see `ScreenHost`.
 *
 * Worked on one real phone (Android 13) with a Windows computer.
 */
@SinceApi(33)
@SuppressLint("MissingPermission") // The activity asks first, and a refusal is caught in [asking].
class ScreenLink(private val app: Context, private val usb: UsbLink, private val events: Events) : Link, UsbLink.ScreenEnd {
    interface Events : Link.Events {
        /** Null once nobody waits at the door any more. */
        fun onGuest(guest: ScreenGuest?)

        /** The computer that was let in is gone. [again] has to be called before the next one can come. */
        fun onGone(why: String)

        /** The computer takes fingers now, or no more. */
        fun onTouch()
    }

    val player = ScreenPlayer { events.onLog("screen: $it") }
    private val manager: WifiP2pManager? = app.getSystemService(WifiP2pManager::class.java)

    /** Android's answers come here, and nothing in here waits for one. */
    private val lane = HandlerThread("direct").apply { start() }
    private val handler = Handler(lane.looper)
    @Volatile private var channel: WifiP2pManager.Channel? = null

    /** Set between plugging in and out. */
    @Volatile private var active = false

    /** The phone has opened its network, or waits to be found, so whoever turns up now is meant for us. */
    @Volatile private var waiting = false
    @Volatile private var guest: ScreenGuest? = null
    @Volatile private var session: ScreenSession? = null

    /** Waits to be found instead of having a network ready. Some computers find only one of the two. */
    @Volatile var searchable = false
        private set

    /** The user holds the phone upright, so the next computer is told that this screen stands upright. */
    @Volatile var upright = false

    /** The user wants to touch the computer's picture. Said to the next computer, because it only asks once. */
    @Volatile var wantsTouch = false

    /** Takes the fingers, once the computer has opened a way for them. For the main thread only. */
    @Volatile var touch: TouchBack? = null
        private set

    /** What the computer said about fingers last. */
    @Volatile private var touchWay: TouchWay? = null

    /** The name under which the computer lists this phone. */
    @Volatile var phoneName = ""
        private set

    override fun plug(request: PlugRequest) {
        val manager = manager ?: throw PlugException(PlugError.WIFI_FAILED, "no Wi-Fi Direct")
        if (app.getSystemService(WifiManager::class.java)?.isWifiEnabled != true) throw PlugException(PlugError.WIFI_OFF, "")
        try {
            channel = manager.initialize(app, lane.looper) { lost("Wi-Fi Direct ended") } ?: throw PlugException(PlugError.WIFI_FAILED, "no channel")
            // Ours may be left from a time when the app was ended. That of another app is not touched.
            if (group()?.networkName == NETWORK) act { manager.removeGroup(channel!!, it) }
            if (group() != null) throw PlugException(PlugError.WIFI_BUSY, "a network is in use")
            active = true
            app.registerReceiver(receiver, IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION).apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            }, null, handler)
            val name = CompletableFuture<String>()
            asking { manager.requestDeviceInfo(channel!!) { name.complete(it?.deviceName.orEmpty()) } }
            phoneName = within(name, "")
            usb.openScreen(NETWORK, this)
            openDoor()
            if (!active) throw PlugException(PlugError.SCREEN_LOST, "while opening")
        } catch (e: Exception) {
            close()
            throw if (e is SecurityException) PlugException(PlugError.WIFI_DENIED, e.message.orEmpty(), e) else e
        }
    }

    /** Opens the door for the next computer, with a new key each time, so that none comes back unasked. */
    private fun openDoor() {
        val manager = manager ?: return
        waiting = true
        val refused = if (searchable) act { manager.startListening(channel!!, it) } else act { manager.createGroup(channel!!, fresh(), it) }
        if (refused != null) throw PlugException(PlugError.WIFI_FAILED, "$refused, " + if (searchable) "listening" else "network")
        look()
    }

    private fun fresh(): WifiP2pConfig {
        val random = SecureRandom()
        val key = String(CharArray(KEY_LENGTH) { LETTERS[random.nextInt(LETTERS.length)] })
        return WifiP2pConfig.Builder().setNetworkName(NETWORK).setPassphrase(key).enablePersistentMode(false).build()
    }

    /** Ends what is going on and waits for a computer anew. */
    fun again(otherWay: Boolean = false) {
        if (!active) return
        drop()
        clear()
        if (otherWay) searchable = !searchable
        try {
            openDoor()
        } catch (e: PlugException) {
            lost("${e.code} ${e.detail}")
        }
    }

    /** The user agrees to the one at the door, or not. */
    fun answer(yes: Boolean) {
        val who = guest ?: return
        // A question that is no longer about anyone, or about somebody else by now, is not a yes.
        if (!yes || group()?.let { g -> g.owner?.deviceAddress == who.id || g.clientList.any { it.deviceAddress == who.id } } != true) return again()
        guest = null
        events.onGuest(null)
        events.onState(Way.DIRECT, LinkState.NEGOTIATING)
        player.start()
        touch = null
        touchWay = null
        val phone = app.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
        // Only for an upright one is anything said that no computer has been seen to accept yet.
        val wanted = if (!upright) emptyList() else Edid.upright(maxOf(phone.width(), phone.height()), minOf(phone.width(), phone.height())).filter { player.can(it) }
        events.onLog("screen: offers up to ${player.best}, upright $wanted")
        val fresh = ScreenSession(phoneName.ifEmpty { "PlugAs" }, player.best, wanted, wantsTouch, { usb.send(DeviceKind.SCREEN, it) }, SessionEvents())
        session = fresh
        try {
            usb.joinScreen(who.network, who.address, who.port)
        } catch (e: Exception) {
            drop()
            throw e
        }
    }

    private inner class SessionEvents : ScreenSession.Events {
        override fun onPlaying() = events.onState(Way.DIRECT, LinkState.CONNECTED)

        override fun onMode(size: ScreenSize?) {
            events.onLog("screen: the computer picked $size")
            player.mode = size
        }

        override fun onTouch(way: TouchWay?) {
            if (way == touchWay) return
            touchWay = way
            if (touch != null) {
                touch = null
                events.onTouch()
            }
            events.onLog("screen: touch $way")
            if (way == null) return
            val from = session
            // The computer waits for an answer here, and this may take a moment.
            thread(name = "screen-touch", isDaemon = true) {
                try {
                    usb.touchScreen(way.port, TouchBack.farewell(way.kind))
                    val back = TouchBack(way.kind, player.mode ?: player.best.size) { usb.send(DeviceKind.TOUCHSCREEN, it) }
                    back.begin(SystemClock.uptimeMillis())
                    if (session !== from || touchWay != way) return@thread
                    touch = back
                    events.onLog("screen: touch is ready")
                    events.onTouch()
                } catch (e: Exception) {
                    // The picture goes on without it.
                    events.onLog("screen: no touch, $e")
                }
            }
        }

        override fun onPicture(data: ByteArray, micros: Long, key: Boolean) {
            if (player.picture(data, micros, key)) return
            if (player.broken) session?.cut() else session?.freshPicture()
        }

        override fun onSound(data: ByteArray, micros: Long) = player.sound(data)

        override fun onEnd(why: String) {
            player.stop()
            // Ended from here, so everyone knows.
            if (session == null) return
            events.onLog("screen: $why, ${session?.lost} packets lost")
            events.onGone(why)
        }
    }

    override fun heard(data: ByteArray) {
        val s = session ?: return
        if (data.isEmpty()) s.cut() else s.heard(data)
    }

    override fun helperGone() {
        if (active) lost("helper ended")
    }

    /** Lets go of the computer that is connected. */
    private fun drop() {
        val s = session
        session = null
        touch = null
        s?.leave()
        if (s != null) usb.leaveScreen()
        player.stop()
    }

    /** Removes our own network, and whoever is in it. */
    private fun clear() {
        waiting = false
        if (guest != null) events.onGuest(null)
        guest = null
        val manager = manager ?: return
        val c = channel ?: return
        if (searchable) act { manager.stopListening(c, it) }
        if (group() != null) act { manager.removeGroup(c, it) }
    }

    override fun unplug() {
        active = false
        try {
            drop()
            clear()
        } finally {
            close()
        }
    }

    private fun close() {
        active = false
        waiting = false
        session = null
        guest = null
        try {
            app.unregisterReceiver(receiver)
        } catch (_: IllegalArgumentException) {
            // Was not registered yet.
        }
        channel?.let {
            if (group()?.networkName == NETWORK) act { l -> manager?.removeGroup(it, l) }
            channel = null
            it.close()
        }
        player.stop()
        usb.closeScreen()
    }

    private fun lost(why: String) {
        if (!active) return
        active = false
        events.onLog("screen: $why")
        events.onClosed(Way.DIRECT)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!active) return
            if (intent.action != WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION) return look()
            // The news may be from before this was opened, so it is asked for once more.
            asking { channel?.let { c -> manager?.requestP2pState(c) { if (it == WifiP2pManager.WIFI_P2P_STATE_DISABLED && waiting) lost("Wi-Fi was turned off") } } }
        }
    }

    /** Who is in the network now? One computer at a time: while one is connected nobody else is noticed. */
    private fun look() {
        val c = channel ?: return
        val manager = manager ?: return
        asking {
            manager.requestConnectionInfo(c) { info ->
                asking { manager.requestGroupInfo(c) { group -> if (channel === c) found(info, group) } }
            }
        }
    }

    private fun found(info: WifiP2pInfo?, group: WifiP2pGroup?) {
        if (!waiting || !active) return
        val known = guest?.id
        // The one that the question on the screen is about, as long as it is there.
        val other = group?.let { if (it.isGroupOwner) it.clientList.firstOrNull { c -> c.deviceAddress == known } ?: it.clientList.firstOrNull() else it.owner }
        if (session != null) {
            // Gone without a word, out of reach for example. The computer notices nothing, so this ends it.
            if (other == null) session?.cut()
            return
        }
        val network = group?.`interface`
        if (group == null || other == null || network == null) {
            if (guest != null) {
                guest = null
                events.onGuest(null)
            }
            return
        }
        if (known != null && known == other.deviceAddress) return
        val address = when {
            !group.isGroupOwner -> info?.groupOwnerAddress?.hostAddress.orEmpty()
            Build.VERSION.SDK_INT >= 35 -> addressOf(other)
            else -> ""
        }
        val port = other.wfdInfo?.takeIf { it.isEnabled }?.controlPort?.takeIf { it in 1..65535 } ?: PORT
        val fresh = ScreenGuest(clean(other.deviceName), network, address, port, other.deviceAddress.orEmpty())
        guest = fresh
        events.onGuest(fresh)
    }

    @SinceApi(35)
    private fun addressOf(d: android.net.wifi.p2p.WifiP2pDevice) = d.ipAddress?.hostAddress.orEmpty()

    /** The computer chose this name itself, so it may hold anything. */
    private fun clean(name: String?) = name.orEmpty().filter { !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt() }.trim().take(NAME_LENGTH)

    /** Asks Android for something and waits. Null if it worked, or why not. Never on [lane]. */
    private fun act(what: (WifiP2pManager.ActionListener) -> Unit): String? {
        repeat(TRIES) { attempt ->
            val answer = CompletableFuture<String>()
            try {
                what(object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        answer.complete("")
                    }

                    override fun onFailure(reason: Int) {
                        answer.complete("reason $reason")
                    }
                })
            } catch (e: SecurityException) {
                return "not allowed: ${e.message}"
            }
            val said = within(answer, "no answer")
            if (said != "reason ${WifiP2pManager.BUSY}" || attempt == TRIES - 1) return said.ifEmpty { null }
            Thread.sleep(500)
        }
        return null
    }

    private fun group(): WifiP2pGroup? {
        val c = channel ?: return null
        val answer = CompletableFuture<WifiP2pGroup?>()
        asking { manager?.requestGroupInfo(c) { answer.complete(it) } }
        return within(answer, null)
    }

    private fun <T> within(answer: CompletableFuture<T>, otherwise: T): T = try {
        answer.get(ANSWER_SECONDS, TimeUnit.SECONDS)
    } catch (_: TimeoutException) {
        otherwise
    }

    /** The permission can be taken away at any moment. */
    private inline fun asking(block: () -> Unit) = try {
        block()
    } catch (e: SecurityException) {
        events.onLog("screen: ${e.message}")
        Unit
    }

    override fun send(kind: DeviceKind, data: ByteArray) = Unit

    override fun measure(presses: Int): Delay = throw PlugException(PlugError.BAD_REQUEST, "nothing to measure")

    companion object {
        /** What this phone needs to be a screen, apart from root. */
        fun possible(app: Context) = Build.VERSION.SDK_INT >= 33 && app.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)

        /** Wi-Fi Direct wants names that start like this. It says nothing about the phone or its owner. */
        private const val NETWORK = "DIRECT-PA-PlugAs"
        private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
        private const val KEY_LENGTH = 24
        private const val NAME_LENGTH = 40

        /** Where a computer waits for the screen unless it says otherwise. */
        private const val PORT = 7236
        private const val ANSWER_SECONDS = 5L
        private const val TRIES = 4
    }
}
