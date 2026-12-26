// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import app.plugas.Engine
import app.plugas.R
import app.plugas.Way
import app.plugas.core.ConsumerKey
import app.plugas.core.DeviceKind
import app.plugas.core.DialReport
import app.plugas.core.HidDescriptors
import app.plugas.core.Key
import app.plugas.core.Mod
import app.plugas.core.MouseReport
import app.plugas.core.PenReport
import app.plugas.core.Turning
import app.plugas.core.WheelState
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private fun Kit.slider(label: String, from: Int, onChange: (Int) -> Unit) = SeekBar(context).apply {
    max = 100
    progress = from
    contentDescription = label
    pad(8, 16)
    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) = onChange(value)
        override fun onStartTrackingTouch(bar: SeekBar) = Unit
        override fun onStopTrackingTouch(bar: SeekBar) = Unit
    })
}

/** Something that is on or off, shown by its fill and said to a screen reader. */
private fun Kit.toggle(id: Int, label: String, on: Boolean, onClick: () -> Unit) =
    iconButton(id, label, if (on) color.onAccent else color.text, if (on) color.accent else color.soft, onClick).apply { isSelected = on }

/** The phone as a drawing tablet. A pen that the phone knows is used with all it can; a finger presses evenly. */
class PenPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val surface = PenSurface(host, kit, host.store.stillNew("pen")) { Engine.send(DeviceKind.PEN, it) }
    private val tools = kit.row(gap = 8)
    override val view: View = with(kit) { column(surface.at(fill()), tools, gap = 8).pad(Kit.EDGE, 6) }

    init {
        surface.wide = host.store.penWide
        surface.force = host.store.penForce / 100f
        showTools()
    }

    private fun showTools(): Unit = with(kit) {
        tools.removeAllViews()
        fun add(v: View, p: LinearLayout.LayoutParams) = tools.addView(v, p.apply { if (tools.childCount > 0) marginStart = dp(8) })
        add(HoldButton(host, kit, Texts.PEN_FLOAT, false) { surface.floating = it }, weighted(dp(52)))
        add(HoldButton(host, kit, Texts.PEN_BUTTON, false) { surface.button = it }, weighted(dp(52)))
        add(toggle(R.drawable.ic_eraser, Texts.PEN_ERASER, surface.eraser) { surface.eraser = !surface.eraser; showTools() }, LinearLayout.LayoutParams(dp(52), dp(52)))
        add(iconButton(R.drawable.ic_undo, Texts.DO_UNDO, fill = color.soft) {
            Engine.send(DeviceKind.PEN, PenReport.key(Mod.CTRL, Key.letter('z')))
            Engine.send(DeviceKind.PEN, PenReport.NO_KEY)
        }, LinearLayout.LayoutParams(dp(52), dp(52)))
        add(iconButton(R.drawable.ic_tune, Texts.PEN_FORCE, fill = color.soft) { settle() }, LinearLayout.LayoutParams(dp(52), dp(52)))
    }

    private fun settle() = with(host.kit) {
        val slider = slider(Texts.PEN_FORCE, host.store.penForce) {
            host.store.penForce = it
            surface.force = it / 100f
        }
        val shape = switch(Texts.PEN_SHAPE, surface.wide).apply {
            setOnCheckedChangeListener { _, on ->
                host.store.penWide = on
                surface.wide = on
            }
        }
        host.ask(Texts.PEN_FORCE, Texts.PEN_FORCE_BODY, column(slider, shape, gap = 8), Choice(Texts.CLOSE))
    }

    override fun release() = surface.release()
}

@SuppressLint("ViewConstructor")
class PenSurface(context: Context, private val kit: Kit, private val hints: Boolean, private val send: (ByteArray) -> Unit) : View(context) {
    /** The shape of a usual screen, so that a circle stays a circle on the computer. */
    var wide = true
        set(value) {
            field = value
            release()
            place(width, height)
        }
    var eraser = false
    var button = false
        set(value) {
            field = value
            again()
        }

