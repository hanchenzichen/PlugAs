// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import app.plugas.core.DeviceKind
import app.plugas.core.GamepadState
import app.plugas.core.HidDescriptors
import app.plugas.core.Midi
import app.plugas.core.MouseReport
import app.plugas.core.TouchState
import kotlin.collections.ArrayDeque
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** Text drawn by hand grows with the phone's setting like any other. */
private fun View.sp(size: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, resources.displayMetrics)

/** Motion is for three things only, and for none if the user turned animations off. */
val motionAllowed: Boolean get() = ValueAnimator.areAnimatorsEnabled()

/** A phone and a computer with a cable between them, which lights up once the computer has answered. */
@SuppressLint("ViewConstructor")
class CableView(context: Context, private val ink: Int, private val live: Int, private val idle: Int) : View(context) {
    private var reach = 0f
    private var animator: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** From dark to lit it runs along the cable; the way back needs no show. */
    var lit = false
        set(value) {
            if (field == value) return
            field = value
            animator?.cancel()
            if (value && isAttachedToWindow && motionAllowed) {
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 300
                    addUpdateListener { reach = it.animatedValue as Float; invalidate() }
                    start()
                }
            } else {
                reach = if (value) 1f else 0f
                invalidate()
            }
        }

    override fun onDetachedFromWindow() {
        animator?.end()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        // Drawn on a field of 80 by 48.
        val u = min(width / 80f, height / 48f)
        c.save()
        c.translate((width - 80 * u) / 2, (height - 48 * u) / 2)
        c.scale(u, u)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = ink
        c.drawRoundRect(2f, 2f, 26f, 46f, 6f, 6f, paint)
        c.drawRoundRect(44f, 8f, 74f, 32f, 4f, 4f, paint)
        c.drawLine(40f, 40f, 78f, 40f, paint)
        paint.strokeWidth = 4f
        paint.color = idle
        c.drawLine(28f, 22f, 42f, 22f, paint)
        if (reach > 0) {
            paint.color = live
            c.drawLine(28f, 22f, 28f + 14f * reach, 22f, paint)
        }
        c.restore()
    }
}

/** A button that reports both press and release, unlike a normal click. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class HoldButton(context: Context, kit: Kit, label: String, main: Boolean, private val onHold: (Boolean) -> Unit) : TextView(context) {
    init {
        text = label
        gravity = Gravity.CENTER
        textSize = 17f
        maxLines = 1
        setPadding(kit.dp(6), 0, kit.dp(6), 0)
        // Large letters on a small phone rather get smaller than cut off.
        setAutoSizeTextTypeUniformWithConfiguration(10, 17, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        typeface = Typeface.create(Typeface.DEFAULT, 700, false)
        setTextColor(if (main) kit.color.onAccent else kit.color.onSoft)
        background = kit.shape(if (main) kit.color.accent else kit.color.soft)
        // A screen reader can't hold, so its double tap is a whole click.
        setOnClickListener {
            hold(true)
            hold(false)
        }
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> hold(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> hold(false)
            }
            true
        }
    }

    private fun hold(down: Boolean) {
        alpha = if (down) 0.75f else 1f
        val size = if (down && motionAllowed) 0.96f else 1f
        if (motionAllowed) animate().scaleX(size).scaleY(size).setDuration(80) else { scaleX = 1f; scaleY = 1f }
        onHold(down)
    }
}

/**
 * Touchpad gestures: one finger moves, a tap clicks, two fingers scroll, a two-finger tap is a right
 * click, and a tap followed by a drag holds the left button. The lane at the right edge is a wheel
 * for one finger.
 */
@SuppressLint("ViewConstructor")
class TouchPad(context: Context, private val kit: Kit, private val hints: Boolean = true, private val send: (ByteArray) -> Unit) : View(context) {
    var speed = 50
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var buttons = 0
    private var lastX = 0f
    private var lastY = 0f
    private var travelled = 0f
    private var restX = 0f
    private var restY = 0f
    private var restWheel = 0f
    private var restPan = 0f
    private var fingers = 0
    private var downAt = 0L
    private var tappedAt = 0L
    private var dragging = false
    private var scrolling = false
    private val lane get() = kit.dp(44).toFloat()

