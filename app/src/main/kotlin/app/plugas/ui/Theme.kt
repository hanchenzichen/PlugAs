// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.plugas.R
import app.plugas.core.DeviceKind

/** Colours follow the phone's wallpaper from Android 12 on, with a fixed set before that. */
class Palette(context: Context) {
    private val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    val isNight = night

    private val pick: (Int, Int, Long, Long) -> Int = { light, dark, plainLight, plainDark ->
        when {
            Build.VERSION.SDK_INT >= 31 -> context.getColor(if (night) dark else light)
            night -> plainDark.toInt()
            else -> plainLight.toInt()
        }
    }

    val background = pick(android.R.color.system_neutral1_50, android.R.color.system_neutral1_900, 0xFFF6F8F6, 0xFF141816)
    val card = pick(android.R.color.system_neutral1_0, android.R.color.system_neutral1_800, 0xFFFFFFFF, 0xFF222826)
    val inset = pick(android.R.color.system_neutral2_100, android.R.color.system_neutral2_700, 0xFFE7ECE9, 0xFF323A37)
    val text = pick(android.R.color.system_neutral1_900, android.R.color.system_neutral1_50, 0xFF171D1A, 0xFFEDF2EF)
    val faint = pick(android.R.color.system_neutral2_600, android.R.color.system_neutral2_300, 0xFF56605B, 0xFFB4BEB9)
    val accent = pick(android.R.color.system_accent1_600, android.R.color.system_accent1_200, 0xFF1F6F5C, 0xFF8FD6C1)
    val onAccent = pick(android.R.color.system_accent1_0, android.R.color.system_accent1_800, 0xFFFFFFFF, 0xFF00382B)
    val soft = pick(android.R.color.system_accent1_100, android.R.color.system_accent1_700, 0xFFD3EBE3, 0xFF23564A)
    val onSoft = pick(android.R.color.system_accent1_900, android.R.color.system_accent1_100, 0xFF00201A, 0xFFD3EBE3)

    // Warnings keep their meaning whatever the wallpaper is.
    val warn = if (night) 0xFF4A3B12.toInt() else 0xFFFFEFC7.toInt()
    val onWarn = if (night) 0xFFFFE3A3.toInt() else 0xFF4D3800.toInt()
    val danger = if (night) 0xFFFFB4AB.toInt() else 0xFFB3261E.toInt()
    val good = if (night) 0xFF8CD9A0.toInt() else 0xFF1E7B3A.toInt()
}

/** Small building blocks, so that screens read as a description of what is on them. */
class Kit(val context: Context) {
    val color = Palette(context)
    private val density = context.resources.displayMetrics.density

    fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    fun shape(fill: Int, radius: Int = 20): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
    }

    fun pressable(fill: Int, radius: Int = 20): Drawable =
        RippleDrawable(ColorStateList.valueOf(color.faint and 0x00FFFFFF or 0x33000000), shape(fill, radius), null)

    fun text(value: CharSequence, size: Float = 15f, tint: Int = color.text, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(tint)
            setLineSpacing(0f, 1.15f)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    fun icon(id: Int, tint: Int, size: Int = 24) = ImageView(context).apply {
        setImageResource(id)
        imageTintList = ColorStateList.valueOf(tint)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    fun column(vararg children: View, gap: Int = 0) = stack(LinearLayout.VERTICAL, children, gap)

    fun row(vararg children: View, gap: Int = 0) =
        stack(LinearLayout.HORIZONTAL, children, gap).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun stack(direction: Int, children: Array<out View>, gap: Int) = LinearLayout(context).apply {
        orientation = direction
        for ((i, child) in children.withIndex()) {
            val p = child.layoutParams as? LinearLayout.LayoutParams
                ?: if (direction == LinearLayout.VERTICAL) matchWide() else wrap()
            if (i > 0) if (direction == LinearLayout.VERTICAL) p.topMargin += dp(gap) else p.marginStart += dp(gap)
            addView(child, p)
        }
    }

    fun matchWide() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    fun wrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    fun weighted(height: Int = ViewGroup.LayoutParams.WRAP_CONTENT) = LinearLayout.LayoutParams(0, height, 1f)

    fun fill() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)

    fun <T : View> T.pad(h: Int, v: Int = h): T = apply { setPadding(dp(h), dp(v), dp(h), dp(v)) }

    fun <T : View> T.at(params: LinearLayout.LayoutParams): T = apply { layoutParams = params }

    fun card(vararg children: View, fill: Int = color.card, gap: Int = 8) =
        column(*children, gap = gap).pad(18, 16).apply { background = shape(fill) }

    enum class Look { MAIN, SOFT, PLAIN }

    fun button(label: String, look: Look = Look.SOFT, icon: Int = 0, onClick: () -> Unit): View {
        val (fill, ink) = when (look) {
            Look.MAIN -> color.accent to color.onAccent
            Look.SOFT -> color.soft to color.onSoft
            Look.PLAIN -> color.inset to color.text
        }
        val title = text(label, 15f, ink, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val content = if (icon == 0) row(title) else row(icon(icon, ink, 20), title, gap = 8)
        return content.apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            pad(16, 8)
            background = pressable(fill, 24)
            contentDescription = label
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    fun iconButton(id: Int, label: String, tint: Int = color.text, onClick: () -> Unit): View =
        FrameLayout(context).apply {
            addView(icon(id, tint), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            background = pressable(0, 24)
            contentDescription = label
            setOnClickListener { onClick() }
        }

    fun pill(value: String, fill: Int, ink: Int) = text(value, 12f, ink, bold = true).apply {
        pad(10, 4)
        background = shape(fill, 12)
        layoutParams = wrap()
    }

    fun space(height: Int) = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(height))
    }
}

fun iconOf(kind: DeviceKind): Int = icons.getValue(kind)

private val icons = mapOf(
    DeviceKind.KEYBOARD to R.drawable.ic_keyboard,
    DeviceKind.MOUSE to R.drawable.ic_mouse,
    DeviceKind.GAMEPAD to R.drawable.ic_stadia_controller,
    DeviceKind.TOUCHSCREEN to R.drawable.ic_touch_app,
    DeviceKind.SCANNER to R.drawable.ic_barcode_scanner,
    DeviceKind.DISK to R.drawable.ic_hard_drive,
    DeviceKind.CDROM to R.drawable.ic_album,
    DeviceKind.SERIAL to R.drawable.ic_terminal,
    DeviceKind.NETWORK to R.drawable.ic_lan,
    DeviceKind.MIDI to R.drawable.ic_piano,
    DeviceKind.SOUND_CARD to R.drawable.ic_graphic_eq,
    DeviceKind.WEBCAM to R.drawable.ic_videocam,
    DeviceKind.SECURITY_KEY to R.drawable.ic_key,
    DeviceKind.SMART_CARD to R.drawable.ic_contactless,
    DeviceKind.PRINTER to R.drawable.ic_print,
)
