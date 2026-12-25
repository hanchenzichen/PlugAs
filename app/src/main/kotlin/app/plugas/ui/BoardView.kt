// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import app.plugas.core.Key
import app.plugas.core.KeysDown
import app.plugas.core.Layout
import app.plugas.core.Mod

/**
 * A whole computer keyboard. A key stays down as long as the finger is on it, so games and shortcuts
 * work as on a real one. With Fn held, some keys do something else and say so.
 */
@SuppressLint("ViewConstructor")
class BoardView(
    context: Context, private val kit: Kit, private val layout: Layout,
    private val send: (ByteArray) -> Unit,
    /** Null if no mouse is plugged in, and then Fn and space have nothing to switch to. */
    private val toMouse: (() -> Unit)?,
) : View(context) {
    private class Cap(
        val label: String, val usage: Int = 0, val modifier: Int = 0, val size: Float = 1f,
        val fnLabel: String = "", val fnUsage: Int = 0, val fnModifier: Int = 0, val isFn: Boolean = false, val isMouse: Boolean = false,
    ) {
        val at = RectF()
    }

    /** What a finger did when it landed, to be taken back when it lifts. */
    private class Hold(val cap: Cap, val usage: Int, val modifier: Int)

    private val rows: List<List<Cap>> = build()
    private val state = KeysDown()
    private val fingers = HashMap<Int, Hold>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
    }
    private val fn: Boolean get() = fingers.values.any { it.cap.isFn }

    init {
        contentDescription = Texts.BOARD
    }

    private fun build(): List<List<Cap>> {
        fun plain(usage: Int, size: Float = 1f) = Cap(face(usage), usage, size = size)
        // Where a country has one more key next to the left Shift, that Shift is shorter.
        val extra = layout.faces[EXTRA] != null
        return listOf(
            listOf(Cap("Esc", Key.ESC)) + (0 until 12).map { Cap("F${it + 1}", Key.F1 + it) } + listOf(
                Cap("PrtSc", Key.PRINT_SCREEN, fnLabel = "Ins", fnUsage = Key.INSERT),
                Cap("Del", Key.DELETE, fnLabel = "Ctrl Alt Del", fnUsage = Key.DELETE, fnModifier = Mod.CTRL or Mod.ALT),
            ),
            listOf(plain(0x35)) + (0x1E..0x27).map { plain(it) } + listOf(plain(0x2D), plain(0x2E), Cap("⌫", Key.BACKSPACE, size = 2f)),
            listOf(Cap("Tab", Key.TAB, size = 1.5f)) + LETTERS[0].map { plain(it) } + listOf(plain(0x2F), plain(0x30), plain(0x31, 1.5f)),
            listOf(Cap("Caps", Key.CAPS_LOCK, size = 1.75f)) + LETTERS[1].map { plain(it) } + listOf(plain(0x33), plain(0x34), Cap("Enter", Key.ENTER, size = 2.25f)),
            listOf(Cap("Shift", modifier = Mod.SHIFT, size = if (extra) 1.25f else 2.25f)) + (if (extra) listOf(plain(EXTRA)) else emptyList()) +
                LETTERS[2].map { plain(it) } + listOf(plain(0x36), plain(0x37), plain(0x38)) + listOf(
                    Cap("Shift", modifier = Mod.SHIFT, size = 1.25f),
                    Cap("↑", Key.UP, size = 0.75f, fnLabel = "PgUp", fnUsage = Key.PAGE_UP),
                    Cap("☰", Key.MENU, size = 0.75f),
                ),
            listOf(
                Cap("Ctrl", modifier = Mod.CTRL, size = 1.25f), Cap("Fn", size = 1f, isFn = true), Cap("Win", modifier = Mod.GUI, size = 1.25f),
                Cap("Alt", modifier = Mod.ALT, size = 1.25f),
                Cap(if (toMouse != null) Texts.FN_SPACE else "", Key.SPACE, size = 5.75f, fnLabel = if (toMouse != null) Texts.TO_MOUSE else "", isMouse = toMouse != null),
                Cap("AltGr", modifier = Mod.ALT_GR, size = 1.25f),
                Cap("←", Key.LEFT, size = 1.0833f, fnLabel = "Home", fnUsage = Key.HOME), Cap("↓", Key.DOWN, size = 1.0833f, fnLabel = "PgDn", fnUsage = Key.PAGE_DOWN),
                Cap("→", Key.RIGHT, size = 1.0833f, fnLabel = "End", fnUsage = Key.END),
            ),
        )
    }

    /** Letters as on a real key, everything else with what Shift makes of it. */
    private fun face(usage: Int): String {
        val both = layout.faces[usage].orEmpty()
        return if (both.length == 2 && both[0].isLetter() && both[0].uppercaseChar() == both[1]) both.substring(1) else both.toList().joinToString(" ")
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val gap = kit.dp(3).toFloat()
        val high = h.toFloat() / rows.size
        for ((r, row) in rows.withIndex()) {
            val unit = w / row.map { it.size }.sum()
            var x = 0f
            for (cap in row) {
                cap.at.set(x + gap / 2, r * high + gap / 2, x + cap.size * unit - gap / 2, (r + 1) * high - gap / 2)
                x += cap.size * unit
            }
        }
    }

    override fun onDraw(c: Canvas) {
        val r = kit.dp(9).toFloat()
        val fn = fn
        for (cap in rows.flatten()) {
            val down = fingers.values.any { it.cap === cap } || cap.modifier != 0 && state.modifiers and cap.modifier != 0
            val other = fn && cap.fnLabel.isNotEmpty()
            paint.color = if (down) kit.color.accent else if (other) kit.color.block else kit.color.card
            c.drawRoundRect(cap.at, r, r, paint)
            val label = if (other) cap.fnLabel else cap.label
            if (label.isEmpty()) continue
            paint.color = if (down) kit.color.onAccent else if (other) -1 else kit.color.text
            paint.textSize = minOf(cap.at.height() * 0.42f, kit.dp(19).toFloat()) * if (label.length > 3) 0.75f else 1f
            val room = (cap.at.width() - kit.dp(4)) / paint.measureText(label)
            if (room < 1) paint.textSize *= room
            c.drawText(label, cap.at.centerX(), cap.at.centerY() + paint.textSize * 0.35f, paint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                val x = e.getX(i)
                val y = e.getY(i)
                rows.flatten().firstOrNull { it.at.contains(x, y) }?.let { press(e.getPointerId(i), it) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> lift(e.getPointerId(i))
            MotionEvent.ACTION_CANCEL -> release()
        }
        invalidate()
        return true
    }

    private fun press(finger: Int, cap: Cap) {
        val other = fn && cap.fnLabel.isNotEmpty()
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (other && cap.isMouse) {
            release()
            toMouse?.invoke()
            return
        }
        val hold = Hold(cap, if (other) cap.fnUsage else cap.usage, if (other) cap.fnModifier else cap.modifier)
        // The same key under a second finger is down already.
        if (hold.usage != 0 && fingers.values.any { it.usage == hold.usage }) return
        fingers[finger] = hold
        if (hold.modifier != 0) send(state.pressModifier(hold.modifier))
        if (hold.usage != 0) send(state.press(hold.usage))
    }

    private fun lift(finger: Int) {
        val hold = fingers.remove(finger) ?: return
        if (hold.usage != 0) send(state.lift(hold.usage))
        // Two Shift keys are one for the computer, so it stays down until both are free.
        if (hold.modifier != 0 && fingers.values.none { it.modifier == hold.modifier }) send(state.liftModifier(hold.modifier))
    }

    fun release() {
        fingers.clear()
        send(state.clear())
        invalidate()
    }

    private companion object {
        /** The key left of Z that most of Europe has and America doesn't. */
        const val EXTRA = 0x64
        val LETTERS = listOf(
            listOf(0x14, 0x1A, 0x08, 0x15, 0x17, 0x1C, 0x18, 0x0C, 0x12, 0x13),
            listOf(0x04, 0x16, 0x07, 0x09, 0x0A, 0x0B, 0x0D, 0x0E, 0x0F),
            listOf(0x1D, 0x1B, 0x06, 0x19, 0x05, 0x11, 0x10),
        )
    }
}