    /** The last places of the finger, x and y in turn, newest first. */
    private val trail = ArrayDeque<Float>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    init {
        background = kit.shape(kit.color.card, 36)
        contentDescription = Texts.PAD + ". " + Texts.PAD_HINT + ". " + Texts.PAD_HINT_2
    }

    fun button(bit: Int, down: Boolean) {
        val next = if (down) buttons or bit else buttons and bit.inv()
        if (next == buttons) return
        buttons = next
        send(MouseReport.of(buttons))
    }

    fun release() {
        buttons = 0
        dragging = false
        trail.clear()
        invalidate()
        send(MouseReport.of(0))
    }

    override fun onDraw(canvas: Canvas) {
        paint.color = kit.color.faint
        paint.textSize = sp(13f)
        paint.style = Paint.Style.FILL
        paint.alpha = if (scrolling) 90 else 40
        val r = lane / 2 - kit.dp(8)
        canvas.drawRoundRect(width - lane + kit.dp(4), kit.dp(28).toFloat(), width - kit.dp(12).toFloat(), height - kit.dp(28).toFloat(), r, r, paint)
        paint.alpha = 255
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = kit.dp(2).toFloat()
        val x = width - lane / 2 - kit.dp(4)
        val a = kit.dp(5).toFloat()
        for ((y, up) in listOf(kit.dp(46).toFloat() to -1, height - kit.dp(46).toFloat() to 1)) {
            canvas.drawLine(x - a, y - a / 2 * up, x, y + a / 2 * up, paint)
            canvas.drawLine(x, y + a / 2 * up, x + a, y - a / 2 * up, paint)
        }
        paint.style = Paint.Style.FILL
        if (hints) {
            // Long lines in large type would run over the edge.
            val widest = maxOf(paint.measureText(Texts.PAD_HINT), paint.measureText(Texts.PAD_HINT_2))
            if (widest > (width - lane) * 0.9f) paint.textSize *= (width - lane) * 0.9f / widest
            val middle = (width - lane) / 2
            canvas.drawText(Texts.PAD_HINT, middle, height - kit.dp(18) - paint.textSize * 1.6f, paint)
            canvas.drawText(Texts.PAD_HINT_2, middle, height - kit.dp(18).toFloat(), paint)
        }
        val spots = trail.chunked(2)
        for ((i, p) in spots.withIndex().reversed()) {
            paint.color = kit.color.text
            paint.alpha = if (i == 0) 40 else 150 - i * 20
            canvas.drawCircle(p[0], p[1], kit.dp(if (i == 0) 44 else 9 - i).toFloat(), paint)
            if (i > 0) continue
            paint.alpha = 255
            canvas.drawCircle(p[0], p[1], kit.dp(20).toFloat(), paint)
        }
        paint.alpha = 255
    }

