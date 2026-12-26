// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import app.plugas.core.Delay
import app.plugas.core.DelayTest
import app.plugas.core.DeviceKind
import app.plugas.core.NumberedReport
import app.plugas.core.Outbox
import app.plugas.core.PlugError
import app.plugas.core.PlugException
import app.plugas.core.PlugRequest
import app.plugas.core.WirelessHid
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/** Whether this phone lets apps be a Bluetooth keyboard. */
enum class Radio {
    /** Not asked yet. */
    UNKNOWN,

    /** No Bluetooth at all. */
    NONE,

    /** Switched off, so there is no telling. */
    OFF,

    /** The phone maker left this part of Android out. */
    CLOSED,

    /** The same, but it can be a keyboard over Bluetooth Low Energy. */
    LOW,

    /** Android has it. Whether it also lets us in shows only when it is used. */
    OPEN,
}

/** A device that this phone is paired with. */
data class Host(val address: String, val name: String, val type: Type) {
    enum class Type { COMPUTER, PHONE, SCREEN, OTHER }
}

/**
 * Bluetooth, through the part of Android that is made for this since version 9; no root needed. It
 * never searches and never agrees to pair: the other end looks for the phone, and both people confirm.
 *
 * The virtual machine has no Bluetooth of Android's, so this needs real phones. On the first one, with
 * Android 13, Android answered no and registered us all the same, see [register].
 */
@SuppressLint("MissingPermission") // The activity asks first, and a refusal is caught in [guarded].
class BluetoothLink(private val app: Context, private val events: Link.Events) : Link {
    private val adapter: BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val callbacks = Executors.newSingleThreadExecutor { Thread(it, "bluetooth") }
    private val outbox = Outbox()

    /** When the light of Caps Lock changed. */
    private val lights = ArrayBlockingQueue<Long>(64)
    @Volatile private var caps = false
    @Volatile private var service: BluetoothHidDevice? = null
    @Volatile private var host: BluetoothDevice? = null

    /** Set between plugging in and out. */
    @Volatile private var active = false
    @Volatile private var kinds: Set<DeviceKind> = emptySet()

    /** The other end asked for the simple language of a BIOS. */
    @Volatile private var simple = false
    @Volatile private var registered: CompletableFuture<Boolean>? = null
    @Volatile private var registering = false

    /** Set while the phone is a device over Bluetooth Low Energy instead. */
    @Volatile private var low: LowEnergyDevice? = null
    val isLow: Boolean get() = low != null

    /** This phone refused the ordinary way since the app started, and asking three times takes a while. */
    private var refused = false
    private var sender: Thread? = null

    val isOn: Boolean get() = adapter?.isEnabled == true

    /** The name under which the other end finds this phone. */
    val phoneName: String get() = guarded("") { adapter?.name.orEmpty() }

    /** The device at the other end, if there is one. */
    val hostName: String get() = guarded("") { host?.let { it.name ?: "?" }.orEmpty() }

    val hostAddress: String get() = host?.address.orEmpty()

    /** Asks Android whether it offers this at all. From the main thread; [done] comes there too. */
    fun check(done: (Radio) -> Unit) {
        val adapter = adapter ?: return done(Radio.NONE)
        if (!adapter.isEnabled) return done(Radio.OFF)
        var answered = false
        fun answer(r: Radio) {
            if (!answered) done(if (r == Radio.CLOSED && guarded(false) { LowEnergyDevice.possible(adapter) }) Radio.LOW else r)
            answered = true
        }
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                adapter.closeProfileProxy(profile, proxy)
                answer(Radio.OPEN)
            }

