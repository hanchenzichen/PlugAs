// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.media.AudioManager
import android.media.Image
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.R
import app.plugas.core.DeviceKind
import app.plugas.core.KeyboardReport
import app.plugas.core.scan.CodeReader
import app.plugas.core.scan.Scanned

/** The camera reads codes, and the computer gets them as if from a scanner at a till. */
class ScannerPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val stage = CameraStage(host, kit, { Texts.CAMERA_BODY }) { fail -> Lens(host, front = false, Size(1280, 720), whole = false, onPicture = { look(it) }, onFailure = fail) }
    private val results = kit.column(gap = 0)
    private var pixels = ByteArray(0)
    private var last = ""
    private var lastSeen = 0L
    private val enter = kit.switch(Texts.SCAN_ENTER, host.store.scanEnter).apply {
        setOnCheckedChangeListener { _, on -> host.store.scanEnter = on }
    }
    private val list = ScrollView(host).apply { addView(results) }
    override val view = LinearLayout(host)

    init {
        with(kit) { view.pad(Kit.EDGE, 8) }
        hint(Texts.SCAN_HINT)
        onResize()
    }

    override fun onResize() = with(kit) {
        val now = host.resources.configuration
        val wide = now.screenWidthDp > now.screenHeightDp
        val high = ViewGroup.LayoutParams.MATCH_PARENT
        view.removeAllViews()
        for (v in listOf<View>(enter, list)) (v.parent as? ViewGroup)?.removeView(v)
        val side = if (wide) column(enter, list.at(fill()), gap = 6)
        else column(enter, list.at(matchWide().apply { height = dp(if (now.screenHeightDp < 640) 64 else 108) }), gap = 6)
        view.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        view.addView(stage.view, if (wide) weighted(high, 1.4f) else fill())
        view.addView(side, if (wide) weighted(high).apply { marginStart = dp(18) } else matchWide().apply { topMargin = dp(8) })
    }

    override fun refresh() {
        if (stage.lens != null) return
        stage.refresh()
        val lens = stage.lens ?: return
        if (lens.hasLight) stage.corner(R.drawable.ic_flashlight_on, Texts.LIGHT, Gravity.BOTTOM or Gravity.END) { lens.light = !lens.light }
    }

    /** On the camera's thread. */
    private fun look(image: Image) {
        val grey = image.planes[0]
        val bytes = grey.buffer
        if (pixels.size != bytes.remaining()) pixels = ByteArray(bytes.remaining())
        bytes.get(pixels)
        val code = CodeReader.read(pixels, image.width, image.height, grey.rowStride) ?: return
        view.post { found(code) }
    }

    private fun found(code: Scanned) {
        val now = SystemClock.elapsedRealtime()
        // The same code stays in view for a while, and has to leave it before it counts again.
        val again = code.text == last && now - lastSeen < AGAIN_MS
        last = code.text
        lastSeen = now
        if (again || stage.lens == null) return
        // A code may hold keys as well as letters, such as Enter in the middle of a command. Nobody
        // expects a code to press those, so only what can be seen is typed.
        val text = code.text.filter { !it.isISOControl() }
        val typed = host.store.layout.layout.type(if (host.store.scanEnter) text + "\n" else text, host.store.target)
        val tooLong = typed.strokes.size > Typist.LIMIT
        if (!tooLong) KeyboardReport.sequence(typed.strokes).forEach { Engine.send(DeviceKind.SCANNER, it) }
        stage.view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        beep()
        with(kit) {
            if (results.childCount > 0 && results.getChildAt(0).tag == HINT) results.removeAllViews()
            val lines = column(text(text.take(300), 15f, bold = true))
            if (tooLong) lines.addView(text(Texts.SCAN_TOO_LONG, 13f, color.danger))
            else if (typed.skipped.isNotEmpty()) lines.addView(text(Texts.scanSkipped(typed.skipped.take(40)), 13f, color.danger))
            results.addView(lines.pad(4, 5), 0)
            while (results.childCount > KEEP) results.removeViewAt(KEEP)
        }
    }

    private fun hint(value: String) = results.addView(kit.text(value, 14f, kit.color.faint).apply { tag = HINT; with(kit) { pad(4, 5) } })

    private fun beep() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 60)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
            Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, 200)
        } catch (_: RuntimeException) {
            // Without sound the phone still shakes.
        }
    }

    override fun release() {
        stage.close()
        Engine.send(DeviceKind.SCANNER, KeyboardReport.RELEASE)
    }

    private companion object {
        const val AGAIN_MS = 1500L
        const val KEEP = 20
        const val HINT = "hint"
    }
}