    /** The finger only shows where to go. */
    var floating = false
        set(value) {
            field = value
            again()
        }

    /** How hard a finger presses, which most phones can't measure. */
    var force = 0.5f

    private val area = RectF()
    private var pointer = -1
    private var near = false

    /** Once a real pen was here, the hand that holds it draws nothing. */
    private var pen = false
    private var x = 0f
    private var y = 0f
    private var pressure = 0f
    private var lean = 0 to 0
    private var ownButton = false
    private var ownEraser = false
    private val line = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        contentDescription = Texts.PEN_HINT
    }

    fun release() {
        pointer = -1
        near = false
        button = false
        floating = false
        line.reset()
        send(PenReport.AWAY)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = place(w, h)

    private fun place(w: Int, h: Int) {
        // Upright the tablet is taller than wide on the phone, and still reaches every corner of the computer's screen.
        val high = if (wide) min(h.toFloat(), w * 9f / 16) else h.toFloat()
        val broad = if (wide) high * 16 / 9 else w.toFloat()
        area.set((w - broad) / 2, (h - high) / 2, (w + broad) / 2, (h + high) / 2)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val r = kit.dp(20).toFloat()
        paint.style = Paint.Style.FILL
        paint.color = kit.color.card
        c.drawRoundRect(area, r, r, paint)
        if (hints && !near) {
            paint.color = kit.color.faint
            paint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 14f, resources.displayMetrics)
            val broad = paint.measureText(Texts.PEN_HINT)
            if (broad > area.width() * 0.9f) paint.textSize *= area.width() * 0.9f / broad
            c.drawText(Texts.PEN_HINT, area.centerX(), area.centerY(), paint)
        }
        if (!near) return
        paint.color = kit.color.text
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = kit.dp(2).toFloat()
        c.drawPath(line, paint)
        c.drawCircle(x, y, kit.dp(if (pointer >= 0 && !floating) 10 else 18).toFloat(), paint)
    }

    /** Says once more what is so, after a button on the screen changed. */
    private fun again() {
        if (near) tell(pointer >= 0)
    }

    private fun tell(touching: Boolean) {
        near = true
        send(PenReport.of(
            ((x - area.left) / area.width() * HidDescriptors.PEN_MAX).roundToInt(), ((y - area.top) / area.height() * HidDescriptors.PEN_MAX).roundToInt(),
            pressure, touching && !floating, button || ownButton, eraser || ownEraser, lean.first, lean.second,
        ))
    }

    private fun isPen(e: MotionEvent, i: Int) = e.getToolType(i).let { it == MotionEvent.TOOL_TYPE_STYLUS || it == MotionEvent.TOOL_TYPE_ERASER }

    /** One place on the way, at [back] steps before now, or now itself with -1. */
    private fun read(e: MotionEvent, i: Int, back: Int) {
        fun at(axis: Int) = if (back < 0) e.getAxisValue(axis, i) else e.getHistoricalAxisValue(axis, i, back)
        x = at(MotionEvent.AXIS_X).coerceIn(area.left, area.right)
        y = at(MotionEvent.AXIS_Y).coerceIn(area.top, area.bottom)
        if (isPen(e, i)) {
            pressure = at(MotionEvent.AXIS_PRESSURE)
            lean = PenReport.lean(at(MotionEvent.AXIS_TILT), at(MotionEvent.AXIS_ORIENTATION))
            ownButton = e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0
            ownEraser = e.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER || e.buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY != 0
        } else {
            pressure = force
            lean = 0 to 0
            ownButton = false
            ownEraser = false
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val at = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val real = isPen(e, at)
                // A pen takes over from a hand that lay down first.
                if (real && !pen) {
                    pen = true
                    if (pointer >= 0) lift()
                }
                if (pointer >= 0 || pen && !real || !area.contains(e.getX(at), e.getY(at))) return true
                parent.requestDisallowInterceptTouchEvent(true)
                if (Build.VERSION.SDK_INT >= 30) requestUnbufferedDispatch(e)
                pointer = e.getPointerId(at)
                read(e, at, -1)
                line.reset()
                line.moveTo(x, y)
                // Drawing programs want to see it come near before it touches.
                tell(false)
                tell(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val i = e.findPointerIndex(pointer)
                if (pointer < 0 || i < 0) return true
                // Between two pictures the pen was in more places than one, and a curve needs them all.
                for (h in 0 until e.historySize) {
                    read(e, i, h)
                    line.lineTo(x, y)
                    tell(true)
                }
                read(e, i, -1)
                line.lineTo(x, y)
                tell(true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(at) == pointer) lift()
            MotionEvent.ACTION_CANCEL -> lift()
        }
        invalidate()
        return true
    }

    private fun lift() {
        if (pointer < 0) return
        pointer = -1
        pressure = 0f
        tell(false)
        near = false
        send(PenReport.AWAY)
    }

    /** Only a real pen can be near without touching. */
    override fun onHoverEvent(e: MotionEvent): Boolean {
        if (!isPen(e, 0) || pointer >= 0) return super.onHoverEvent(e)
        pen = true
        if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT || !area.contains(e.x, e.y)) {
            if (near) send(PenReport.AWAY)
            near = false
        } else {
            read(e, 0, -1)
            line.reset()
            tell(false)
        }
        invalidate()
        return true
    }
}

