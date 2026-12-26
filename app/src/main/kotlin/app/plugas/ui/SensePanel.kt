// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.view.Gravity
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import app.plugas.Engine
import app.plugas.R

/** What the phone feels just now, which is what the computer gets. */
class SensePanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val feed = Engine.senses
    private val light = value()
    private val motion = value(22f)
    override val view: View = with(kit) {
        ScrollView(host).apply {
            isVerticalScrollBarEnabled = false
            addView(column(
                *(if (feed.hasLight) arrayOf<View>(card(R.drawable.ic_light, Texts.SENSE_LIGHT, light)) else emptyArray()),
                *(if (feed.hasMotion) arrayOf<View>(card(R.drawable.ic_mobile_rotate, Texts.SENSE_MOTION, motion)) else emptyArray()),
                text(Texts.SENSE_HOW, 13f, color.faint).pad(4, 4),
                gap = 12,
            ).pad(Kit.EDGE, 8))
        }
    }

    init {
        refresh()
    }

    private fun value(size: Float = 28f): TextView = kit.text("", size, bold = true).apply {
        // Changes ten times a second, which nobody wants read out.
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
    }

    private fun card(icon: Int, name: String, value: TextView) = with(kit) {
        column(
            row(icon(icon, color.text, 24), text(name, 15f, color.faint).at(weighted()), gap = 10).apply { gravity = Gravity.CENTER_VERTICAL },
            value.at(matchWide()),
            gap = 8,
        ).pad(20, 18).apply { background = shape(color.card, 28) }.at(matchWide())
    }

    override fun refresh() {
        light.text = feed.lux?.let { Texts.lux(it) } ?: Texts.SENSE_NONE
        motion.text = feed.pull?.let { Texts.pull(it) } ?: Texts.SENSE_NONE
    }
}
