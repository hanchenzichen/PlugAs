// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.Manifest
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.media.AudioManager
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.R

/** The phone as loudspeaker and microphone of the computer. */
class SoundPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val box get() = Engine.sound
    private val halves = LinearLayout(host)
    private var shown: Any? = null
    override val view: View = ScrollView(host).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(halves)
    }

    init {
        with(kit) { halves.pad(Kit.EDGE, 8) }
        onResize()
    }

    override fun onResize() {
        shown = null
        refresh()
    }

    override fun refresh() {
        // The buttons at the side of the phone then change this sound, also before any is there.
        host.volumeControlStream = AudioManager.STREAM_MUSIC
        if (!box.seen) box.seen = true
        val now = listOf(box.playing, box.loud, box.recording, box.open, box.failed, box.mayRecord(), host.resources.configuration.orientation)
        if (now == shown) return
        shown = now
        val screen = host.resources.configuration
        val wide = screen.screenWidthDp > screen.screenHeightDp
        halves.removeAllViews()
        halves.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        for ((i, half) in listOf(speaker(), microphone()).withIndex()) halves.addView(half, with(kit) {
            if (wide) weighted(ViewGroup.LayoutParams.MATCH_PARENT).apply { if (i > 0) marginStart = dp(12) }
            else fill().apply { if (i > 0) topMargin = dp(12) }
        })
    }

    private fun speaker() = half(
        if (box.loud) R.drawable.ic_volume_up else R.drawable.ic_volume_off, Texts.SOUND_SPEAKER,
        when {
            !box.playing -> Texts.SOUND_SPEAKER_IDLE
            box.loud -> Texts.SOUND_PLAYING
            else -> Texts.SOUND_MUTED
        }, { box.speakerLevel }, if (box.loud) Texts.SOUND_MUTE else Texts.SOUND_UNMUTE, !box.loud,
    ) {
        box.loud = !box.loud
        refresh()
    }

    private fun microphone(): View {
        val allowed = box.mayRecord()
        return half(
            if (box.open && allowed) R.drawable.ic_mic else R.drawable.ic_mic_off, Texts.SOUND_MICROPHONE,
            when {
                !allowed -> Texts.SOUND_MIC_WHY
                box.failed -> Texts.SOUND_MIC_FAILED
                !box.open -> Texts.SOUND_MIC_OFF
                box.recording -> Texts.SOUND_MIC_ON
                else -> Texts.SOUND_MIC_IDLE
            }, { box.microphoneLevel },
            when {
                !allowed -> Texts.SOUND_MIC_ALLOW
                box.failed -> Texts.CAMERA_RETRY
                box.open -> Texts.SOUND_MIC_CLOSE
                else -> Texts.SOUND_MIC_OPEN
            }, !allowed || box.failed || !box.open,
        ) {
            when {
                !allowed -> ask()
                box.failed -> box.retry()
                else -> box.open = !box.open
            }
            refresh()
        }
    }

    private fun half(icon: Int, title: String, state: String, level: () -> Float, label: String, main: Boolean, onTap: () -> Unit) = with(kit) {
        val name = text(title, 22f, bold = true).at(wrap()).apply { isAccessibilityHeading = true }
        // On a small screen both halves shall fit without scrolling.
        val head = if (host.resources.configuration.screenHeightDp < 700) arrayOf<View>(row(icon(icon, color.text, 32), name, gap = 10).at(wrap()))
        else arrayOf(icon(icon, color.text, 48), name)
        column(
            *head,
            text(state, 15f, color.faint).apply { gravity = Gravity.CENTER },
            Meter(level).at(LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12))),
            button(label, if (main) Kit.Look.MAIN else Kit.Look.SOFT, onClick = onTap).at(wrap()).apply {
                // The soft look has the colour of what it lies on here.
                if (!main) background = pressable(color.background, 24, color.text)
            },
            gap = 12,
        ).pad(22, 18).apply {
            gravity = Gravity.CENTER
            background = shape(color.card, 28)
        }
    }

    /** How loud it is, as a bar. What it shows is also said in words above it, so a screen reader passes it by. */
    private inner class Meter(private val level: () -> Float) : View(host) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var shown = 0f

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(c: Canvas) {
            val r = height / 2f
            paint.color = kit.color.background
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
            // Up at once and slowly down, so that the eye can follow.
            shown = maxOf(level(), shown * 0.9f)
            if (shown > 0.02f) {
                paint.color = kit.color.accent
                c.drawRoundRect(0f, 0f, maxOf(height.toFloat(), width * shown), height.toFloat(), r, r, paint)
            }
            if (box.playing || box.recording || shown > 0.02f) postInvalidateDelayed(40)
        }
    }

    private fun ask() {
        // After a second no Android stops asking, and then only its settings help.
        if (host.store.askedMicrophone && !host.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            host.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", host.packageName, null)))
        } else {
            host.store.askedMicrophone = true
            host.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 5)
        }
    }

    /** The loudspeaker goes on out of sight. The microphone doesn't. */
    override fun release() {
        box.seen = false
        host.volumeControlStream = AudioManager.USE_DEFAULT_STREAM_TYPE
    }
}
