// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import app.plugas.R
import app.plugas.core.Category
import app.plugas.core.DeviceKind

/**
 * The colours of one category. [ink] is readable on [fill] and [lift], [deep] on white and [pale],
 * [glow] on black. Checked for a contrast of at least 4.5 to 1.
 */
enum class Tone(val fill: Int, val ink: Int, val lift: Int, val deep: Int, val pale: Int, val glow: Int) {
    CONTROL(rgb(0x2450F0), WHITE, rgb(0x3A62FA), rgb(0x2450F0), rgb(0xE4E9FF), rgb(0x8FA8FF)),
    STORAGE(rgb(0xFF8A1F), rgb(0x221100), rgb(0xFFA04A), rgb(0x8A3F00), rgb(0xFFEBD6), rgb(0xFFA64D)),
    MEDIA(rgb(0xE0245E), WHITE, rgb(0xC2184C), rgb(0xB3123F), rgb(0xFFE1EA), rgb(0xFF7A9F)),
    MUSIC(rgb(0x7A2FF0), WHITE, rgb(0x6A1FDB), rgb(0x5A17C8), rgb(0xEEE2FF), rgb(0xB794FF)),
    DEVELOP(rgb(0x0B7F3E), WHITE, rgb(0x096A33), rgb(0x0B6B35), rgb(0xDCF5E6), rgb(0x4CCB84)),
    SECURITY(rgb(0xFFC61A), rgb(0x221B00), rgb(0xFFD75A), rgb(0x5C4600), rgb(0xFFF2C4), rgb(0xFFD34D));

    companion object {
        fun of(category: Category) = valueOf(category.name)
        fun of(kind: DeviceKind) = of(kind.category)
    }
}

private const val WHITE = -1
private const val BLACK = 0xFF111318.toInt()
private fun rgb(v: Int) = v or (0xFF shl 24)

/** The colours of one screen, by what they are for. */
class Palette private constructor(
    /** True if the background needs light signs in the status bar. */
    val isDark: Boolean,
    val background: Int,
    val card: Int,
    /** A step further than [card], for something on a card. */
    val inset: Int,
    val text: Int,
    val faint: Int,
    /** The main button and what is written on it. */
    val accent: Int,
    val onAccent: Int,
    /** The other buttons. */
    val soft: Int,
    val onSoft: Int,
    val good: Int,
    val danger: Int,
    /** The block for the phone's own state, and for notices that must not be missed. */
    val block: Int,
) {
    companion object {
        fun isNight(context: Context) =
            context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

        /** Black on white, or the other way round, with the category's colour for what can be pressed. */
        fun plain(night: Boolean, tone: Tone = Tone.CONTROL) = if (night) Palette(
            isDark = true, background = rgb(0x0E1014), card = rgb(0x1B1F27), inset = rgb(0x272C36),
            text = rgb(0xF4F6FA), faint = rgb(0xA7AFBD), accent = tone.fill, onAccent = tone.ink,
            soft = rgb(0x272C36), onSoft = tone.glow, good = rgb(0x3DDC84), danger = rgb(0xFFB4AB), block = rgb(0x1B1F27),
        ) else Palette(
            isDark = false, background = WHITE, card = rgb(0xF1F3F7), inset = rgb(0xE2E6EE),
            text = BLACK, faint = rgb(0x5B6270), accent = tone.fill, onAccent = tone.ink,
            soft = tone.pale, onSoft = tone.deep, good = rgb(0x0B7F3E), danger = rgb(0xB3261E), block = BLACK,
        )

        /** The whole screen in the category's colour, for a device in use. At night it stays dark. */
        fun full(night: Boolean, tone: Tone) = if (night) Palette(
            isDark = true, background = rgb(0x0E1014), card = rgb(0x1B1F27), inset = rgb(0x313845),
            text = rgb(0xF4F6FA), faint = rgb(0xC6CCD8), accent = rgb(0xF4F6FA), onAccent = BLACK,
            soft = rgb(0x272C36), onSoft = rgb(0xF4F6FA), good = rgb(0x3DDC84), danger = rgb(0xFFB4AB), block = rgb(0x272C36),
        ) else Palette(
            isDark = tone.ink == WHITE, background = tone.fill, card = tone.lift, inset = tone.fill,
            text = tone.ink, faint = tone.ink, accent = WHITE, onAccent = tone.deep,
            soft = tone.lift, onSoft = tone.ink, good = tone.ink, danger = tone.ink, block = BLACK,
        )
    }
}