    private fun follow(e: MotionEvent) {
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            trail.clear()
        } else {
            val far = trail.size < 2 || hypot(e.x - trail[0], e.y - trail[1]) > kit.dp(14)
            if (!far) repeat(2) { trail.removeFirst() }
            trail.addFirst(e.y)
            trail.addFirst(e.x)
            while (trail.size > TRAIL * 2) trail.removeLast()
        }
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        follow(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                fingers = 1
                travelled = 0f
                downAt = e.eventTime
                scrolling = e.x > width - lane
                if (!scrolling && e.eventTime - tappedAt < TAP_MS) {
                    dragging = true
                    button(MouseReport.LEFT, true)
                }
                anchor(e, -1)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                fingers = maxOf(fingers, e.pointerCount)
                anchor(e, -1)
            }
            // The lifted finger is still in the event, so leave it out of the new centre.
            MotionEvent.ACTION_POINTER_UP -> anchor(e, e.actionIndex)
            MotionEvent.ACTION_MOVE -> drag(e)
            MotionEvent.ACTION_UP -> {
                val tap = travelled < slop && e.eventTime - downAt < TAP_MS
                if (dragging) {
                    dragging = false
                    button(MouseReport.LEFT, false)
                    // Two quick taps are a double click: the first was sent at once, this is the second.
                } else if (tap && !scrolling) {
                    click(if (fingers >= 2) MouseReport.RIGHT else MouseReport.LEFT)
                    tappedAt = if (fingers == 1) e.eventTime else 0
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                button(MouseReport.LEFT, false)
            }
        }
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) scrolling = false
        return true
    }

    private fun click(bit: Int) {
        send(MouseReport.of(buttons or bit))
        send(MouseReport.of(buttons and bit.inv()))
    }

    private fun anchor(e: MotionEvent, except: Int) {
        val (x, y) = centre(e, except)
        lastX = x
        lastY = y
    }

    private fun centre(e: MotionEvent, except: Int): Pair<Float, Float> {
        var x = 0f
        var y = 0f
        var n = 0
        for (i in 0 until e.pointerCount) if (i != except) {
            x += e.getX(i)
            y += e.getY(i)
            n++
        }
        return Pair(x / maxOf(n, 1), y / maxOf(n, 1))
    }

    private fun drag(e: MotionEvent) {
        val (x, y) = centre(e, -1)
        val dx = x - lastX
        val dy = y - lastY
        lastX = x
        lastY = y
        travelled += hypot(dx, dy)
        // Small jitter must neither move the pointer nor spoil a tap.
        if (travelled < slop) return
        val density = resources.displayMetrics.density
        if (e.pointerCount >= 2 || scrolling) {
            restWheel += dy / density / SCROLL_STEP
            if (!scrolling) restPan -= dx / density / SCROLL_STEP
            val wheel = restWheel.toInt()
            val pan = restPan.toInt()
            restWheel -= wheel
            restPan -= pan
            if (wheel != 0 || pan != 0) send(MouseReport.of(buttons, wheel = wheel, pan = pan))
            return
        }
        // Fast strokes cover more ground, slow ones stay precise.
        val pace = hypot(dx, dy) / density
        val gain = (0.4f + speed / 40f) * (1f + min(pace / 12f, 1.5f)) / density
        restX += dx * gain
        restY += dy * gain
        val mx = restX.toInt()
        val my = restY.toInt()
        restX -= mx
        restY -= my
        if (mx != 0 || my != 0) MouseReport.move(buttons, mx, my).forEach(send)
    }

    private companion object {
        const val TAP_MS = 220L
        const val SCROLL_STEP = 14f
        const val TRAIL = 6
    }
}

/** A whole gamepad on glass. Every finger is followed on its own, so sticks and buttons mix freely. */
@SuppressLint("ViewConstructor")
class GamepadView(context: Context, private val kit: Kit, private val send: (ByteArray) -> Unit) : View(context) {
    private class Spot(val label: String, val bit: Int, var x: Float = 0f, var y: Float = 0f, var r: Float = 0f)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val spots = listOf(
        Spot("A", 0), Spot("B", 1), Spot("X", 3), Spot("Y", 4), Spot("L1", 6), Spot("R1", 7),
        Spot("L2", 8), Spot("R2", 9), Spot(Texts.PAD_SELECT, 10), Spot(Texts.PAD_START, 11), Spot("L3", 13), Spot("R3", 14),
    )
    private val sticks = arrayOf(Spot("", -1), Spot("", -1))
    private val cross = Spot("", -1)
    private val stickValue = arrayOf(floatArrayOf(0f, 0f), floatArrayOf(0f, 0f))
    /** Finger to what it holds: 0 to 1 a stick, 2 the cross, 10 and up a button. */
    private val grabs = HashMap<Int, Int>()
    private var state = GamepadState()

    init {
        contentDescription = Texts.name(DeviceKind.GAMEPAD)
    }

    fun release() {
        grabs.clear()
        for (s in stickValue) s.fill(0f)
        publish(GamepadState())
    }

