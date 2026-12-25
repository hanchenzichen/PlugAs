// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.WifiP2pWfdInfo
import android.os.Handler
import android.os.Looper
import app.plugas.core.screen.ScreenHost
import app.plugas.ui.SinceApi
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * A process of its own, started by the root helper: tells Android's Wi-Fi that this phone is a wireless
 * screen, which no ordinary app may do. It holds no wire, reads nothing from outside, and puts
 * everything back when its input ends, so also when the helper or the app is gone.
 *
 * Needs a real phone: neither Android's Wi-Fi nor app_process exists where this was written.
 */
@SinceApi(33)
@SuppressLint("MissingPermission", "PrivateApi")
object WfdGate {
    private lateinit var manager: WifiP2pManager
    private lateinit var channel: WifiP2pManager.Channel
    private lateinit var handler: Handler
    private lateinit var network: String
    private var before: WifiP2pWfdInfo? = null
    private var changed = false
    private var leaving = false

    /** Another one while this is being tried without a phone. */
    private var exit: (Int) -> Unit = { exitProcess(it) }

    @JvmStatic
    fun main(args: Array<String>) {
        network = args[1]
        try {
            @Suppress("DEPRECATION")
            Looper.prepareMainLooper()
            handler = Handler(Looper.getMainLooper())
            thread(name = "until-the-end", isDaemon = true) {
                try {
                    while (System.`in`.read() >= 0) Unit
                } catch (_: IOException) {
                }
                handler.post { leave() }
            }
            begin(contextFor(args[0]))
        } catch (e: Throwable) {
            // Whatever a phone maker changed in here, the helper has to hear of it.
            fail(generateSequence(e) { it.cause }.take(4).joinToString(" < "))
        }
        Looper.loop()
    }

    private fun contextFor(who: String): Context {
        val main = Class.forName("android.app.ActivityThread")
        val system = main.getMethod("getSystemContext").invoke(main.getMethod("systemMain").invoke(null)) as Context
        return if (who == "shell") system.createPackageContext("com.android.shell", 0) else system
    }

    private fun begin(context: Context) {
        manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager ?: return fail("no Wi-Fi Direct")
        channel = manager.initialize(context, Looper.getMainLooper()) { if (!leaving) fail("Wi-Fi Direct ended") } ?: return fail("no channel")
        handler.postDelayed({ if (!changed) fail("no answer") }, PATIENCE_MS)
        try {
            manager.requestDeviceInfo(channel) { device ->
                // Left over from a time when putting it back failed.
                before = device?.wfdInfo?.takeUnless { isOurs(it) }
                say("before: ${if (device == null) "unknown" else before?.let { "type ${it.deviceType}, on ${it.isEnabled}" } ?: "none"}")
                offer(TRIES)
            }
        } catch (e: SecurityException) {
            say("before: ${e.message}")
            offer(TRIES)
        }
    }

    private fun ours() = WifiP2pWfdInfo().apply {
        isEnabled = true
        deviceType = WifiP2pWfdInfo.DEVICE_TYPE_PRIMARY_SINK
        isSessionAvailable = true
        controlPort = PORT
        maxThroughput = MEGABITS
    }

    private fun isOurs(i: WifiP2pWfdInfo) = i.isEnabled && i.deviceType == WifiP2pWfdInfo.DEVICE_TYPE_PRIMARY_SINK && i.maxThroughput == MEGABITS

    /** Wi-Fi Direct may still be starting, so a refusal is not the last word. */
    private fun offer(tries: Int): Unit = set(ours()) { reason ->
        when {
            leaving -> Unit
            reason == null -> {
                changed = true
                say(ScreenHost.READY)
            }
            tries > 1 -> handler.postDelayed({ offer(tries - 1) }, 500)
            else -> fail("refused, reason $reason")
        }
    }

    /** Not for apps, so Android's own tools don't list it. Null means that it worked. */
    private fun set(info: WifiP2pWfdInfo, done: (Int?) -> Unit) {
        val listener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() = done(null)
            override fun onFailure(reason: Int) = done(reason)
        }
        try {
            WifiP2pManager::class.java.getMethod("setWfdInfo", WifiP2pManager.Channel::class.java, WifiP2pWfdInfo::class.java, WifiP2pManager.ActionListener::class.java)
                .invoke(manager, channel, info, listener)
        } catch (e: ReflectiveOperationException) {
            fail("${e.cause ?: e}")
        }
    }

    private fun leave() {
        if (leaving) return
        leaving = true
        handler.postDelayed({ exit(0) }, LEAVE_MS)
        if (!::channel.isInitialized) return exit(0)
        set(before ?: usual()) { reason ->
            if (reason != null) say("put back: refused, reason $reason")
            removeNetwork()
        }
    }

    /** What Android itself sets when it starts: it can send its picture away, if that is switched on. */
    private fun usual() = WifiP2pWfdInfo().apply {
        val on = try {
            val p = ProcessBuilder("/system/bin/settings", "get", "global", "wifi_display_on").start()
            p.inputStream.bufferedReader().readText().trim() == "1"
        } catch (_: IOException) {
            false
        }
        if (on) {
            isEnabled = true
            deviceType = WifiP2pWfdInfo.DEVICE_TYPE_WFD_SOURCE
            isSessionAvailable = true
            controlPort = PORT
            maxThroughput = MEGABITS
        }
    }

    /** The app does this itself, unless it was ended. Networks of others stay. */
    private fun removeNetwork() = try {
        manager.requestGroupInfo(channel) { group ->
            if (group?.networkName != network) exit(0) else manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = exit(0)
                override fun onFailure(reason: Int) = exit(0)
            })
        }
    } catch (_: SecurityException) {
        exit(0)
    }

    private fun fail(why: String) {
        say(why)
        exit(1)
    }

    private fun say(line: String) {
        println(line)
        System.out.flush()
    }

    private const val PORT = 7236
    private const val MEGABITS = 50
    private const val TRIES = 8
    private const val PATIENCE_MS = 9000L
    private const val LEAVE_MS = 4000L
}
