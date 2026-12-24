// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import app.plugas.Engine
import app.plugas.Phase
import app.plugas.R
import app.plugas.core.DeviceKind

/** What the user works with while the phone is something else: one panel for each plugged device. */
class ControlScreen(host: MainActivity) : Screen(host) {
    private val kinds = Engine.current?.kinds.orEmpty().sorted()
    private val panels = HashMap<DeviceKind, Panel>()
    private var active: DeviceKind? = kinds.firstOrNull()

    private val title = kit.text("", 18f, bold = true)
    private val status = kit.text("", 13f, kit.color.faint)
    private val warning = kit.text(Texts.STALLED, 13f, kit.color.danger)
    private val tabs = LinearLayout(host)
    private val stage = FrameLayout(host)

    override val view: View = with(kit) {
        column(
            row(
                column(title, status, gap = 2).at(weighted()),
                button(Texts.UNPLUG, Kit.Look.MAIN, R.drawable.ic_settings_backup_restore) { host.unplug() },
                gap = 12,
            ).pad(20, 10),
            warning.pad(20, 0),
            HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(tabs)
                visibility = if (kinds.size > 1) View.VISIBLE else View.GONE
            }.pad(14, 4),
            stage.at(fill()),
        )
    }

    init {
        active?.let { open(it) }
    }

    private fun open(kind: DeviceKind) {
        active?.let { panels[it]?.release() }
        active = kind
        val panel = panels.getOrPut(kind) { Panel.create(host, kind, kinds) }
        stage.removeAllViews()
        stage.addView(panel.view)
        showTabs()
        panel.refresh()
    }

    private fun showTabs() = with(kit) {
        tabs.removeAllViews()
        for (k in kinds) {
            tabs.addView(
                button(Texts.name(k), if (k == active) Kit.Look.SOFT else Kit.Look.PLAIN, iconOf(k)) { open(k) },
                wrap().apply { marginEnd = dp(8) },
            )
        }
    }

    override fun refresh() {
        // Again after coming back, because leaving clears it.
        host.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        title.text = kinds.joinToString("、") { Texts.name(it) }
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
        status.setTextColor(if (Engine.usbState == "configured") kit.color.good else kit.color.faint)
        warning.visibility = if (Engine.stalled) View.VISIBLE else View.GONE
        active?.let { panels[it]?.refresh() }
    }

    override fun onLeave() {
        for (p in panels.values) p.release()
        host.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
