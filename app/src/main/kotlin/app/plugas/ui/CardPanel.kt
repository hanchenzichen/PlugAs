// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.R

/** The card reader: shows whether a card lies there. The rest happens on the computer. */
class CardPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val content = kit.column()
    private var shown: Any? = null
    override val view: View = ScrollView(host).apply {
        isVerticalScrollBarEnabled = false
        addView(content)
    }

    init {
        with(kit) { content.pad(Kit.EDGE, 8) }
        refresh()
    }

    override fun refresh() {
        val desk = Engine.desk
        // Without NFC nothing else matters.
        val refused = desk.isRefused && desk.isOn
        val now = listOf(desk.isOn, desk.hasCard, desk.isRead, refused)
        if (now == shown) return
        shown = now
        content.removeAllViews()
        with(kit) {
            content.addView(column(
                icon(if (refused) R.drawable.ic_info else R.drawable.ic_card, if (refused) color.danger else color.text, 48),
                text(Texts.cardState(desk.isOn, desk.hasCard, desk.isRead, refused), 22f, bold = true).apply {
                    gravity = Gravity.CENTER
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                },
                text(if (refused) Texts.CARD_BANK else if (desk.hasCard) Texts.CARD_STAY else Texts.CARD_HOW, 15f, color.faint).apply { gravity = Gravity.CENTER },
                *(if (desk.isOn) emptyArray() else arrayOf<View>(button(Texts.OPEN_SETTINGS, Kit.Look.MAIN) { host.settings(Settings.ACTION_NFC_SETTINGS) })),
                gap = 10,
            ).pad(22, 26).apply {
                gravity = Gravity.CENTER
                background = shape(color.card, 28)
            }, matchWide())
            content.addView(text(Texts.CARD_ONLY_READS, 13f, color.faint).pad(4, 0), matchWide().apply { topMargin = dp(16) })
        }
    }
}
