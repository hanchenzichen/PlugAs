// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import app.plugas.Engine
import app.plugas.LinkState
import app.plugas.Phase
import app.plugas.R
import app.plugas.Way
import app.plugas.core.DeviceKind

/**
 * What the user works with while the phone is something else: one panel for each plugged device, on a
 * screen in the colour of its category.
 */
class ControlScreen(host: MainActivity) : Screen(host) {
    /** The touch screen that comes with a screen on the cable belongs to its picture. */
    private val kinds = Engine.current?.kinds.orEmpty().let { if (DeviceKind.DISPLAY in it) it - DeviceKind.TOUCHSCREEN else it }.sorted()
    private val wireless = Engine.way == Way.BLUETOOTH
    private val direct = Engine.way == Way.DIRECT
    private val touch = Engine.way == Way.NFC
    private val panels = HashMap<DeviceKind, Panel>()
    private var active: DeviceKind = host.prefer?.takeIf { it in kinds } ?: kinds.firstOrNull() ?: DeviceKind.MOUSE
    override var kit: Kit = kitFor(active)
        private set

    /** Takes the place of the controls while there is nobody at the other end of Bluetooth. */
    private var hosts: HostPanel? = null
    private lateinit var status: TextView

    /** What [said] has said, until the bar goes. Whatever else changes meanwhile must not wipe it away. */
    private var news = ""

    private lateinit var cable: CableView
    private lateinit var warning: View
    private lateinit var trialText: TextView
    private lateinit var trialBar: View
    private val tick = Runnable { showTrial() }
    private val root = FrameLayout(host)
    override val view: View get() = root

    /** Without a cable, and nobody is connected yet. */
    val alone get() = wireless && Engine.linkState != LinkState.CONNECTED || direct && Engine.linkState == LinkState.WAITING && Engine.guest == null || touch && Engine.keys.ask == null

    /** The computer's picture has the whole screen. What is above it otherwise comes and goes with a tap. */
    private var stage = false
    private var staged = false
    /** Not while a trial runs: the button that keeps the device is in it. */
    private val hideBar: Runnable = Runnable { if (Engine.trialEnd > 0) showBar(true) else showBar(false) }
    private var bar: View? = null

    private fun kitFor(kind: DeviceKind) = Kit(host, Palette.full(host.night, Tone.of(kind)))

    /** Turned sideways there is little height, and the controls need it. */
    private val low get() = host.resources.configuration.screenHeightDp < 480

    /** Everything in one row. Over a picture there are more buttons, which half a screen has no room for. */
    private val slim get() = low && (!stage || host.resources.configuration.screenWidthDp >= 560)

    private fun go(kind: DeviceKind) {
        if (kind == active || kind !in kinds) return
        open(kind)
        host.paint(kit.color)
        refresh()
    }

    /** Builds everything around the panel anew, because each category has colours of its own. */
    private fun open(kind: DeviceKind) {
        if (kind != active) panels[active]?.release()
        root.removeCallbacks(tick)
        active = kind
        kit = kitFor(kind)
        hosts?.release()
        hosts = if (wireless && alone) HostPanel(host, kit) else null
        val content = hosts?.view ?: panels.getOrPut(kind) { Panel.create(host, kit, kind, kinds) { go(it) } }.view
        (content.parent as? ViewGroup)?.removeView(content)
        root.removeAllViews()
        root.removeCallbacks(hideBar)
        bar = null
        stage = hosts == null && screenPanel?.showing == true
        if (screenPanel != null || staged) {
            host.fill(stage)
            // Only once: from then on it stays as the user turns it.
            if (stage != staged) host.turn(if (stage) !host.store.screenUpright else null)
            staged = stage
        }
        if (stage) return openStage(content)
        root.addView(with(kit) {
            if (low || hosts != null) column(top(), trial(), stalled(), content.at(fill()))
            else column(top(), trial(), stalled(), tabs(), content.at(fill()))
        })
    }

    /** Stands in for a tap on the picture where that goes to the computer. */
    private var handle: View? = null

    private fun openStage(content: View) {
        root.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        content.setOnClickListener { showBar(bar?.visibility != View.VISIBLE) }
        newBar()
    }

    /** Whether the bar was made for a picture that takes fingers. */
    private var barTouch = false

