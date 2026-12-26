// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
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
import app.plugas.Way
import app.plugas.core.HidDescriptors
import app.plugas.core.screen.TouchBack
import kotlin.math.roundToInt

/** What to do where the computer's picture has another shape than the phone. */
enum class ScreenFit { WHOLE, STRETCH, CROP }

/** Shows what a computer sends as its second screen, whatever the way, and how it fills the phone's. */
abstract class PicturePanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    override val view = FrameLayout(host)

    /** Width and height of the computer's picture. */
    protected var size = 16 to 9
    protected var picture: SurfaceView? = null

    init {
        view.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) view.post { fit() } }
    }

    /** Whether there is a picture, which then has the whole screen. */
    abstract val showing: Boolean

    /** Whether fingers go to the computer now. */
    abstract val touching: Boolean

    /** Whether the computer has agreed to take fingers. */
    abstract val canTouch: Boolean

    /** Holds the phone the other way, and the picture with it. */
    abstract fun stand(tall: Boolean)

    /** Whether a picture can lie on its side, so that turning it helps. */
    open val turns get() = false

    /** For a picture that stands on its head, or lies on its side. */
    open fun turnPicture() = Unit

    protected fun newSize(w: Int, h: Int) {
        size = w to h
        fit()
    }

    /** The next of the three ways to fill the screen. */
    fun nextFit(): ScreenFit {
        val all = ScreenFit.values()
        return all[(host.store.screenFit.ordinal + 1) % all.size].also {
            host.store.screenFit = it
            fit()
        }
    }

    protected fun fit() {
        val surface = picture ?: return
        val (w, h) = size
        if (view.width == 0 || view.height == 0) return
        val how = host.store.screenFit
        // Whole: as large as it can be without cutting anything off. Cropped: just large enough to leave nothing black.
        val byWidth = (view.width.toLong() * h <= view.height.toLong() * w) == (how == ScreenFit.WHOLE)
        val wide = if (byWidth) view.width else (view.height.toLong() * w / h).toInt()
        val high = if (byWidth) (view.width.toLong() * h / w).toInt() else view.height
        if (how == ScreenFit.STRETCH) return resize(surface, view.width, view.height)
        resize(surface, wide, high)
    }

    private fun resize(surface: SurfaceView, wide: Int, high: Int) {
        if (surface.layoutParams.width == wide && surface.layoutParams.height == high) return
        surface.layoutParams = FrameLayout.LayoutParams(wide, high, Gravity.CENTER)
    }
}

