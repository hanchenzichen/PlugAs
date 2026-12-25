// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.graphics.Color
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.LinkState
import app.plugas.R

/** The computer's second screen: how to connect, the question whether to let a computer in, then its picture. */
class ScreenPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    override val view = FrameLayout(host)
    private var shown: Any? = null

    /** Width and height of the computer's picture. */
    private var size = 16 to 9
    private var picture: SurfaceView? = null

    init {
        view.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) view.post { fit() } }
    }

    override fun refresh() {
        val playing = Engine.linkState == LinkState.CONNECTED
        val guest = Engine.guest
        val link = Engine.screen
        val now = listOf(Engine.linkState, guest, link?.phoneName, link?.searchable)
        if (now == shown) return
        shown = now
        if (playing && picture != null) return
        view.removeAllViews()
        picture = null
        when {
            playing -> openPicture()
            guest != null -> center(question(guest.name))
            Engine.linkState == LinkState.NEGOTIATING -> center(connecting())
            else -> center(steps(link?.phoneName.orEmpty(), link?.searchable == true))
        }
    }

    /** In the middle if there is room, and to be scrolled if there isn't. */
    private fun center(content: View) = view.addView(ScrollView(host).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(FrameLayout(host).apply {
            with(kit) { pad(Kit.EDGE, 12) }
            addView(content, FrameLayout.LayoutParams(minOf(kit.dp(460), host.resources.displayMetrics.widthPixels - kit.dp(2 * Kit.EDGE)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        })
    })

    private fun steps(phone: String, searchable: Boolean) = with(kit) {
        val steps = listOf(
            Texts.SCREEN_STEP_KEYS to Texts.SCREEN_STEP_KEYS_NOTE,
            Texts.screenStepPick(phone) to if (searchable) Texts.SCREEN_SEARCHABLE else "",
            Texts.SCREEN_STEP_AGREE to "",
        )
        column(
            *steps.mapIndexed { i, (what, note) ->
                row(
                    text("${i + 1}", 26f, bold = true).at(LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT)).apply { gravity = Gravity.CENTER },
                    column(text(what, 19f, bold = true), *(if (note.isEmpty()) emptyArray() else arrayOf<View>(text(note, 13f, color.faint))), gap = 2).at(weighted()),
                    gap = 12,
                ).pad(16, 14).apply { background = shape(color.card, 24) }
            }.toTypedArray(),
            text(Texts.SCREEN_EXTEND, 14f, color.faint).pad(4, 4),
            button(Texts.SCREEN_HELP, Kit.Look.PLAIN) {
                host.ask(
                    Texts.SCREEN_HELP, Texts.SCREEN_HELP_BODY, null,
                    Choice(Texts.SCREEN_OTHER_WAY) { Engine.searchScreenOtherWay() }, Choice(Texts.CANCEL),
                )
            },
            gap = 10,
        )
    }

    private fun question(name: String) = with(kit) {
        column(
            icon(R.drawable.ic_computer, color.text, 56),
            text(Texts.screenGuest(name), 24f, bold = true).apply { isAccessibilityHeading = true },
            text(Texts.SCREEN_GUEST_BODY, 15f, color.faint),
            row(
                button(Texts.SCREEN_REFUSE, Kit.Look.SOFT) { Engine.answer(false) }.at(weighted()),
                button(Texts.SCREEN_ALLOW, Kit.Look.MAIN) { Engine.answer(true) }.at(weighted()),
                gap = 12,
            ).at(matchWide().apply { topMargin = dp(10) }),
            gap = 10,
        )
    }

    private fun connecting() = with(kit) {
        column(
            ProgressBar(host).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(color.text) }
                .at(LinearLayout.LayoutParams(dp(48), dp(48))),
            text(Texts.BT_CALLING, 19f, bold = true).at(wrap()),
            gap = 14,
        ).apply { gravity = Gravity.CENTER_HORIZONTAL }
    }

    private fun openPicture() {
        val player = Engine.screen?.player ?: return
        view.setBackgroundColor(Color.BLACK)
        val surface = SurfaceView(host).apply { contentDescription = Texts.SCREEN_TAP }
        picture = surface
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                player.onSize = { w, h ->
                    host.runOnUiThread {
                        size = w to h
                        fit()
                    }
                }
                player.show(holder.surface)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                // An older one may go away after a newer one came.
                if (picture === surface || picture == null) player.show(null)
            }
        })
        view.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        view.post { fit() }
    }

    /** As large as it can be without cutting anything off or stretching it. */
    private fun fit() {
        val surface = picture ?: return
        val (w, h) = size
        if (view.width == 0 || view.height == 0) return
        val byWidth = view.width.toLong() * h <= view.height.toLong() * w
        val wide = if (byWidth) view.width else (view.height.toLong() * w / h).toInt()
        val high = if (byWidth) (view.width.toLong() * h / w).toInt() else view.height
        if (surface.layoutParams.width == wide && surface.layoutParams.height == high) return
        surface.layoutParams = FrameLayout.LayoutParams(wide, high, Gravity.CENTER)
    }
}