    private fun newBar() {
        barTouch = screenPanel?.touching == true
        bar?.let { root.removeView(it) }
        handle?.let { root.removeView(it) }
        handle = with(kit) {
            FrameLayout(host).apply {
                addView(View(host).apply { background = shape(0x80FFFFFF.toInt(), 3).also { it.setStroke(dp(1), 0x80000000.toInt()) } }, FrameLayout.LayoutParams(dp(6), dp(56), Gravity.CENTER))
                tappable(Texts.SCREEN_HANDLE) { showBar(true) }
            }
        }
        root.addView(handle, FrameLayout.LayoutParams(kit.dp(28), kit.dp(80), Gravity.END or Gravity.CENTER_VERTICAL))
        val over = with(kit) { column(top(), trial(), stalled(), *(if (slim) emptyArray() else arrayOf<View>(tabs()))).apply { setBackgroundColor(color.background and 0x00FFFFFF or 0xE6000000.toInt()) } }
        root.addView(over, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bar = over
        status.text = state()
        showBar(true)
    }

    /** Goes away again by itself. */
    private fun showBar(on: Boolean) {
        root.removeCallbacks(hideBar)
        bar?.visibility = if (on) View.VISIBLE else View.GONE
        handle?.visibility = if (!on && screenPanel?.touching == true) View.VISIBLE else View.GONE
        if (on) {
            root.postDelayed(hideBar, BAR_MS)
        } else {
            news = ""
            status.text = state()
        }
    }

    private fun top() = with(kit) {
        val names = Texts.names(kinds)
        val title = text(names, if (low || names.length > 12) 19f else if (host.resources.configuration.screenWidthDp < 360) 19f else 27f, bold = true).apply { isAccessibilityHeading = true }
        status = text("", if (low) 13f else 14f)
        cable = CableView(host, color.text, if (color.isDark) 0xFF7CFFB2.toInt() else color.text, color.text and 0x00FFFFFF or 0x4D000000)
        val sign = if (wireless || direct || touch) icon(if (direct) R.drawable.ic_tv else if (touch) R.drawable.ic_contactless else R.drawable.ic_bluetooth, color.text, 20) else cable.at(LinearLayout.LayoutParams(dp(34), dp(20)))
        val state = row(sign, status.at(weighted()), gap = 8)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        val turn = iconButton(R.drawable.ic_mobile_rotate, Texts.TURN) {
            val now = host.resources.configuration
            if (stage) screenPanel?.stand(!host.store.screenUpright)
            else host.turn(now.screenWidthDp <= now.screenHeightDp)
        }
        val out = button(if (touch) Texts.STOP else if (wireless || direct) Texts.DISCONNECT else Texts.UNPLUG, Kit.Look.MAIN) { host.unplug() }
        if (slim) row(if (kinds.size > 1 && hosts == null) tabs() else title, state.at(weighted().apply { marginStart = dp(8) }), *fit(), turn, out, gap = 8).pad(Kit.EDGE, 2)
        else if (stage && host.resources.configuration.screenWidthDp < 440) column(row(title.at(weighted()), out, gap = 4), state, row(android.widget.Space(host).at(weighted()), *fit(), turn, gap = 4)).pad(Kit.EDGE, 10)
        else if (stage) column(row(title.at(weighted()), out, gap = 4), row(state.at(weighted()), *fit(), turn, gap = 4)).pad(Kit.EDGE, 10)
        else column(row(title.at(weighted()), turn, out, gap = 4), state).pad(Kit.EDGE, 10)
    }

    /** Only over the second screen: how the picture fills this one, and what the computer shows on it. */
    private fun fit(): Array<View> = if (!stage) emptyArray() else arrayOf(
        kit.iconButton(R.drawable.ic_touch_app, Texts.screenTouch(screenPanel?.touching == true), if (screenPanel?.touching == true) kit.color.text else kit.color.faint) { turnTouch() },
        *if (screenPanel?.turns != true) emptyArray() else arrayOf<View>(kit.iconButton(R.drawable.ic_rotate_right, Texts.SCREEN_TURN_PICTURE) {
            screenPanel?.turnPicture()
            showBar(true)
        }),
        kit.iconButton(R.drawable.ic_aspect_ratio, Texts.TOUCH_SHAPE) {
            screenPanel?.nextFit()?.let { said(Texts.screenFitSaid(it)) }
        },
        *if (!direct) emptyArray() else arrayOf<View>(kit.iconButton(R.drawable.ic_layers, Texts.SCREEN_MODES) { ScreenPanel.explainModes(host) }),
    )

    /** On and off while connected. A computer that was not asked beforehand can't be asked now. */
    private fun turnTouch() {
        val panel = screenPanel ?: return
        if (!panel.canTouch) return if (direct) ScreenPanel.explainTouch(host) else host.message(Texts.SCREEN_TOUCH_NONE, Texts.DISPLAY_NO_TOUCH)
        panel.release()
        host.store.screenTouch = !host.store.screenTouch
        newBar()
        said(if (host.store.screenTouch) Texts.SCREEN_TOUCH_ON else Texts.SCREEN_TOUCH_OFF)
    }

    private val screenPanel get() = panels[active] as? PicturePanel

    /** Takes the place of the state for as long as the bar is there. */
    private fun said(words: String) {
        news = words
        status.text = words
        showBar(true)
    }

    private fun state() = when {
        Engine.phase == Phase.UNPLUGGING -> Texts.closing(Engine.way)
        direct -> when {
            Engine.linkState == LinkState.CONNECTED -> news.ifEmpty { Texts.SCREEN_SHOWING }
            Engine.linkState == LinkState.NEGOTIATING -> Texts.BT_CALLING
            Engine.guest != null -> Texts.SCREEN_ASKING
            else -> Texts.SCREEN_WAITING
        }
        touch -> if (Engine.linkState == LinkState.CONNECTED) Texts.TOUCHED else Texts.TOUCH_WAITING
        wireless -> when (Engine.linkState) {
            LinkState.CONNECTED -> Texts.connected(Engine.hostName)
            LinkState.NEGOTIATING -> Texts.BT_CALLING
            else -> if (Engine.lowEnergy) Texts.LOW_WAITING else Texts.BT_WAITING
        }
        else -> when (Engine.linkState) {
            LinkState.CONNECTED -> if (stage) news.ifEmpty { Texts.SCREEN_SHOWING } else Texts.STATE_READY
            LinkState.SLEEPING -> Texts.STATE_SUSPENDED
            LinkState.UNKNOWN -> Texts.STATE_UNKNOWN
            LinkState.WAITING -> Texts.STATE_WAITING
            LinkState.NEGOTIATING -> Texts.STATE_NEGOTIATING
        }
    }

    private fun trial(): View = with(kit) {
        trialText = text("", 14f, -1)
        trialBar = row(
            trialText.at(weighted()),
            row(text(Texts.TRIAL_KEEP, 15f, 0xFF111318.toInt(), bold = true)).pad(16, 8).apply {
                minimumHeight = dp(48)
                background = pressable(0xFFFFC61A.toInt(), 24, 0xFF111318.toInt())
                tappable(Texts.TRIAL_KEEP) { host.keep() }
            },
            gap = 12,
        ).pad(18, 10).apply { background = shape(color.block) }
            .at(matchWide().apply { setMargins(dp(Kit.EDGE), 0, dp(Kit.EDGE), dp(10)) })
        trialBar
    }

    private fun stalled(): View = with(kit) {
        warning = row(icon(R.drawable.ic_error, color.text, 20), text(if (wireless) Texts.BT_STALLED else Texts.STALLED, 13f).at(weighted()), gap = 8).pad(Kit.EDGE, 4)
        warning
    }

    private fun tabs() = with(kit) {
        val tabs = kinds.map { k ->
            button(Texts.name(k), if (k == active) Kit.Look.MAIN else Kit.Look.SOFT, iconOf(k)) {
                go(k)
            }.apply { isSelected = k == active }
        }
        HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled = false
            addView(row(*tabs.toTypedArray(), gap = 8))
            visibility = if (kinds.size > 1) View.VISIBLE else View.GONE
            pad(if (low) 0 else Kit.EDGE, if (low) 0 else 4)
            clipToPadding = false
        }
    }