    /** The phone itself is the right stick, unless a finger holds that. */
    fun lean(x: Float, y: Float) {
        if (1 in grabs.values) return
        stickValue[1][0] = x
        stickValue[1][1] = y
        publish(state.copy(z = axis(1, 0), rz = axis(1, 1)))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val wide = w > h
        val u = if (wide) min(w / 20f, h / 9.5f) else min(w / 10.6f, h / 17f)
        fun put(label: String, x: Float, y: Float, r: Float = 1f) = spots.first { it.label == label }.let { it.x = x; it.y = y; it.r = r * u }
        fun Spot.put(px: Float, py: Float, pr: Float) { x = px; y = py; r = pr * u }
        val right = w.toFloat()
        val top = if (wide) h / 2f - u * 4.4f else h / 2f - u * 7f
        val row = if (wide) top + u * 4.6f else top + u * 5.4f
        put("L2", u * 1.5f, top + u, 0.95f); put("L1", u * 3.8f, top + u, 0.95f)
        put("R2", right - u * 1.5f, top + u, 0.95f); put("R1", right - u * 3.8f, top + u, 0.95f)
        val face = if (wide) right - u * 3f else right - u * 2.7f
        put("Y", face, row - u * 1.5f, 0.85f); put("A", face, row + u * 1.5f, 0.85f)
        put("X", face - u * 1.6f, row, 0.85f); put("B", face + u * 1.6f, row, 0.85f)
        cross.put(if (wide) u * 3f else u * 2.7f, row, 2.3f)
        val middle = if (wide) top + u else row + u * 3.2f
        put(Texts.PAD_SELECT, w / 2f - u * 1.1f, middle, 0.8f)
        put(Texts.PAD_START, w / 2f + u * 1.1f, middle, 0.8f)
        val low = if (wide) top + u * 6.6f else top + u * 11.6f
        sticks[0].put(if (wide) w / 2f - u * 3f else u * 2.7f, low, 2.1f)
        sticks[1].put(if (wide) w / 2f + u * 3f else right - u * 2.7f, low, 2.1f)
        put("L3", if (wide) w / 2f - u * 3f else w / 2f - u * 1f, if (wide) top + u * 3.6f else low + u * 2.6f, 0.7f)
        put("R3", if (wide) w / 2f + u * 3f else w / 2f + u * 1f, if (wide) top + u * 3.6f else low + u * 2.6f, 0.7f)
    }

    override fun onDraw(c: Canvas) {
        val ink = kit.color
        for ((i, s) in sticks.withIndex()) {
            paint.color = ink.card
            c.drawCircle(s.x, s.y, s.r, paint)
            paint.color = ink.accent
            c.drawCircle(s.x + stickValue[i][0] * s.r * 0.55f, s.y + stickValue[i][1] * s.r * 0.55f, s.r * 0.45f, paint)
        }
        paint.color = ink.card
        c.drawCircle(cross.x, cross.y, cross.r, paint)
        val arm = cross.r * 0.30f
        val len = cross.r * 0.82f
        paint.color = if (state.hat == 0) ink.inset else ink.accent
        c.drawRoundRect(RectF(cross.x - arm, cross.y - len, cross.x + arm, cross.y + len), arm / 2, arm / 2, paint)
        c.drawRoundRect(RectF(cross.x - len, cross.y - arm, cross.x + len, cross.y + arm), arm / 2, arm / 2, paint)
        for (s in spots) {
            val down = state.buttons shr s.bit and 1 == 1
            paint.color = if (down) ink.accent else ink.soft
            c.drawCircle(s.x, s.y, s.r, paint)
            paint.color = if (down) ink.onAccent else ink.onSoft
            paint.textSize = s.r * if (s.label.length > 1) 0.62f else 0.9f
            val room = s.r * 1.6f / paint.measureText(s.label)
            if (room < 1) paint.textSize *= room
            c.drawText(s.label, s.x, s.y + paint.textSize * 0.35f, paint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                grab(e.getX(i), e.getY(i))?.let { grabs[e.getPointerId(i)] = it }
            }
            MotionEvent.ACTION_POINTER_UP -> letGo(e.getPointerId(e.actionIndex))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                release()
                return true
            }
        }
        var hat = 0
        var buttons = 0
        for (i in 0 until e.pointerCount) {
            val x = e.getX(i)
            val y = e.getY(i)
            when (val what = grabs[e.getPointerId(i)] ?: continue) {
                0, 1 -> aim(what, x, y)
                2 -> hat = direction(x - cross.x, y - cross.y)
                else -> buttons = buttons or (1 shl what - 10)
            }
        }
        publish(GamepadState(buttons, hat, axis(0, 0), axis(0, 1), axis(1, 0), axis(1, 1)))
        return true
    }

    private fun grab(x: Float, y: Float): Int? {
        // Small buttons get some margin, because nobody can feel them on glass.
        spots.filter { hypot(x - it.x, y - it.y) < it.r * 1.25f }.minByOrNull { hypot(x - it.x, y - it.y) }?.let { return 10 + it.bit }
        if (hypot(x - cross.x, y - cross.y) < cross.r * 1.15f) return 2
        for ((i, s) in sticks.withIndex()) if (hypot(x - s.x, y - s.y) < s.r * 1.3f) return i
        return null
    }

    private fun letGo(id: Int) {
        val what = grabs.remove(id) ?: return
        if (what < 2) stickValue[what].fill(0f)
    }

    private fun aim(i: Int, x: Float, y: Float) {
        val s = sticks[i]
        var dx = (x - s.x) / s.r
        var dy = (y - s.y) / s.r
        val far = hypot(dx, dy)
        if (far > 1f) {
            dx /= far
            dy /= far
        }
        stickValue[i][0] = dx
        stickValue[i][1] = dy
    }

    private fun axis(stick: Int, i: Int) = (stickValue[stick][i] * 127).roundToInt()

    private fun direction(dx: Float, dy: Float): Int {
        if (hypot(dx, dy) < cross.r * 0.2f) return 0
        val turn = Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble()))
        return ((turn + 360 + 22.5) / 45).toInt() % 8 + 1
    }

    private fun publish(next: GamepadState) {
        if (next == state) return
        state = next
        send(next.report())
        invalidate()
    }
}