/** Small building blocks, so that screens read as a description of what is on them. */
class Kit(val context: Context, val color: Palette) {
    private val density = context.resources.displayMetrics.density

    fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    fun shape(fill: Int, radius: Int = RADIUS): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
    }

    fun outline(line: Int, radius: Int): GradientDrawable = shape(0, radius).apply { setStroke(dp(2), line) }

    fun pressable(fill: Int, radius: Int = RADIUS, ink: Int = color.text): Drawable =
        RippleDrawable(ColorStateList.valueOf(ink and 0x00FFFFFF or 0x33000000), shape(fill, radius), shape(-1, radius))

    fun text(value: CharSequence, size: Float = 15f, tint: Int = color.text, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(tint)
            setLineSpacing(0f, 1.12f)
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, if (size >= 20) 800 else 700, false)
        }

    fun icon(id: Int, tint: Int, size: Int = 24) = ImageView(context).apply {
        setImageResource(id)
        imageTintList = ColorStateList.valueOf(tint)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    /** An icon on a rounded square, the way devices are shown in lists. */
    fun chip(id: Int, fill: Int, ink: Int, size: Int = 48, sign: Int = size * 26 / 48) = FrameLayout(context).apply {
        addView(icon(id, ink), FrameLayout.LayoutParams(dp(sign), dp(sign), Gravity.CENTER))
        background = shape(fill, size / 3)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    fun column(vararg children: View, gap: Int = 0) = stack(LinearLayout.VERTICAL, children, gap)

    fun row(vararg children: View, gap: Int = 0) =
        stack(LinearLayout.HORIZONTAL, children, gap).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun stack(direction: Int, children: Array<out View>, gap: Int) = LinearLayout(context).apply {
        orientation = direction
        isBaselineAligned = false
        for ((i, child) in children.withIndex()) {
            val p = child.layoutParams as? LinearLayout.LayoutParams
                ?: if (direction == LinearLayout.VERTICAL) matchWide() else wrap()
            if (i > 0) if (direction == LinearLayout.VERTICAL) p.topMargin += dp(gap) else p.marginStart += dp(gap)
            addView(child, p)
        }
    }

    fun matchWide() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    fun wrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    fun weighted(height: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 1f) =
        LinearLayout.LayoutParams(0, height, weight)

    fun fill() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)

    fun <T : View> T.pad(h: Int, v: Int = h): T = apply { setPadding(dp(h), dp(v), dp(h), dp(v)) }

    fun <T : View> T.at(params: LinearLayout.LayoutParams): T = apply { layoutParams = params }

    fun card(vararg children: View, fill: Int = color.card, gap: Int = 8) =
        column(*children, gap = gap).pad(20, 18).apply { background = shape(fill) }

    /** Small grey line above a group. */
    fun heading(value: String) = text(value, 14f, color.faint, bold = true).pad(4, 0).apply { isAccessibilityHeading = true }

    enum class Look { MAIN, SOFT, PLAIN }

    fun button(label: String, look: Look = Look.SOFT, icon: Int = 0, onClick: () -> Unit): View {
        val (fill, ink) = when (look) {
            Look.MAIN -> color.accent to color.onAccent
            Look.SOFT -> color.soft to color.onSoft
            Look.PLAIN -> color.card to color.text
        }
        val title = text(label, 15f, ink, bold = true).apply {
            maxLines = 2
            gravity = Gravity.CENTER
            ellipsize = TextUtils.TruncateAt.END
        }
        val content = if (icon == 0) row(title) else row(icon(icon, ink, 20), title, gap = 8)
        return content.apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            pad(18, 8)
            background = pressable(fill, 24, ink)
            tappable(label, onClick)
        }
    }

    /** A switch in the colours of this screen. */
    fun switch(label: String, on: Boolean, tint: Int = color.accent) = Switch(context).apply {
        text = label
        textSize = 15f
        setTextColor(color.text)
        minHeight = dp(48)
        isChecked = on
        val checked = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(checked, intArrayOf(tint, color.faint))
        trackTintList = ColorStateList(checked, intArrayOf(tint and 0x00FFFFFF or 0x80000000.toInt(), color.faint and 0x00FFFFFF or 0x55000000))
    }

    fun iconButton(id: Int, label: String, tint: Int = color.text, fill: Int = 0, onClick: () -> Unit): View =
        FrameLayout(context).apply {
            addView(icon(id, tint), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            background = pressable(fill, 24, tint)
            tappable(label, onClick)
        }

    /** Makes a group one thing for the finger and for the screen reader, which then says [label]. */
    fun <T : View> T.tappable(label: String, onClick: () -> Unit): T = apply {
        contentDescription = label
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
            }
        }
    }

    /** Name of the screen with the way back, and maybe something at the end. */
    fun header(title: String, vararg end: View, onBack: () -> Unit) = row(
        // The arrow itself, not the area around it, lines up with the content below.
        iconButton(R.drawable.ic_arrow_back, Texts.BACK, onClick = onBack).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = -dp(12) },
        text(title, 21f, bold = true).at(weighted()).apply { isAccessibilityHeading = true },
        *end,
        gap = 4,
    )

    fun space(height: Int) = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(height))
    }

    companion object {
        const val RADIUS = 28
        /** Space between the edge of the screen and what is on it. */
        const val EDGE = 20
    }
}

