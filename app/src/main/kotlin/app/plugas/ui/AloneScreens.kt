// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.ConsumerIrManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import app.plugas.LowEnergyDevice
import app.plugas.R
import app.plugas.core.Beacon
import app.plugas.core.Brand
import app.plugas.core.DeviceKind
import app.plugas.core.Remote
import app.plugas.core.RemoteKey
import java.util.UUID
import java.util.concurrent.Executors

/** What the phone can be all by itself: no cable, no root, and nobody who has to connect first. */
object Alone {
    /** Android starts the service only where the feature is there, so that is looked at first. */
    fun hasLamp(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CONSUMER_IR) &&
        context.getSystemService(ConsumerIrManager::class.java)?.hasIrEmitter() == true

    fun canCallOut(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
    fun can(kind: DeviceKind, context: Context) = when (kind) {
        DeviceKind.REMOTE -> hasLamp(context)
        DeviceKind.BEACON -> canCallOut(context)
        else -> false
    }

    fun screen(kind: DeviceKind, host: MainActivity): Screen = if (kind == DeviceKind.REMOTE) RemoteScreen(host) else BeaconScreen(host)
}

/** A remote control for television sets. Nothing comes back from a set, so only the user can tell whether it listened. */
class RemoteScreen(host: MainActivity) : Screen(host) {
    override val kit = Kit(host, Palette.full(host.night, Tone.CONTROL))
    private val lamp: ConsumerIrManager? = host.getSystemService(ConsumerIrManager::class.java)
    private val body = FrameLayout(host)
    override val view: View = body