/** A steering wheel, turned with a finger or with the whole phone. */
class WheelPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val motion: Motion = Motion(host, aim = false) { wheel.steer(motionAngle()) }
    private val wheel: WheelView = WheelView(host, kit) { publish() }
    private val gas = PedalView(host, kit, Texts.WHEEL_GAS, true) { publish() }
    private val brake = PedalView(host, kit, Texts.WHEEL_BRAKE, false) { publish() }
    private var buttons = 0
    private var last = WheelState()
    override val view = FrameLayout(host)

    init {
        wheel.full = host.store.wheelFull.toFloat()
        onResize()
    }

    private fun motionAngle(): Float = motion.steering.angle

    override fun onResize() {
        for (v in listOf(wheel, gas, brake)) (v.parent as? ViewGroup)?.removeView(v)
        view.removeAllViews()
        val now = host.resources.configuration
        view.addView(if (now.screenWidthDp > now.screenHeightDp) sideways() else upright())
    }

    private fun hold(label: String, number: Int) = HoldButton(host, kit, label, false) { down ->
        buttons = if (down) buttons or (1 shl number) else buttons and (1 shl number).inv()
        publish()
    }

    private fun tools(): List<View> = with(kit) {
        listOfNotNull(
            if (motion.possible) toggle(R.drawable.ic_tilt, Texts.WHEEL_TILT, motion.on) { tilt(!motion.on) } else null,
            iconButton(R.drawable.ic_recenter, Texts.WHEEL_CENTER, fill = color.soft) {
                motion.center()
                wheel.steer(0f)
            },
            iconButton(R.drawable.ic_tune, Texts.WHEEL_FULL, fill = color.soft) {
                host.choose(Texts.WHEEL_FULL, Texts.WHEEL_FULL_BODY, listOf(45, 90, 180, 450), host.store.wheelFull, { "$it°" }) {
                    host.store.wheelFull = it
                    wheel.full = it.toFloat()
                }
            },
        )
    }

    private fun tilt(on: Boolean) {
        if (on) motion.start() else motion.stop()
        wheel.free = !motion.on
        // Turning the phone must not turn the picture.
        host.still(motion.on)
        if (!motion.on) wheel.steer(0f)
        onResize()
        if (motion.on && host.store.stillNew("tilt-wheel")) host.message(Texts.WHEEL_TILT, Texts.WHEEL_TILT_BODY)
    }

    private fun shifts(size: Int) = with(kit) {
        arrayOf<View>(hold(Texts.WHEEL_DOWN, 4).at(weighted(dp(size))), hold(Texts.WHEEL_UP, 5).at(weighted(dp(size))))
    }

    private fun others(size: Int) = with(kit) {
        arrayOf<View>(hold(Texts.WHEEL_HAND, 0).at(weighted(dp(size), 1.4f)), hold("A", 1).at(weighted(dp(size))), hold("B", 2).at(weighted(dp(size))), hold("C", 3).at(weighted(dp(size))))
    }

    private fun upright() = with(kit) {
        column(
            FrameLayout(host).apply {
                addView(wheel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                // A round wheel leaves the corners free.
                val corners = listOf(Gravity.BOTTOM or Gravity.END, Gravity.TOP or Gravity.END, Gravity.TOP or Gravity.START)
                for ((v, corner) in tools().reversed().zip(corners)) addView(v, FrameLayout.LayoutParams(dp(48), dp(48), corner))
            }.at(fill()),
            row(*shifts(56), gap = 8),
            row(*others(52), gap = 8),
            row(brake.at(weighted(ViewGroup.LayoutParams.MATCH_PARENT)), gas.at(weighted(ViewGroup.LayoutParams.MATCH_PARENT)), gap = 12).at(LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.55f)),
            gap = 8,
        ).pad(Kit.EDGE, 6)
    }

    private fun sideways() = with(kit) {
        row(
            brake.at(LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.55f)),
            column(
                wheel.at(fill()),
                row(*shifts(48), *tools().toTypedArray(), *others(48), gap = 8),
                gap = 6,
            ).at(weighted(ViewGroup.LayoutParams.MATCH_PARENT, 3f)),
            gas.at(LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.55f)),
            gap = 12,
        ).pad(Kit.EDGE, 6)
    }

    private fun publish() {
        val now = WheelState(wheel.part, gas.part, brake.part, buttons)
        if (now == last) return
        last = now
        Engine.send(DeviceKind.WHEEL, now.report())
    }

    override fun release() {
        if (motion.on) {
            motion.stop()
            host.still(false)
            wheel.free = true
            onResize()
        }
        wheel.release()
        gas.release()
        brake.release()
        buttons = 0
        last = WheelState()
        Engine.send(DeviceKind.WHEEL, last.report())
    }
}

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class WheelView(context: Context, private val kit: Kit, private val changed: () -> Unit) : View(context) {
    /** At this many degrees it is turned all the way. */
    var full = 90f
        set(value) {
            field = value
            steer(0f)
        }

    /** A finger may turn it. */
    var free = true
    private var angle = 0f
    val part get() = (angle / full).coerceIn(-1f, 1f)
    private val turning = Turning(1f)
    private var held = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val back = object : Runnable {
        override fun run() {
            if (held || !free) return
            // Like a real one it runs back by itself, only not at once.
            steer(if (abs(angle) < 1 || !motionAllowed) 0f else angle * 0.7f)
            if (angle != 0f) postDelayed(this, 16)
        }
    }

    init {
        contentDescription = Texts.name(DeviceKind.WHEEL)
    }

    fun steer(degrees: Float) {
        val now = degrees.coerceIn(-full, full)
        if (now == angle) return
        angle = now
        changed()
        invalidate()
    }

    fun release() {
        held = false
        removeCallbacks(back)
        angle = 0f
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val r = min(width, height) / 2f * 0.92f
        val x = width / 2f
        val y = height / 2f
        val rim = r * 0.17f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = rim
        paint.color = kit.color.card
        c.drawCircle(x, y, r - rim / 2, paint)
        c.save()
        c.rotate(angle, x, y)
        paint.color = kit.color.soft
        paint.strokeWidth = rim * 0.9f
        for (to in listOf(90f, 180f, 270f)) {
            c.save()
            c.rotate(to, x, y)
            c.drawLine(x, y, x, y - r + rim, paint)
            c.restore()
        }
        paint.style = Paint.Style.FILL
        c.drawCircle(x, y, r * 0.3f, paint)
        // What is up when it stands straight.
        paint.color = kit.color.accent
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = rim
        c.drawArc(x - r + rim / 2, y - r + rim / 2, x + r - rim / 2, y + r - rim / 2, -96f, 12f, false, paint)
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        c.restore()
        paint.color = kit.color.onSoft
        paint.textSize = r * 0.17f
        c.drawText("${angle.roundToInt()}°", x, y + r * 0.06f, paint)
    }

    private fun degrees(e: MotionEvent) = Math.toDegrees(atan2((e.x - width / 2f).toDouble(), (height / 2f - e.y).toDouble())).toFloat()

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!free) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                removeCallbacks(back)
                held = true
                turning.down(degrees(e))
            }
            MotionEvent.ACTION_MOVE -> steer(angle + turning.by(degrees(e)))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                held = false
                post(back)
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(back)
        super.onDetachedFromWindow()
    }
}