/** Two octaves of piano keys that can be played with several fingers, sliding included. */
@SuppressLint("ViewConstructor")
class PianoView(context: Context, private val kit: Kit, private val send: (ByteArray) -> Unit) : View(context) {
    var octave = 5
        private set
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val held = HashMap<Int, Int>()
    private val whites = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val gap get() = kit.dp(2).toFloat()
    private val whiteCount get() = if (width > height) 14 else 8

    init {
        contentDescription = Texts.name(DeviceKind.MIDI)
    }

    fun shift(by: Int) {
        release()
        octave = (octave + by).coerceIn(1, 8)
        invalidate()
    }

    fun release() {
        for (n in held.values.toSet()) send(Midi.noteOff(n))
        held.clear()
        send(Midi.ALL_NOTES_OFF)
        invalidate()
    }

    private fun noteOfWhite(i: Int) = octave * 12 + i / 7 * 12 + whites[i % 7]

    private fun hasBlack(i: Int) = i % 7 != 2 && i % 7 != 6

    override fun onDraw(c: Canvas) {
        val w = width / whiteCount.toFloat()
        val down = held.values.toSet()
        val r = kit.dp(8).toFloat()
        for (i in 0 until whiteCount) {
            paint.color = if (noteOfWhite(i) in down) PRESSED else 0xFFFAFAFA.toInt()
            c.drawRoundRect(RectF(i * w + gap / 2, -r, (i + 1) * w - gap / 2, height.toFloat()), r, r, paint)
        }
        for (i in 0 until whiteCount - 1) if (hasBlack(i)) {
            paint.color = if (noteOfWhite(i) + 1 in down) PRESSED else 0xFF1B1B1B.toInt()
            c.drawRoundRect(RectF((i + 0.68f) * w, -r, (i + 1.32f) * w, height * BLACK), r, r, paint)
        }
    }