    /** Sending keeps a thread busy for as long as the light flickers. */
    private val sender = Executors.newSingleThreadExecutor { Thread(it, "infrared").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private var brand: Brand? = Brand.values().firstOrNull { it.name == host.store.brand }
    private var at = 0
    private var again = false
    @Volatile private var held: RemoteKey? = null

    init {
        brand?.let { b -> at = b.remotes.indexOfFirst { it.id == host.store.remote }.coerceAtLeast(0) }
        build()
    }

    override fun refresh() = Unit
    override fun onResize() = build()
    override fun onLeave() {
        held = null
    }

    override fun onBack(): Boolean {
        if (brand == null) return false
        pick(null)
        return true
    }

    private fun pick(b: Brand?) {
        held = null
        brand = b
        at = 0
        host.store.brand = b?.name.orEmpty()
        build()
    }

    private fun build() {
        body.removeAllViews()
        val b = brand
        body.addView(if (b == null) brands() else pad(b))
    }

    private fun brands() = with(kit) {
        val names = Brand.values().toList()
        val wide = host.resources.configuration.let { it.screenWidthDp > it.screenHeightDp }
        val list = column(
            header(Texts.name(DeviceKind.REMOTE)) { host.goBack() },
            text(Texts.REMOTE_WHOSE, 24f, bold = true).pad(4, 6),
            *(names - Brand.ANY).chunked(if (wide) 4 else 2).map { some ->
                row(*some.map { b -> button(Texts.brand(b), Kit.Look.SOFT) { pick(b) }.apply { minimumHeight = dp(64) }.at(weighted()) }.toTypedArray(), gap = 12)
            }.toTypedArray(),
            button(Texts.brand(Brand.ANY), Kit.Look.PLAIN) { pick(Brand.ANY) }.apply { minimumHeight = dp(56) },
            text(Texts.REMOTE_NOTE, 13f, color.faint).pad(4, 4),
            text(Texts.UNTESTED_SHORT, 12f, color.faint).apply { gravity = Gravity.CENTER },
            gap = 12,
        )
        ScrollView(host).apply { addView(list); isVerticalScrollBarEnabled = false; pad(Kit.EDGE, 12) }
    }

    private fun pad(b: Brand): View = with(kit) {
        val all = b.remotes
        val remote = all[at.coerceIn(all.indices)]
        fun key(k: RemoteKey, id: Int, big: Int = 60, fill: Int = color.soft, ink: Int = color.onSoft): View =
            if (k in remote.keys) HoldKey(host, this, id, Texts.key(k), fill, ink) { down -> press(remote, k, down) }.at(LinearLayout.LayoutParams(dp(big), dp(big)))
            else space(1).at(LinearLayout.LayoutParams(dp(big), dp(big)))
        fun across(vararg v: View) = row(*v, gap = 14).apply { gravity = Gravity.CENTER }
        fun pair(up: RemoteKey, a: Int, down: RemoteKey, c: Int, title: String) =
            column(key(up, a, 68), text(title, 14f, color.faint).at(wrap()), key(down, c, 68), gap = 8).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                pad(6, 6)
                background = shape(color.card, 40)
            }.at(wrap())
        val top = across(key(RemoteKey.SOURCE, R.drawable.ic_input), key(RemoteKey.POWER, R.drawable.ic_power, 84, color.accent, color.onAccent), key(RemoteKey.MUTE, R.drawable.ic_volume_off))
        val menu = if (RemoteKey.OK !in remote.keys) emptyArray() else arrayOf<View>(column(
            across(key(RemoteKey.BACK, R.drawable.ic_undo), key(RemoteKey.UP, R.drawable.ic_up), key(RemoteKey.HOME, R.drawable.ic_home)),
            across(key(RemoteKey.LEFT, R.drawable.ic_left), key(RemoteKey.OK, R.drawable.ic_check, fill = color.accent, ink = color.onAccent), key(RemoteKey.RIGHT, R.drawable.ic_right)),
            across(key(RemoteKey.DOWN, R.drawable.ic_down)),
            gap = 8,
        ))
        val pairs = row(
            pair(RemoteKey.LOUDER, R.drawable.ic_add, RemoteKey.QUIETER, R.drawable.ic_remove, Texts.DIAL_VOLUME),
            *(if (RemoteKey.NEXT in remote.keys) arrayOf(pair(RemoteKey.NEXT, R.drawable.ic_up, RemoteKey.PREVIOUS, R.drawable.ic_down, Texts.REMOTE_CHANNEL)) else emptyArray()),
            gap = 40,
        ).apply { gravity = Gravity.CENTER }
        val other = arrayOf<View>(
            text(Texts.remoteTry(at + 1, all.size), 14f, color.faint).apply { gravity = Gravity.CENTER },
            row(
                button(Texts.REMOTE_BEFORE, Kit.Look.PLAIN) { step(all, -1) }.at(weighted()),
                button(Texts.REMOTE_OTHER, Kit.Look.MAIN) { step(all, 1) }.at(weighted(weight = 1.6f)),
                gap = 10,
            ),
        )
        val sideways = host.resources.configuration.let { it.screenWidthDp > it.screenHeightDp }
        val controls = if (sideways) row(
            column(top, *other, gap = 16).apply { gravity = Gravity.CENTER }.at(weighted()), *menu.map { it.at(weighted()) }.toTypedArray(), pairs.at(weighted()), gap = 12,
        ) else column(top, *menu, pairs, *other, gap = 26)
        column(
            header(Texts.name(DeviceKind.REMOTE) + " · " + Texts.brand(b)) { host.goBack() },
            ScrollView(host).apply {
                isFillViewport = true
                isVerticalScrollBarEnabled = false
                addView(column(space(1).at(fill()), controls, space(1).at(fill())))
            }.at(fill()),
        ).pad(Kit.EDGE, 12)
    }

    private fun step(all: List<Remote>, by: Int) {
        held = null
        at = (at + by + all.size) % all.size
        host.store.remote = all[at].id
        build()
    }

