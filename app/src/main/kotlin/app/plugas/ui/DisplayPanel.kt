// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import app.plugas.DisplayPainter
import app.plugas.Engine
import app.plugas.R
import app.plugas.core.DeviceKind
import app.plugas.core.HidDescriptors
import app.plugas.core.TouchState
import kotlin.math.roundToInt

/** A second screen on the cable: what to do on the computer while there is no picture, then the picture. */
class DisplayPanel(host: MainActivity, kit: Kit) : PicturePanel(host, kit) {
    private var state = TouchState()
    private var painter: DisplayPainter? = null
    private var shown: Boolean? = null

    override val showing get() = Engine.isDisplayLit
    override val canTouch get() = DeviceKind.TOUCHSCREEN in Engine.current?.kinds.orEmpty()
    override val touching get() = canTouch && host.store.screenTouch

    init {
        refresh()
    }

    override fun refresh() {
        val now = showing
        Engine.displaySize?.let { if (it != size) newSize(it.first, it.second) }
        if (now == shown) return
        shown = now
        view.removeAllViews()
        picture = null
        view.setBackgroundColor(if (now) Color.BLACK else Color.TRANSPARENT)
        if (now) openPicture() else view.addView(waiting())
    }

    private fun waiting() = with(kit) {
        ScrollView(host).apply {
            isVerticalScrollBarEnabled = false
            addView(column(
                column(
                    icon(R.drawable.ic_computer, color.text, 48),
                    text(Texts.DISPLAY_WAITING, 22f, bold = true).apply { gravity = Gravity.CENTER },
                    text(Texts.DISPLAY_HOW, 15f, color.faint).apply { gravity = Gravity.CENTER },
                    gap = 10,
                ).pad(22, 26).apply {
                    gravity = Gravity.CENTER
                    background = shape(color.card, 28)
                }.at(matchWide()),
                text(Texts.DISPLAY_LINUX, 13f, color.faint).pad(4, 0),
                gap = 14,
            ).pad(Kit.EDGE, 8))
        }
    }

    private fun openPicture() {
        val surface = SurfaceView(host).apply { contentDescription = Texts.SCREEN_TAP }
        picture = surface
        surface.holder.setFormat(PixelFormat.RGB_565)
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                painter?.close()
                painter = Engine.display?.let { DisplayPainter(it, holder) }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                painter?.again()
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                // An older one may go away after a newer one came.
                if (painter?.holder !== holder) return
                painter?.close()
                painter = null
            }
        })
        surface.setOnTouchListener { v, e -> touched(v, e) }
        view.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        view.post { fit() }
    }

    /** With touch on, a tap is the computer's. The bar at the edge is for the rest. */
    @SuppressLint("ClickableViewAccessibility")
    private fun touched(v: View, e: MotionEvent): Boolean {
        if (!touching) return false
        val i = e.actionIndex
        fun x(n: Int) = ((e.getX(n) / v.width).coerceIn(0f, 1f) * HidDescriptors.TOUCH_MAX).roundToInt()
        fun y(n: Int) = ((e.getY(n) / v.height).coerceIn(0f, 1f) * HidDescriptors.TOUCH_MAX).roundToInt()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> if (state.down(e.getPointerId(i), x(i), y(i))) send(state.report(e.eventTime))
            MotionEvent.ACTION_MOVE -> {
                for (n in 0 until e.pointerCount) state.move(e.getPointerId(n), x(n), y(n))
                send(state.report(e.eventTime))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> state.up(e.getPointerId(i), e.eventTime)?.let { send(it) }
            MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }

    private fun send(report: ByteArray) = Engine.send(DeviceKind.TOUCHSCREEN, report)

    override fun release() {
        state = TouchState()
        if (canTouch) send(TouchState.RELEASE)
    }

    override fun stand(tall: Boolean) {
        host.store.screenUpright = tall
        host.turn(!tall)
        // The computer turns nothing by itself, but it has sizes for both.
        host.message(if (tall) Texts.SCREEN_TALL else Texts.SCREEN_WIDE, Texts.displayTurned(tall))
    }
}