    private fun noteAt(x: Float, y: Float): Int? {
        if (x < 0 || x >= width || y < 0 || y > height) return null
        val w = width / whiteCount.toFloat()
        if (y < height * BLACK) {
            val i = (x / w - 0.5f).toInt()
            if (i < whiteCount - 1 && hasBlack(i) && abs(x / w - (i + 1)) < 0.32f) return noteOfWhite(i) + 1
        }
        return noteOfWhite((x / w).toInt().coerceIn(0, whiteCount - 1))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val lifted = when (e.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> e.getPointerId(e.actionIndex)
            else -> -1
        }
        if (e.actionMasked == MotionEvent.ACTION_CANCEL) {
            release()
            return true
        }
        for (i in 0 until e.pointerCount) {
            val id = e.getPointerId(i)
            val note = if (id == lifted) null else noteAt(e.getX(i), e.getY(i))
            val old = held[id]
            if (note == old) continue
            if (old != null) {
                held.remove(id)
                // Another finger may still be on the same key.
                if (old !in held.values) send(Midi.noteOff(old))
            }
            if (note != null) {
                if (note !in held.values) send(Midi.noteOn(note))
                held[id] = note
            }
        }
        invalidate()
        return true
    }

    private companion object {
        const val BLACK = 0.6f

        /** Stands out from white and black keys alike. */
        const val PRESSED = 0xFFFFC61A.toInt()
    }
}

/** Stands for the computer's screen: a finger here is a finger there. */
@SuppressLint("ViewConstructor")
class TouchSurface(context: Context, private val kit: Kit, private val hints: Boolean = true, private val send: (ByteArray) -> Unit) : View(context) {
    /** Keeps the shape of a usual screen, so that a circle stays a circle. Otherwise all of it is used. */
    var wide = true
        set(value) {
            field = value
            release()
            place(width, height)
            invalidate()
        }
    private val area = RectF()
    private var state = TouchState()
    private val fingers = LinkedHashMap<Int, Pair<Float, Float>>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    init {
        contentDescription = Texts.TOUCH_HINT
    }

    fun release() {
        fingers.clear()
        state = TouchState()
        send(TouchState.RELEASE)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = place(w, h)

    private fun place(w: Int, h: Int) {
        val high = if (wide) min(h.toFloat(), w * 9f / 16) else h.toFloat()
        val broad = if (wide) high * 16 / 9 else w.toFloat()
        area.set((w - broad) / 2, (h - high) / 2, (w + broad) / 2, (h + high) / 2)
    }

    override fun onDraw(c: Canvas) {
        val r = kit.dp(20).toFloat()
        paint.color = kit.color.card
        c.drawRoundRect(area, r, r, paint)
        if (hints) {
            paint.color = kit.color.faint
            paint.textSize = sp(14f)
            val broad = paint.measureText(Texts.TOUCH_HINT)
            if (broad > area.width() * 0.9f) paint.textSize *= area.width() * 0.9f / broad
            c.drawText(Texts.TOUCH_HINT, area.centerX(), area.centerY(), paint)
        }
        for ((x, y) in fingers.values) {
            paint.color = kit.color.text
            paint.alpha = 50
            c.drawCircle(x, y, kit.dp(40).toFloat(), paint)
            paint.alpha = 255
            c.drawCircle(x, y, kit.dp(16).toFloat(), paint)
        }
    }

    private fun across(v: Float) = ((v - area.left) / area.width() * HidDescriptors.TOUCH_MAX).roundToInt()
    private fun down(v: Float) = ((v - area.top) / area.height() * HidDescriptors.TOUCH_MAX).roundToInt()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val at = e.actionIndex
        val id = e.getPointerId(at)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                val x = e.getX(at)
                val y = e.getY(at)
                // Beside the picture nothing is on the computer's screen either.
                if (area.contains(x, y) && state.down(id, across(x), down(y))) {
                    fingers[id] = x to y
                    send(state.report(e.eventTime))
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val p = e.getPointerId(i)
                    if (p !in fingers) continue
                    val x = e.getX(i).coerceIn(area.left, area.right)
                    val y = e.getY(i).coerceIn(area.top, area.bottom)
                    fingers[p] = x to y
                    state.move(p, across(x), down(y))
                }
                if (fingers.isNotEmpty()) send(state.report(e.eventTime))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                fingers.remove(id)
                state.up(id, e.eventTime)?.let(send)
            }
            MotionEvent.ACTION_CANCEL -> release()
        }
        invalidate()
        return true
    }
}