    private fun press(remote: Remote, key: RemoteKey, down: Boolean) {
        if (!down) {
            held = null
            return
        }
        host.store.remote = remote.id
        held = key
        again = !again
        val flash = remote.flash(key, again) ?: return
        val more = key in HELD
        sender.execute {
            do {
                try {
                    lamp?.transmit(flash.hertz, flash.pattern)
                    // Sets take a short pause for the sign that a word is over.
                    Thread.sleep(PAUSE_MS)
                } catch (e: Exception) {
                    // Some phones flicker at a few speeds only.
                    held = null
                    main.post { host.message(Texts.name(DeviceKind.REMOTE), Texts.REMOTE_FAILED + "\n\n" + (e.message ?: e.toString()).take(200)) }
                    return@execute
                }
            } while (more && held == key)
        }
    }

    private companion object {
        /** Only these go on while they are held. */
        val HELD = setOf(RemoteKey.LOUDER, RemoteKey.QUIETER, RemoteKey.NEXT, RemoteKey.PREVIOUS, RemoteKey.UP, RemoteKey.DOWN, RemoteKey.LEFT, RemoteKey.RIGHT)
        const val PAUSE_MS = 45L
    }
}

/** A round button that knows when it is let go. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class HoldKey(context: Context, kit: Kit, id: Int, label: String, fill: Int, ink: Int, private val onHold: (Boolean) -> Unit) : FrameLayout(context) {
    init {
        addView(kit.icon(id, ink), LayoutParams(kit.dp(28), kit.dp(28), Gravity.CENTER))
        background = kit.pressable(fill, 48, ink)
        contentDescription = label
        isFocusable = true
        // A screen reader can't hold, so its double tap is a whole press.
        setOnClickListener {
            onHold(true)
            onHold(false)
        }
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent.requestDisallowInterceptTouchEvent(true)
                    isPressed = true
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onHold(true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isPressed = false
                    onHold(false)
                }
            }
            true
        }
    }
}

/** Calls out who it is, again and again, for as long as this page is on the screen. */
class BeaconScreen(host: MainActivity) : Screen(host) {
    override val kit = Kit(host, Palette.plain(host.night, Tone.DEVELOP))
    private val list = kit.column()
    private val warning = kit.text("", 14f, kit.color.danger)
    override val view: View = with(kit) { ScrollView(host).apply { addView(list); isVerticalScrollBarEnabled = false; pad(Kit.EDGE, 12) } }
    private var running = false