/** The higher the finger, the further down it is pressed. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PedalView(context: Context, private val kit: Kit, private val label: String, private val main: Boolean, private val changed: () -> Unit) : View(context) {
    var part = 0f
        private set
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val shape = Path()

    init {
        contentDescription = label
    }

    fun release() {
        part = 0f
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val r = kit.dp(22).toFloat()
        val w = width.toFloat()
        val h = height.toFloat()
        shape.reset()
        shape.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
        c.save()
        c.clipPath(shape)
        c.drawColor(kit.color.card)
        paint.color = if (main) kit.color.accent else kit.color.soft
        c.drawRect(0f, h * (1 - part), w, h, paint)
        c.restore()
        paint.color = if (part > 0.55f) (if (main) kit.color.onAccent else kit.color.onSoft) else kit.color.text
        paint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 17f, resources.displayMetrics)
        val broad = paint.measureText(label)
        if (broad > w * 0.85f) paint.textSize *= w * 0.85f / broad
        c.drawText(label, w / 2, h / 2 + paint.textSize * 0.35f, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val to = when (e.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 0f
            // The ends can be reached without hitting the very edge.
            else -> ((height * 0.9f - e.y) / (height * 0.8f)).coerceIn(0.02f, 1f)
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) parent.requestDisallowInterceptTouchEvent(true)
        if (to != part) {
            part = to
            changed()
            invalidate()
        }
        return true
    }
}

/** A knob for the volume, for scrolling, or for the menu that Windows has for such knobs. */
class DialPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    enum class Use { VOLUME, SCROLL, WINDOWS }

    private var use = Use.values().firstOrNull { it.name == host.store.dialUse && it in uses } ?: Use.VOLUME
    private val dial = DialView(host, kit, ::turned, ::pressed)
    private val modes = kit.row(gap = 8)
    private val note = kit.text("", 13f, kit.color.faint).apply { gravity = Gravity.CENTER }
    override val view: View = with(kit) { column(dial.at(fill()), note, modes, gap = 10).pad(Kit.EDGE, 8) }

    /** The language of that menu is not among what Bluetooth was told, and can't be added any more. */
    private val uses get() = if (Engine.way == Way.USB) Use.values().toList() else listOf(Use.VOLUME, Use.SCROLL)

    init {
        showModes()
    }

    private fun showModes(): Unit = with(kit) {
        modes.removeAllViews()
        for (u in uses) {
            val name = when (u) {
                Use.VOLUME -> Texts.DIAL_VOLUME
                Use.SCROLL -> Texts.DIAL_SCROLL
                Use.WINDOWS -> Texts.DIAL_WINDOWS
            }
            modes.addView(button(name, if (u == use) Kit.Look.MAIN else Kit.Look.SOFT) {
                release()
                use = u
                host.store.dialUse = u.name
                showModes()
            }.apply { isSelected = u == use }, weighted().apply { if (modes.childCount > 0) marginStart = dp(8) })
        }
        note.text = when (use) {
            Use.VOLUME -> Texts.DIAL_VOLUME_NOTE
            Use.SCROLL -> Texts.DIAL_SCROLL_NOTE
            Use.WINDOWS -> Texts.DIAL_WINDOWS_NOTE
        }
    }

    private fun turned(degrees: Float, clicks: Int) {
        when (use) {
            Use.VOLUME -> repeat(abs(clicks)) { key(if (clicks > 0) ConsumerKey.VOLUME_UP else ConsumerKey.VOLUME_DOWN) }
            Use.SCROLL -> if (clicks != 0) say(MouseReport.of(0, wheel = -clicks))
            Use.WINDOWS -> (degrees * 10).roundToInt().let { if (it != 0) say(DialReport.of(dial.held, it)) }
        }
    }

    private fun pressed(down: Boolean) {
        when (use) {
            Use.VOLUME -> if (down) key(ConsumerKey.MUTE)
            Use.SCROLL -> say(MouseReport.of(if (down) MouseReport.MIDDLE else 0))
            Use.WINDOWS -> say(DialReport.of(down, 0))
        }
    }

    private fun key(usage: Int) {
        say(ConsumerKey.report(usage))
        say(ConsumerKey.RELEASE)
    }

    private fun say(report: ByteArray) = Engine.send(DeviceKind.DIAL, report)

    override fun release() = dial.release()
}

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class DialView(context: Context, private val kit: Kit, private val turned: (Float, Int) -> Unit, private val pressed: (Boolean) -> Unit) : View(context) {
    private val turning = Turning(STEP)
    private var angle = 0f
    private var grabbed = false
    var held = false
        private set
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        contentDescription = Texts.name(DeviceKind.DIAL)
    }

    fun release() {
        grabbed = false
        press(false)
    }

    private fun press(down: Boolean) {
        if (held == down) return
        held = down
        pressed(down)
        if (down) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        invalidate()
    }

    private val radius get() = min(width, height) / 2f * 0.9f

    override fun onDraw(c: Canvas) {
        val r = radius
        val x = width / 2f
        val y = height / 2f
        paint.style = Paint.Style.FILL
        paint.color = kit.color.card
        c.drawCircle(x, y, r, paint)
        c.save()
        c.rotate(angle, x, y)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = r * 0.02f
        paint.color = kit.color.faint
        val steps = (360 / STEP).toInt()
        repeat(steps) {
            c.drawLine(x, y - r * 0.94f, x, y - r * 0.88f, paint)
            c.rotate(STEP, x, y)
        }
        paint.strokeWidth = r * 0.05f
        paint.color = kit.color.accent
        c.drawLine(x, y - r * 0.92f, x, y - r * 0.72f, paint)
        c.restore()
        paint.style = Paint.Style.FILL
        paint.color = if (held) kit.color.accent else kit.color.soft
        c.drawCircle(x, y, r * MIDDLE, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = kit.dp(2).toFloat()
        paint.color = kit.color.faint
        c.drawCircle(x, y, r * MIDDLE, paint)
    }

    private fun degrees(e: MotionEvent) = Math.toDegrees(atan2((e.x - width / 2f).toDouble(), (height / 2f - e.y).toDouble())).toFloat()

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                val far = hypot(e.x - width / 2f, e.y - height / 2f)
                if (far < radius * MIDDLE) press(true) else {
                    grabbed = true
                    turning.down(degrees(e))
                }
            }
            MotionEvent.ACTION_MOVE -> {
                // From the middle outwards it is turned while pressed, which Windows knows as something of its own.
                if (held && !grabbed && hypot(e.x - width / 2f, e.y - height / 2f) > radius * MIDDLE * 1.3f) {
                    grabbed = true
                    turning.down(degrees(e))
                }
                if (!grabbed) return true
                val by = turning.by(degrees(e))
                if (by == 0f) return true
                angle = (angle + by) % 360
                val clicks = turning.clicks(by)
                if (clicks != 0) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                turned(by, clicks)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }

    private companion object {
        const val STEP = 15f
        const val MIDDLE = 0.42f
    }
}