            override fun onServiceDisconnected(profile: Int) = Unit
        }
        if (!guarded(false) { adapter.getProfileProxy(app, listener, BluetoothProfile.HID_DEVICE) }) return answer(Radio.CLOSED)
        Handler(Looper.getMainLooper()).postDelayed({ answer(Radio.CLOSED) }, SERVICE_SECONDS * 1000)
    }

    /** Everything this phone is paired with that could take a keyboard. */
    fun hosts(): List<Host> = guarded(emptyList()) {
        adapter?.bondedDevices.orEmpty().mapNotNull { d ->
            typeOf(d.bluetoothClass)?.let { Host(d.address, d.name ?: d.address.takeLast(5), it) }
        }.sortedBy { it.name }.sortedBy { it.type }
    }

    /** Null for headphones, keyboards and the like. */
    private fun typeOf(c: BluetoothClass?): Host.Type? = when (c?.majorDeviceClass) {
        BluetoothClass.Device.Major.COMPUTER -> Host.Type.COMPUTER
        BluetoothClass.Device.Major.PHONE -> Host.Type.PHONE
        BluetoothClass.Device.Major.AUDIO_VIDEO -> when (c.deviceClass) {
            BluetoothClass.Device.AUDIO_VIDEO_SET_TOP_BOX, BluetoothClass.Device.AUDIO_VIDEO_VIDEO_MONITOR,
            BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER, BluetoothClass.Device.AUDIO_VIDEO_VIDEO_GAMING_TOY,
            BluetoothClass.Device.AUDIO_VIDEO_UNCATEGORIZED,
            -> Host.Type.SCREEN
            else -> null
        }
        BluetoothClass.Device.Major.PERIPHERAL, BluetoothClass.Device.Major.WEARABLE, BluetoothClass.Device.Major.HEALTH,
        BluetoothClass.Device.Major.IMAGING, BluetoothClass.Device.Major.NETWORKING,
        -> null
        else -> Host.Type.OTHER
    }

    override fun plug(request: PlugRequest) {
        if (!WirelessHid.kinds.containsAll(request.kinds)) throw PlugException(PlugError.BAD_REQUEST, "not over Bluetooth: ${request.kinds}")
        if (adapter == null) throw PlugException(PlugError.BLUETOOTH_CLOSED, "no adapter")
        if (!adapter.isEnabled) throw PlugException(PlugError.BLUETOOTH_OFF, "adapter is off")
        try {
            kinds = request.kinds
            outbox.clear()
            openEither(adapter)
            sender = thread(name = "bluetooth-send", isDaemon = true) { pump() }
        } catch (e: SecurityException) {
            close()
            throw PlugException(PlugError.BLUETOOTH_DENIED, e.message.orEmpty(), e)
        } catch (e: PlugException) {
            close()
            throw e
        }
    }

    /** The ordinary way first, because every computer knows it. Where the phone won't have it, Low Energy is left. */
    private fun openEither(adapter: BluetoothAdapter) {
        val why = if (refused) null else try {
            val s = open(adapter) ?: throw PlugException(PlugError.BLUETOOTH_CLOSED, "no HID device service")
            service = s
            // From here on a computer that knows the phone may connect by itself.
            active = true
            register(s, BluetoothHidDeviceAppSdpSettings("PlugAs", "Keyboard and mouse", "PlugAs", BluetoothHidDevice.SUBCLASS1_COMBO, WirelessHid.DESCRIPTOR))
            return
        } catch (e: PlugException) {
            e
        }
        if (!LowEnergyDevice.possible(adapter)) throw why ?: PlugException(PlugError.BLUETOOTH_REFUSED, "low energy: not possible any more")
        close()
        if (why != null) events.onLog("bluetooth: ${why.code} ${why.detail}; low energy instead")
        val d = LowEnergyDevice(app, adapter, LowEnd())
        low = d
        active = true
        try {
            d.open()
            refused = true
        } catch (e: PlugException) {
            throw PlugException(why?.code ?: e.code, listOfNotNull(why?.detail, e.detail).joinToString(), e)
        }
    }

    private inner class LowEnd : LowEnergyDevice.End {
        override fun arrived(host: BluetoothDevice) {
            if (!active) return
            this@BluetoothLink.host = host
            simple = false
            outbox.clear()
            events.onState(Way.BLUETOOTH, LinkState.CONNECTED)
        }

        override fun left() {
            host = null
            outbox.clear()
            if (active) events.onState(Way.BLUETOOTH, LinkState.WAITING)
        }

        override fun lights(bits: Int) = light(bits)

        override fun gone() {
            if (active) lost()
        }

        override fun log(line: String) = events.onLog("bluetooth: $line")
    }

    /** Android keeps a place that was asked for and not granted, so it is given back before the next try. */
    private fun register(s: BluetoothHidDevice, sdp: BluetoothHidDeviceAppSdpSettings) {
        val said = ArrayList<String>()
        registering = true
        for (attempt in 1..REGISTER_TRIES) {
            if (attempt > 1) {
                val back = s.unregisterApp()
                said.add("given back: $back")
                Thread.sleep(REGISTER_PAUSE_MS * (attempt - 1))
            }
            val ready = CompletableFuture<Boolean>()
            registered = ready
            // Only the callback counts: a real phone answered no here and registered all the same.
            val answer = s.registerApp(sdp, null, null, callbacks, callback)
            if (within(ready, SERVICE_SECONDS, false)) {
                if (!answer || attempt > 1) events.onLog("bluetooth: registered at try $attempt, answer $answer, $said")
                registering = false
                return
            }
            said.add("$attempt: answer $answer, never registered")
        }
        registering = false
        throw PlugException(PlugError.BLUETOOTH_REFUSED, said.joinToString())
    }

    /** Calls a device that this phone is paired with. The answer comes as a state. */
    fun connect(address: String) {
        // Over Low Energy the other end calls, and the phone only remembers who it was.
        low?.let { return it.expect(address) }
        val s = service ?: return
        val target = guarded(null) { adapter?.getRemoteDevice(address) } ?: return
        events.onState(Way.BLUETOOTH, LinkState.NEGOTIATING)
        val old = host
        if (old != null && old != target) guarded(false) { s.disconnect(old) }
        if (!guarded(false) { s.connect(target) }) {
            events.onLog("bluetooth: connect refused")
            events.onState(Way.BLUETOOTH, if (host == null) LinkState.WAITING else LinkState.CONNECTED)
        }
    }

    override fun unplug() {
        active = false
        sender?.join(1000)
        val end = host
        if (end != null) {
            // Nothing may stay pressed over there.
            for (r in WirelessHid.released(kinds)) deliver(r)
            Thread.sleep(RELEASE_MS)
            guarded(false) { service?.disconnect(end) }
        }
        close()
    }

    private fun close() {
        active = false
        guarded(Unit) { low?.close() }
        low = null
        host = null
        val s = service ?: return
        service = null
        guarded(false) { s.unregisterApp() }
        guarded(Unit) { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, s) }
    }

    override fun send(kind: DeviceKind, data: ByteArray) {
        if (host == null) return
        val report = WirelessHid.report(kind, data) ?: return
        if (!outbox.add(report)) drop()
    }

    override fun measure(presses: Int): Delay {
        if (host == null || DeviceKind.KEYBOARD !in kinds) throw PlugException(PlugError.BAD_REQUEST, "no computer on the keyboard")
        return DelayTest.run(presses, lights) { data -> WirelessHid.report(DeviceKind.KEYBOARD, data)?.let { deliver(it) } }
    }

    /** Sends one report after the other, no faster than the radio can take them. */
    private fun pump() {
        while (active) {
            val next = outbox.take(200) ?: continue
            if (host == null) continue
            if (deliver(next)) {
                Thread.sleep(PACE_MS)
            } else {
                drop()
                // What was dropped ends with "nothing pressed", which is tried again until it arrives.
                Thread.sleep(STALL_MS)
            }
        }
    }

    /** Forgets what waits, and makes sure that nothing stays pressed. */
    private fun drop() {
        outbox.clear()
        for (r in WirelessHid.released(kinds)) outbox.add(r)
        if (host != null) events.onStalled()
    }

    private fun deliver(report: NumberedReport): Boolean {
        val r = if (simple) WirelessHid.simple(report) ?: return true else report
        repeat(TRIES) {
            val l = low
            if (l != null) {
                if (guarded(false) { l.deliver(r) }) return true
                Thread.sleep(PACE_MS)
                return@repeat
            }
            val s = service ?: return false
            val to = host ?: return false
            if (guarded(false) { s.sendReport(to, r.id, r.data) }) return true
            Thread.sleep(PACE_MS)
        }
        return false
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(device: BluetoothDevice?, isRegistered: Boolean) {
            val waiting = registered?.takeUnless { it.isDone }
            if (waiting != null) {
                // Plugging in waits for a yes. A no may still belong to the last time.
                if (isRegistered) waiting.complete(true) else events.onLog("bluetooth: not registered")
                return
            }
            // Bluetooth was switched off, or another app took over. Between two tries it is our own giving back.
            if (!isRegistered && active && !registering && low == null) lost()
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            if (!active) return
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    simple = false
                    outbox.clear()
                    events.onState(Way.BLUETOOTH, LinkState.CONNECTED)
                }
                BluetoothProfile.STATE_CONNECTING -> if (host == null) events.onState(Way.BLUETOOTH, LinkState.NEGOTIATING)
                BluetoothProfile.STATE_DISCONNECTED -> if (host == null || host == device) {
                    host = null
                    outbox.clear()
                    events.onState(Way.BLUETOOTH, LinkState.WAITING)
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            // Only input can be asked for: this device has no settings, and the lights are the computer's.
            val answer = if (type == BluetoothHidDevice.REPORT_TYPE_INPUT) WirelessHid.answer(id.toInt()) else null
            guarded(false) {
                if (answer != null) service?.replyReport(device, type, id, answer)
                else service?.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
            }
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray?) {
            onInterruptData(device, id, data)
            guarded(false) { service?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS) }
        }

        override fun onSetProtocol(device: BluetoothDevice, protocol: Byte) {
            simple = protocol == BluetoothHidDevice.PROTOCOL_BOOT_MODE
        }

        /** The only thing a computer tells a keyboard: which lights are on. */
        override fun onInterruptData(device: BluetoothDevice, id: Byte, data: ByteArray?) {
            if (id.toInt() != WirelessHid.KEYBOARD_ID || data == null || data.isEmpty()) return
            light(data[0].toInt())
        }

        override fun onVirtualCableUnplug(device: BluetoothDevice) = onConnectionStateChanged(device, BluetoothProfile.STATE_DISCONNECTED)
    }

    private fun light(bits: Int) {
        val on = bits and CAPS_LIGHT != 0
        if (on != caps) lights.offer(System.nanoTime())
        caps = on
    }

    private fun lost() {
        close()
        events.onClosed(Way.BLUETOOTH)
    }

    /** Waits for Android's Bluetooth to hand out this service. Never on the main thread, where it arrives. */
    private fun open(adapter: BluetoothAdapter): BluetoothHidDevice? {
        val arrived = CompletableFuture<BluetoothHidDevice?>()
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                // Too late: nobody waits for it any more.
                if (!arrived.complete(proxy as? BluetoothHidDevice)) adapter.closeProfileProxy(profile, proxy)
            }

            override fun onServiceDisconnected(profile: Int) {
                if (active) lost()
            }
        }
        if (!adapter.getProfileProxy(app, listener, BluetoothProfile.HID_DEVICE)) return null
        return within(arrived, SERVICE_SECONDS, null)
    }

    private fun <T> within(answer: CompletableFuture<T>, seconds: Long, otherwise: T): T = try {
        answer.get(seconds, TimeUnit.SECONDS)
    } catch (_: TimeoutException) {
        // Whoever answers now can see that it was too late.
        answer.complete(otherwise)
        otherwise
    }

    /** The permission can be taken away at any moment. */
    private inline fun <T> guarded(otherwise: T, block: () -> T): T = try {
        block()
    } catch (e: SecurityException) {
        events.onLog("bluetooth: ${e.message}")
        otherwise
    }

    private companion object {
        const val SERVICE_SECONDS = 4L
        const val REGISTER_TRIES = 3
        const val REGISTER_PAUSE_MS = 600L

        /** As often as a common USB mouse reports. */
        const val PACE_MS = 8L
        const val STALL_MS = 300L
        const val RELEASE_MS = 60L
        const val TRIES = 5
        const val CAPS_LIGHT = 0x02
    }
}