    private val link = field(Texts.TAG_LINK_HINT, host.store.beaconLink, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
    private val place = field("UUID", host.store.beaconPlace.ifEmpty { UUID.randomUUID().toString() }, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    private val part = field("Major", host.store.beaconPart, InputType.TYPE_CLASS_NUMBER)
    private val spot = field("Minor", host.store.beaconSpot, InputType.TYPE_CLASS_NUMBER)

    private fun field(title: String, from: String, type: Int) = EditText(host).apply {
        hint = title
        contentDescription = title
        inputType = type
        isSingleLine = true
        textSize = 16f
        setTextColor(kit.color.text)
        setHintTextColor(kit.color.faint)
        background = kit.shape(kit.color.card, 20)
        with(kit) { pad(18, 14) }
        setText(from)
    }

    init {
        build()
    }

    private fun build(): Unit = with(kit) {
        for (v in listOf(link, place, part, spot)) (v.parent as? ViewGroup)?.removeView(v)
        list.removeAllViews()
        fun add(v: View, top: Int) = list.addView(v, matchWide().apply { topMargin = dp(top) })
        val places = host.store.beaconKind
        add(header(Texts.name(DeviceKind.BEACON)) { host.goBack() }, 0)
        if (running) {
            add(column(
                icon(R.drawable.ic_beacon, color.text, 72),
                text(Texts.BEACON_ON, 22f, bold = true).apply { gravity = Gravity.CENTER },
                text(if (places) "${place.text}\n${part.text} · ${spot.text}" else link.text.toString(), 15f, color.faint).apply { gravity = Gravity.CENTER },
                gap = 12,
            ).pad(22, 32).apply {
                gravity = Gravity.CENTER
                background = shape(color.card, 28)
            }, 12)
            add(button(Texts.BEACON_STOP, Kit.Look.MAIN) { stop() }, 14)
        } else {
            add(row(*listOf(true to Texts.BEACON_PLACE, false to Texts.BEACON_LINK).map { (which, label) ->
                button(label, if (which == places) Kit.Look.MAIN else Kit.Look.PLAIN) {
                    host.store.beaconKind = which
                    build()
                }.apply { isSelected = which == places }.at(weighted())
            }.toTypedArray(), gap = 10), 8)
            if (places) {
                add(place, 12)
                add(row(*listOf(part, spot).map { column(text(it.hint, 13f, color.faint).pad(18, 0), it, gap = 4).at(weighted()) }.toTypedArray(), gap = 12), 12)
            } else add(link, 12)
            warning.text = ""
            warning.visibility = View.GONE
            add(warning, 8)
            add(button(Texts.TAG_START, Kit.Look.MAIN, R.drawable.ic_beacon) { start() }, 14)
        }
        add(text(Texts.BEACON_NOTE, 13f, color.faint).pad(4, 0), 14)
        add(text(Texts.UNTESTED_SHORT, 12f, color.faint).apply { gravity = Gravity.CENTER }, 16)
    }

    override fun refresh() = Unit
    override fun onResize() = Unit
    override fun onLeave() = stop()

    private fun complain(what: String) {
        warning.text = what
        warning.visibility = View.VISIBLE
    }

    private fun what(): AdvertiseData? {
        val data = AdvertiseData.Builder()
        if (host.store.beaconKind) {
            val id = Beacon.place(place.text.toString())
            val a = Beacon.number(part.text.toString())
            val b = Beacon.number(spot.text.toString())
            if (id == null || a == null || b == null) {
                complain(if (id == null) Texts.BEACON_BAD_PLACE else Texts.BEACON_BAD_NUMBER)
                return null
            }
            host.store.beaconPlace = id.toString()
            host.store.beaconPart = "$a"
            host.store.beaconSpot = "$b"
            return data.addManufacturerData(Beacon.PLACE_COMPANY, Beacon.Place(id, a, b).data()).build()
        }
        val typed = link.text.toString().trim().let { if (it.isEmpty() || "://" in it) it else "https://$it" }
        val bytes = Beacon.Link(typed).data()
        if (bytes == null) {
            complain(Texts.BEACON_BAD_LINK)
            return null
        }
        link.setText(typed)
        host.store.beaconLink = typed
        val service = ParcelUuid(LowEnergyDevice.uuid(Beacon.LINK_SERVICE))
        return data.addServiceUuid(service).addServiceData(service, bytes).build()
    }

    private fun start() {
        val data = what() ?: return
        host.withBluetooth { begin(data) }
    }

    @SuppressLint("MissingPermission") // withBluetooth has asked.
    private fun begin(data: AdvertiseData) {
        val caller = host.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeAdvertiser ?: return complain(Texts.BEACON_FAILED)
        val settings = AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY).setConnectable(false).build()
        try {
            caller.startAdvertising(settings, data, calling)
        } catch (e: SecurityException) {
            return complain(Texts.BEACON_FAILED)
        }
        running = true
        build()
    }

    private val calling = object : AdvertiseCallback() {
        override fun onStartFailure(code: Int) {
            if (!running) return
            running = false
            build()
            complain("${Texts.BEACON_FAILED} ($code)")
        }
    }

    @SuppressLint("MissingPermission")
    private fun stop() {
        if (!running) return
        running = false
        try {
            host.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeAdvertiser?.stopAdvertising(calling)
        } catch (_: SecurityException) {
        } catch (_: IllegalStateException) {
            // Bluetooth was switched off, and with it the calling.
        }
        build()
    }
}