    override fun refresh() {
        // Again after coming back, because leaving clears it.
        host.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (wireless && alone != (hosts != null) || stage != (screenPanel?.showing == true)) {
            panels[active]?.release()
            open(active)
        }
        status.text = state()
        cable.lit = Engine.linkState == LinkState.CONNECTED
        warning.visibility = if (Engine.stalled) View.VISIBLE else View.GONE
        // The computer opens the way for fingers a moment after its picture.
        if (stage && (screenPanel?.touching == true) != barTouch) {
            news = ""
            newBar()
            if (barTouch) said(Texts.SCREEN_TOUCH_ON)
        }
        showTrial()
        hosts?.refresh() ?: panels[active]?.refresh()
    }

    override fun onResize() {
        for (p in panels.values) p.onResize()
        // The picture stays in its place: taken out and put back, it would stay black until the computer sends a whole one.
        if (stage && screenPanel?.showing == true) {
            newBar()
            return refresh()
        }
        open(active)
        refresh()
    }

    private fun showTrial() {
        root.removeCallbacks(tick)
        trialBar.visibility = if (Engine.trialEnd > 0) View.VISIBLE else View.GONE
        if (Engine.trialEnd == 0L) return
        val left = Engine.trialEnd - SystemClock.elapsedRealtime()
        trialText.text = Texts.trial(maxOf(0, (left + 999) / 1000))
        if (left > 0) root.postDelayed(tick, 500)
    }

    /** Nothing stays pressed while a question covers the controls. A camera goes on. */
    fun letGo() {
        if (active !in UNTOUCHED) panels[active]?.release()
        Engine.letGo()
    }

    override fun onLeave() {
        root.removeCallbacks(tick)
        root.removeCallbacks(hideBar)
        if (stage) host.fill(false)
        hosts?.release()
        for (p in panels.values) p.release()
        host.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Last, because it uses everything above. */
    init {
        open(active)
    }

    private companion object {
        /** Nothing is held down in these, and they go on while a question is open. */
        val UNTOUCHED = setOf(DeviceKind.SCANNER, DeviceKind.WEBCAM, DeviceKind.SOUND_CARD, DeviceKind.SECURITY_KEY, DeviceKind.NFC_TAG, DeviceKind.GPS, DeviceKind.PRINTER, DeviceKind.SMART_CARD, DeviceKind.SENSORS)
        const val BAR_MS = 4000L
    }
}
