// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.os.SystemClock
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import app.plugas.Engine
import app.plugas.Phase
import app.plugas.R
import app.plugas.core.DeviceKind

/**
 * What the user works with while the phone is something else: one panel for each plugged device, on a
 * screen in the colour of its category.
 */
class ControlScreen(host: MainActivity) : Screen(host) {
    private val kinds = Engine.current?.kinds.orEmpty().sorted()
    private val panels = HashMap<DeviceKind, Panel>()
    private var active: DeviceKind = host.prefer?.takeIf { it in kinds } ?: kinds.firstOrNull() ?: DeviceKind.MOUSE
    override var kit: Kit = kitFor(active)
        private set

    private lateinit var status: TextView
    private lateinit var cable: CableView
    private lateinit var warning: View
    private lateinit var trialText: TextView
    private lateinit var trialBar: View
    private val tick = Runnable { showTrial() }
    private val root = FrameLayout(host)
    override val view: View get() = root

    init {
        open(active)
    }

    private fun kitFor(kind: DeviceKind) = Kit(host, Palette.full(host.night, Tone.of(kind)))

    /** Turned sideways there is little height, and the controls need it. */
    private val low get() = host.resources.configuration.screenHeightDp < 480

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
        val panel = panels.getOrPut(kind) { Panel.create(host, kit, kind, kinds) { go(it) } }
        (panel.view.parent as? ViewGroup)?.removeView(panel.view)
        root.removeAllViews()
        root.addView(with(kit) { if (low) column(top(), trial(), stalled(), panel.view.at(fill())) else column(top(), trial(), stalled(), tabs(), panel.view.at(fill())) })
    }

    private fun top() = with(kit) {
        val title = text(Texts.names(kinds), if (low || kinds.size > 2) 19f else 27f, bold = true).apply { isAccessibilityHeading = true }
        status = text("", if (low) 13f else 14f)
        cable = CableView(host, color.text, if (color.isDark) 0xFF7CFFB2.toInt() else color.text, color.text and 0x00FFFFFF or 0x4D000000)
        val state = row(cable.at(LinearLayout.LayoutParams(dp(34), dp(20))), status.at(weighted()), gap = 8)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        val turn = iconButton(R.drawable.ic_mobile_rotate, Texts.TURN) {
            val now = host.resources.configuration
            host.turn(now.screenWidthDp <= now.screenHeightDp)
        }
        val out = button(Texts.UNPLUG, Kit.Look.MAIN) { host.unplug() }
        if (low) row(if (kinds.size > 1) tabs() else title, state.at(weighted().apply { marginStart = dp(8) }), turn, out, gap = 8).pad(Kit.EDGE, 2)
        else column(row(title.at(weighted()), turn, out, gap = 4), state).pad(Kit.EDGE, 10)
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
        warning = row(icon(R.drawable.ic_error, color.text, 20), text(Texts.STALLED, 13f).at(weighted()), gap = 8).pad(Kit.EDGE, 4)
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
        status.text = when {
            Engine.phase == Phase.UNPLUGGING -> Texts.UNPLUGGING
            else -> when (Engine.usbState) {
                "configured" -> Texts.STATE_READY
                "suspended" -> Texts.STATE_SUSPENDED
                "unknown" -> Texts.STATE_UNKNOWN
                "not attached", "none", "" -> Texts.STATE_WAITING
                else -> Texts.STATE_NEGOTIATING
            }
        }
        cable.lit = Engine.usbState == "configured"
        warning.visibility = if (Engine.stalled) View.VISIBLE else View.GONE
        showTrial()
        panels[active]?.refresh()
    }

    override fun onResize() {
        for (p in panels.values) p.onResize()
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

    override fun onLeave() {
        root.removeCallbacks(tick)
        for (p in panels.values) p.release()
        host.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
