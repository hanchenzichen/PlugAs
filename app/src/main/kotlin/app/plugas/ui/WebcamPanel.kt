// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.annotation.SuppressLint
import android.util.Size
import android.view.Gravity
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import app.plugas.Engine
import app.plugas.R

/** The phone's camera for the computer. Pictures only leave the phone while a program there asks for them. */
class WebcamPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val stage = CameraStage(host, kit, { Texts.WEBCAM_WHY }) { fail ->
        lateinit var lens: Lens
        lens = Lens(host, host.store.webcamFront, target, whole = true, onPicture = { Engine.feed.take(it, lens.turn) }, onFailure = {
            Engine.feed.stop()
            fail()
        })
        lens
    }
    private var target = Size(1280, 720)
    private var paused = false
    private val state = kit.text("", 14f, kit.color.faint).apply { gravity = Gravity.CENTER }
    private val pause = LinearLayout(host)
    private val turn = round(R.drawable.ic_cameraswitch, Texts.WEBCAM_SWITCH) {
        host.store.webcamFront = !host.store.webcamFront
        stage.close()
        refresh()
    }
    private val light = round(R.drawable.ic_flashlight_on, Texts.LIGHT) { stage.lens?.let { it.light = !it.light } }
    private val zoom = kit.button("1×", Kit.Look.SOFT) { stage.lens?.let { l -> zoomTo(STEPS.firstOrNull { it > l.zoom + 0.05f && it <= l.maxZoom } ?: 1f) } }
    private var side: View? = null
    override val view = LinearLayout(host)

    init {
        with(kit) { view.pad(Kit.EDGE, 8) }
        pinch()
        onResize()
    }

    private fun round(icon: Int, label: String, onTap: () -> Unit) = kit.iconButton(icon, label, fill = kit.color.card, onClick = onTap)

    @SuppressLint("ClickableViewAccessibility")
    private fun pinch() {
        val fingers = ScaleGestureDetector(host, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                stage.lens?.let { zoomTo(it.zoom * d.scaleFactor) }
                return true
            }
        })
        // The button beside it does the same for those who can't pinch.
        stage.view.setOnTouchListener { _, e -> fingers.onTouchEvent(e) }
    }

    private fun zoomTo(value: Float) {
        val lens = stage.lens ?: return
        lens.zoom = value
        showZoom()
    }

    private fun showZoom() {
        val now = stage.lens?.zoom ?: 1f
        val words = if (now % 1f < 0.05f) "${now.toInt()}×" else "${(now * 10).toInt() / 10f}×"
        ((zoom as ViewGroup).getChildAt(0) as TextView).text = words
        zoom.contentDescription = Texts.WEBCAM_ZOOM + " " + words
    }

    override fun onResize() = with(kit) {
        val now = host.resources.configuration
        val wide = now.screenWidthDp > now.screenHeightDp
        view.removeAllViews()
        for (v in listOf(turn, light, zoom, pause, state)) (v.parent as? ViewGroup)?.removeView(v)
        val high = ViewGroup.LayoutParams.MATCH_PARENT
        view.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        view.gravity = Gravity.CENTER_VERTICAL
        view.addView(stage.view, if (wide) weighted(high, 2.4f) else fill())
        val tools = row(turn, light, zoom, gap = 10).apply { gravity = Gravity.CENTER }
        val narrow = now.screenWidthDp < 340 * now.fontScale
        val controls = if (wide || narrow) column(state, tools, pause, gap = if (wide) 14 else 8) else column(state, row(tools, pause.at(weighted()), gap = 10), gap = 10)
        side = controls
        controls.visibility = if (stage.lens == null) View.GONE else View.VISIBLE
        view.addView(controls, if (wide) weighted(LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(18) } else matchWide().apply { topMargin = dp(10) })
    }

    override fun refresh() {
        val asked = Engine.feed.wanted
        if (asked != null && Size(asked.width, asked.height) != target) {
            target = Size(asked.width, asked.height)
            stage.close()
        }
        val known = stage.lens
        stage.refresh()
        val lens = stage.lens
        if (lens != null && !paused) Engine.feed.go()
        if (lens !== known) showZoom()
        // Without a picture there is nothing to control, and the question gets all the room.
        side?.visibility = if (lens != null) View.VISIBLE else View.GONE
        light.visibility = if (lens?.hasLight == true) View.VISIBLE else View.GONE
        zoom.visibility = if ((lens?.maxZoom ?: 1f) > 1.5f) View.VISIBLE else View.GONE
        state.text = when {
            asked == null -> Texts.WEBCAM_IDLE
            paused -> Texts.WEBCAM_HIDDEN
            else -> host.resources.configuration.let { Texts.webcamWatched(asked.height, it.screenWidthDp < it.screenHeightDp) }
        }
        showPause()
    }

    private fun showPause() = with(kit) {
        pause.removeAllViews()
        pause.addView(button(if (paused) Texts.WEBCAM_SHOW else Texts.WEBCAM_HIDE, if (paused) Kit.Look.MAIN else Kit.Look.SOFT, if (paused) R.drawable.ic_videocam else R.drawable.ic_videocam_off) {
            paused = !paused
            if (paused) Engine.feed.stop()
            refresh()
        }, matchWide())
    }

    override fun release() {
        Engine.feed.stop()
        stage.close()
    }

    private companion object {
        val STEPS = listOf(2f, 3f, 5f, 10f)
    }
}