/** The computer's second screen: how to connect, the question whether to let a computer in, then its picture. */
class ScreenPanel(host: MainActivity, kit: Kit) : PicturePanel(host, kit) {
    private var shown: Any? = null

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
            row(
                *listOf(false to R.drawable.ic_tv, true to R.drawable.ic_mobile).map { (tall, picture) ->
                    val on = tall == host.store.screenUpright
                    button(if (tall) Texts.SCREEN_TALL else Texts.SCREEN_WIDE, if (on) Kit.Look.MAIN else Kit.Look.SOFT, picture) {
                        host.store.screenUpright = tall
                        shown = null
                        refresh()
                    }.apply { isSelected = on }.at(weighted())
                }.toTypedArray(),
                gap = 10,
            ),
            host.store.screenTouch.let { on ->
                button(Texts.screenTouch(on), if (on) Kit.Look.MAIN else Kit.Look.PLAIN, R.drawable.ic_touch_app) {
                    host.store.screenTouch = !on
                    shown = null
                    refresh()
                }.apply { isSelected = on }
            },
            button(Texts.SCREEN_MODES, Kit.Look.PLAIN, R.drawable.ic_layers) { explainModes(host) },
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
                button(Texts.SCREEN_ALLOW, Kit.Look.MAIN) {
                    Engine.screen?.upright = host.store.screenUpright
                    Engine.screen?.wantsTouch = host.store.screenTouch
                    Engine.answer(true)
                }.at(weighted()),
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
        player.turn = pictureTurn
        val surface = SurfaceView(host).apply { contentDescription = Texts.SCREEN_TAP }
        picture = surface
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                player.onSize = { w, h ->
                    // Always in a row, so that the newest size is also the last one.
                    view.post { newSize(w, h) }
                }
                player.show(holder.surface)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                // An older one may go away after a newer one came.
                if (picture === surface || picture == null) player.show(null)
            }
        })
        surface.setOnTouchListener { v, e -> touched(v, e) }
        view.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        view.post { fit() }
    }

    override val showing get() = Engine.way == Way.DIRECT && Engine.linkState == LinkState.CONNECTED
    override val canTouch get() = Engine.screen?.touch != null
    override val touching get() = host.store.screenTouch && Engine.screen?.touch != null

    /** Those that began on the picture. The others are for the buttons. */
    private var held = false

    @SuppressLint("ClickableViewAccessibility") // With touch on, a tap is the computer's. The bar at the edge is for the rest.
    private fun touched(v: View, e: MotionEvent): Boolean {
        val back = Engine.screen?.touch
        if (back == null || !host.store.screenTouch) {
            held = false
            return false
        }
        val i = e.actionIndex
        val millis = e.eventTime
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                held = true
                val (x, y) = place(v, e.getX(i), e.getY(i))
                back.down(e.getPointerId(i), x, y, millis)
            }
            MotionEvent.ACTION_MOVE -> {
                for (n in 0 until e.pointerCount) {
                    val (x, y) = place(v, e.getX(n), e.getY(n))
                    back.move(e.getPointerId(n), x, y)
                }
                back.moved(millis)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> back.up(e.getPointerId(i), millis)
            MotionEvent.ACTION_CANCEL -> back.release(millis)
        }
        return held
    }

    /** From the phone's screen to the computer's picture as it was sent. */
    private fun place(v: View, x: Float, y: Float): Pair<Int, Int> {
        val (across, down) = TouchBack.unturn((x / v.width).coerceIn(0f, 1f), (y / v.height).coerceIn(0f, 1f), Engine.screen?.player?.turned ?: 0)
        return (across * HidDescriptors.TOUCH_MAX).roundToInt() to (down * HidDescriptors.TOUCH_MAX).roundToInt()
    }

    override fun release() {
        Engine.screen?.touch?.release(SystemClock.uptimeMillis())
    }

    private val pictureTurn get() = if (host.store.screenUpright) host.store.screenTurn else 0

    override fun stand(tall: Boolean) {
        host.store.screenUpright = tall
        Engine.screen?.player?.turn = pictureTurn
        host.turn(!tall)
        if (tall && !host.store.toldUpright) {
            host.store.toldUpright = true
            explainUpright(host)
        }
    }

    override val turns get() = host.store.screenUpright

    override fun turnPicture() {
        host.store.screenTurn = when (host.store.screenTurn) {
            90 -> 270
            270 -> 0
            else -> 90
        }
        Engine.screen?.player?.turn = pictureTurn
    }

    companion object {
        fun explainTouch(host: MainActivity) = host.ask(Texts.SCREEN_TOUCH_NONE, Texts.SCREEN_TOUCH_BODY, null, Choice(Texts.CLOSE))

        fun explainUpright(host: MainActivity) = host.ask(Texts.SCREEN_UPRIGHT, Texts.SCREEN_UPRIGHT_BODY, null, Choice(Texts.CLOSE))

        /** The computer decides this, so it is a list to read and not one to tap. */
        fun explainModes(host: MainActivity) = with(host.kit) {
            host.ask(
                Texts.SCREEN_MODES, Texts.SCREEN_MODES_BODY,
                column(
                    *Texts.SCREEN_MODE_LIST.map { (name, what) -> column(text(name, 16f, bold = true), text(what, 14f, color.faint), gap = 1) }.toTypedArray(),
                    gap = 12,
                ),
                Choice(Texts.CLOSE),
            )
        }
    }
}
