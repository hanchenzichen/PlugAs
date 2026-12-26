// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.view.View
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.Host
import app.plugas.LinkState
import app.plugas.R

/** Picks the device at the other end of Bluetooth: one that is paired already, or a new one. */
class HostPanel(private val host: MainActivity, private val kit: Kit) {
    private val list = kit.column()
    val view: View = with(kit) { ScrollView(host).apply { addView(list); isVerticalScrollBarEnabled = false; clipToPadding = false; pad(Kit.EDGE, 8) } }
    private var shown: Any? = null
    private var called = ""

    /** A device that has just been paired should turn up by itself. */
    private val look = Runnable { refresh() }

    fun refresh() {
        view.removeCallbacks(look)
        if (Engine.lowEnergy) return waitFor()
        view.postDelayed(look, LOOK_MS)
        val calling = Engine.linkState == LinkState.NEGOTIATING
        val hosts = Engine.hosts().sortedBy { it.address != host.store.host }
        val now = listOf(hosts, calling, called)
        if (now == shown) return
        shown = now
        list.removeAllViews()
        with(kit) {
            fun add(v: View, top: Int) = list.addView(v, matchWide().apply { topMargin = dp(top) })
            add(heading(Texts.HOSTS_KNOWN), 8)
            if (hosts.isEmpty()) add(text(Texts.HOSTS_NONE).pad(4, 0), 8)
            for (h in hosts) add(line(h, calling && h.address == called), 8)
            add(heading(Texts.HOST_NEW), 24)
            add(text(Texts.hostHint(Engine.phoneName)).pad(4, 0), 6)
            add(button(Texts.HOST_FIND_ME, Kit.Look.MAIN, R.drawable.ic_bluetooth) { host.beFound() }, 12)
            add(button(Texts.HOST_HELP, Kit.Look.PLAIN) { host.message(Texts.HOST_HELP, Texts.HOST_HELP_BODY) }, 10)
            add(space(16), 0)
        }
    }

    /** Over Low Energy the phone can't call. It waits until the other end looks for it. */
    private fun waitFor() {
        val now = "low" to Engine.phoneName
        if (now == shown) return
        shown = now
        list.removeAllViews()
        with(kit) {
            fun add(v: View, top: Int) = list.addView(v, matchWide().apply { topMargin = dp(top) })
            add(heading(Texts.LOW_TITLE), 8)
            for (step in Texts.lowSteps(Engine.phoneName).lines()) add(text(step, 17f).pad(4, 0), 10)
            add(text(Texts.LOW_NOTE, 13f, color.faint).pad(4, 0), 20)
        }
    }

    private fun line(h: Host, calling: Boolean) = with(kit) {
        val note = when {
            calling -> Texts.BT_CALLING
            h.address == host.store.host -> Texts.LAST + " · " + Texts.host(h.type)
            else -> Texts.host(h.type)
        }
        row(
            icon(
                when (h.type) {
                    Host.Type.COMPUTER -> R.drawable.ic_computer
                    Host.Type.PHONE -> R.drawable.ic_mobile
                    Host.Type.SCREEN -> R.drawable.ic_tv
                    Host.Type.OTHER -> R.drawable.ic_devices_other
                }, color.text, 26,
            ),
            column(text(h.name, 16f, bold = true), text(note, 13f, color.faint), gap = 1).at(weighted()),
            icon(R.drawable.ic_chevron_right, color.faint, 22),
            gap = 14,
        ).pad(18, 10).apply {
            minimumHeight = dp(64)
            background = pressable(color.card, 24)
            tappable(h.name + ", " + note) {
                called = h.address
                Engine.connect(h.address)
            }
        }
    }

    fun release() {
        view.removeCallbacks(look)
        shown = null
    }

    private companion object {
        const val LOOK_MS = 2000L
    }
}