fun iconOf(kind: DeviceKind): Int = icons.getValue(kind)

fun iconOf(category: Category): Int = iconOf(DeviceKind.values().first { it.category == category && it != DeviceKind.KEYBOARD })

private val icons = mapOf(
    DeviceKind.KEYBOARD to R.drawable.ic_keyboard,
    DeviceKind.MOUSE to R.drawable.ic_mouse,
    DeviceKind.GAMEPAD to R.drawable.ic_stadia_controller,
    DeviceKind.TOUCHSCREEN to R.drawable.ic_touch_app,
    DeviceKind.SCANNER to R.drawable.ic_barcode_scanner,
    DeviceKind.PEN to R.drawable.ic_draw,
    DeviceKind.WHEEL to R.drawable.ic_steering,
    DeviceKind.DIAL to R.drawable.ic_dial,
    DeviceKind.GPS to R.drawable.ic_satellite,
    DeviceKind.REMOTE to R.drawable.ic_remote,
    DeviceKind.BEACON to R.drawable.ic_beacon,
    DeviceKind.DISK to R.drawable.ic_hard_drive,
    DeviceKind.CDROM to R.drawable.ic_album,
    DeviceKind.SERIAL to R.drawable.ic_terminal,
    DeviceKind.NETWORK to R.drawable.ic_lan,
    DeviceKind.MIDI to R.drawable.ic_piano,
    DeviceKind.SCREEN to R.drawable.ic_tv,
    DeviceKind.DISPLAY to R.drawable.ic_display,
    DeviceKind.SOUND_CARD to R.drawable.ic_graphic_eq,
    DeviceKind.WEBCAM to R.drawable.ic_videocam,
    DeviceKind.SECURITY_KEY to R.drawable.ic_key,
    DeviceKind.SMART_CARD to R.drawable.ic_card,
    DeviceKind.SENSORS to R.drawable.ic_sensors,
    DeviceKind.NFC_TAG to R.drawable.ic_contactless,
    DeviceKind.PRINTER to R.drawable.ic_print,
)
