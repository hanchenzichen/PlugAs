// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import app.plugas.Engine
import app.plugas.R
import app.plugas.core.ConsumerKey
import app.plugas.core.DeviceKind
import app.plugas.core.Key
import app.plugas.core.KeyStroke
import app.plugas.core.KeyboardReport
import app.plugas.core.Layouts
import app.plugas.core.Mod
import app.plugas.core.MouseReport
import app.plugas.core.Target
import java.io.File

/** The controls for one plugged device. */
abstract class Panel(val host: MainActivity, val kit: Kit) {
    abstract val view: View
    open fun refresh() {}

    /** The phone was turned: [view] may have to look different. */
    open fun onResize() {}

    /** Let go of everything that is held down, and of the camera. The panel may be shown again. */
    open fun release() {}

    companion object {
        fun create(host: MainActivity, kit: Kit, kind: DeviceKind, all: List<DeviceKind>, go: (DeviceKind) -> Unit): Panel = when (kind) {
            DeviceKind.KEYBOARD -> KeyboardPanel(host, kit, if (DeviceKind.MOUSE in all) ({ go(DeviceKind.MOUSE) }) else null)
            DeviceKind.MOUSE -> MousePanel(host, kit, DeviceKind.KEYBOARD in all)
            DeviceKind.TOUCHSCREEN -> TouchPanel(host, kit)
            DeviceKind.GAMEPAD -> GamepadPanel(host, kit)
            DeviceKind.SCANNER -> ScannerPanel(host, kit)
            DeviceKind.PEN -> PenPanel(host, kit)
            DeviceKind.WHEEL -> WheelPanel(host, kit)
            DeviceKind.DIAL -> DialPanel(host, kit)
            DeviceKind.GPS -> GpsPanel(host, kit)
            DeviceKind.DISK, DeviceKind.CDROM -> DiskPanel(host, kit, kind)
            DeviceKind.SERIAL -> SerialPanel(host, kit)
            DeviceKind.MIDI -> MidiPanel(host, kit)
            DeviceKind.WEBCAM -> WebcamPanel(host, kit)
            DeviceKind.SOUND_CARD -> SoundPanel(host, kit)
            DeviceKind.PRINTER -> PrintPanel(host, kit)
            DeviceKind.SMART_CARD -> CardPanel(host, kit)
            DeviceKind.SENSORS -> SensePanel(host, kit)
            DeviceKind.NFC_TAG -> TagPanel(host, kit)
            DeviceKind.SECURITY_KEY -> KeyPanel(host, kit)
            DeviceKind.SCREEN -> ScreenPanel(host, kit)
            DeviceKind.DISPLAY -> DisplayPanel(host, kit)
            else -> throw IllegalArgumentException(kind.name)
        }
    }
}

/** Turns text and taps into keys. The keyboard has one, and so has the mouse when both are plugged in. */
class Typist(private val host: MainActivity, private val kit: Kit) {
    private var held = 0
    private var before = ""
    private var ignore = false
    private val modifiers = LinkedHashMap<Int, View>()
    val skipped = kit.text("", 13f, kit.color.danger, bold = true).apply { visibility = View.GONE }

    /** Whatever changes in here is typed on the computer at once, deletions included. */
    val live = field(Texts.TYPE_HERE).apply {
        // The password type keeps the phone's keyboard from rewriting words behind our back.
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        // That type brings a typewriter font with it.
        typeface = Typeface.DEFAULT
        imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setOnEditorActionListener { _, _, event ->
            if (event == null || event.action == KeyEvent.ACTION_DOWN) tap(Key.ENTER)
            restart()
            true
        }
        setOnKeyListener { _, code, event ->
            // Backspace in an empty field still means backspace on the computer.
            if (code == KeyEvent.KEYCODE_DEL && event.action == KeyEvent.ACTION_DOWN && length() == 0) tap(Key.BACKSPACE)
            false
        }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable) = typed(s.toString())
        })
    }

    fun field(hintText: String) = EditText(host).apply {
        hint = hintText
        textSize = 16f
        setTextColor(kit.color.text)
        setHintTextColor(kit.color.faint)
        background = kit.shape(kit.color.card, 20)
        with(kit) { pad(18, 14) }
        minimumHeight = kit.dp(48)
        layoutParams = kit.matchWide()
    }

    fun key(label: String, usage: Int): View = narrow(kit.button(label) { tap(usage) }).apply { minimumWidth = kit.dp(52) }

    fun shortcut(label: String, modifier: Int, letter: Char): View = kit.button(label) { tap(Key.letter(letter), modifier) }

    fun modifierKey(label: String, bit: Int): View = narrow(kit.button(label) {
        held = held xor bit
        // Windows opens the start menu when its key is tapped alone, so send the press right away.
        Engine.send(DeviceKind.KEYBOARD, KeyboardReport.press(held))
        showModifiers()
    }).also { modifiers[bit] = it }

    /** Keys share a row, so their words have to stay on one line even in the largest type. */
    private fun narrow(v: View) = v.apply {
        with(kit) { pad(2, 8) }
        val size = minOf(15 * host.resources.configuration.fontScale, 16f)
        ((v as LinearLayout).getChildAt(0) as TextView).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
            maxLines = 1
        }
    }

    private fun showModifiers() {
        for ((bit, v) in modifiers) {
            val on = held and bit != 0
            v.background = kit.pressable(if (on) kit.color.accent else kit.color.soft, 24)
            v.isSelected = on
            ((v as LinearLayout).getChildAt(0) as TextView).setTextColor(if (on) kit.color.onAccent else kit.color.onSoft)
        }
    }

    fun tap(usage: Int, extra: Int = 0) = play(listOf(KeyStroke(usage, extra)))

    /** Held modifiers apply to the next key only, like on a phone keyboard. */
    fun play(strokes: List<KeyStroke>) {
        val all = strokes.mapIndexed { i, s -> if (i == 0) s.copy(modifiers = s.modifiers or held) else s }
        KeyboardReport.sequence(all).forEach { Engine.send(DeviceKind.KEYBOARD, it) }
        if (held != 0 && strokes.isNotEmpty()) {
            held = 0
            showModifiers()
        }
    }

    private fun typed(now: String) {
        if (ignore) return
        val edit = host.store.layout.layout.edit(before, now, host.store.target)
        before = now
        play(edit.strokes)
        note(edit.skipped)
        // Starting afresh now and then keeps the comparison short. The computer keeps its text.
        if (now.length > 200) restart()
    }

    /** Also after another layout was chosen, because what was typed before went by the old one. */
    fun restart() {
        ignore = true
        live.setText("")
        before = ""
        ignore = false
    }

    fun send(text: String) {
        val keys = host.store.layout.layout.type(text, host.store.target)
        if (keys.strokes.size > LIMIT) {
            tell(Texts.tooLong(LIMIT))
            return
        }
        play(keys.strokes)
        note(keys.skipped)
    }

    private fun note(characters: String) = tell(if (characters.isEmpty()) "" else Texts.skipped(characters.take(20)))

    private fun tell(message: String) {
        skipped.visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
        skipped.text = message
    }

    fun release() {
        held = 0
        showModifiers()
        Engine.send(DeviceKind.KEYBOARD, KeyboardReport.RELEASE)
    }

    companion object {
        /** Two reports per key have to fit in the helper's queue. */
        const val LIMIT = 2000
    }
}

/** Upright it types what the phone's own keyboard writes, sideways it is a computer keyboard. */
class KeyboardPanel(host: MainActivity, kit: Kit, private val toMouse: (() -> Unit)?) : Panel(host, kit) {
    private val typist = Typist(host, kit)
    private val long = typist.field(Texts.TYPE_LONG).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        maxLines = 5
    }
    private val layoutName = kit.text("", 16f, bold = true)
    private val targetName = kit.text("", 16f, bold = true)

    private var board: BoardView? = null
    override val view = FrameLayout(host)

    private val form: View = with(kit) {
        val t = typist
        ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(column(
                button(Texts.BOARD, icon = R.drawable.ic_keyboard) { host.turn(true) },
                t.live,
                t.skipped,
                strip(t.modifierKey("Ctrl", Mod.CTRL), t.modifierKey("Shift", Mod.SHIFT), t.modifierKey("Alt", Mod.ALT), t.modifierKey("Win", Mod.GUI)),
                strip(t.key("Esc", Key.ESC), t.key("Tab", Key.TAB), t.key(Texts.KEY_ENTER, Key.ENTER), t.key(Texts.KEY_BACKSPACE, Key.BACKSPACE), t.key("Del", Key.DELETE)),
                strip(t.key("←", Key.LEFT), t.key("↑", Key.UP), t.key("↓", Key.DOWN), t.key("→", Key.RIGHT)),
                strip(t.key("Home", Key.HOME), t.key("End", Key.END), t.key(Texts.KEY_PAGE_UP, Key.PAGE_UP), t.key(Texts.KEY_PAGE_DOWN, Key.PAGE_DOWN), t.key(Texts.KEY_PRINT, Key.PRINT_SCREEN)),
                scrolling(*Array(12) { t.key("F${it + 1}", Key.F1 + it) }),
                heading(Texts.SHORTCUTS).pad(4, 6),
                scrolling(
                    t.shortcut(Texts.DO_COPY, Mod.CTRL, 'c'), t.shortcut(Texts.DO_PASTE, Mod.CTRL, 'v'), t.shortcut(Texts.DO_UNDO, Mod.CTRL, 'z'),
                    t.shortcut(Texts.DO_ALL, Mod.CTRL, 'a'), t.shortcut(Texts.DO_SAVE, Mod.CTRL, 's'),
                ),
                scrolling(
                    t.shortcut(Texts.DO_DESKTOP, Mod.GUI, 'd'), t.shortcut(Texts.DO_LOCK, Mod.GUI, 'l'), t.shortcut(Texts.DO_RUN, Mod.GUI, 'r'),
                    button(Texts.DO_SWITCH) { t.tap(Key.TAB, Mod.ALT) },
                    button("Ctrl+Alt+Del") { t.tap(Key.DELETE, Mod.CTRL or Mod.ALT) },
                    button(Texts.DO_TASKS) { t.tap(Key.ESC, Mod.CTRL or Mod.SHIFT) },
                ),
                space(4),
                long,
                button(Texts.TYPE_SEND, Kit.Look.MAIN) { t.send(long.text.toString()) },
                space(4),
                setting(Texts.LAYOUT, layoutName) {
                    host.choose(Texts.LAYOUT, Texts.LAYOUT_BODY, Layouts.values().toList(), host.store.layout, { it.label }) {
                        host.store.layout = it
                        changed()
                    }
                },
                setting(Texts.TARGET, targetName) {
                    host.choose(Texts.TARGET, "", Target.values().toList(), host.store.target, { Texts.target(it) }) {
                        host.store.target = it
                        changed()
                    }
                },
                text(Texts.NO_CHINESE, 13f, color.faint).pad(4, 2),
                button(Texts.DELAY, icon = R.drawable.ic_timer) { host.measure() },
                space(16),
                gap = 8,
            ))
            pad(Kit.EDGE, 8)
        }
    }

    init {
        showSettings()
        onResize()
    }

    override fun onResize() {
        val now = host.resources.configuration
        val wide = now.screenWidthDp >= 600 && now.screenWidthDp > now.screenHeightDp
        view.removeAllViews()
        board?.release()
        board = if (!wide) null else BoardView(host, kit, host.store.layout.layout, { Engine.send(DeviceKind.KEYBOARD, it) }, toMouse)
        // On a tablet the keys would grow as tall as the screen.
        board?.let {
            view.addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
                setMargins(kit.dp(10), kit.dp(4), kit.dp(10), kit.dp(8))
                if (now.screenHeightDp > 560) topMargin = kit.dp((now.screenHeightDp - 480) / 3)
            })
        } ?: view.addView(form)
    }

    private fun setting(label: String, value: View, onTap: () -> Unit) = with(kit) {
        row(column(text(label, 13f, color.faint), value, gap = 1).at(weighted()), icon(R.drawable.ic_chevron_right, color.text), gap = 8)
            .pad(18, 10).apply {
                background = pressable(color.card, 20)
                tappable(label, onTap)
            }
    }

    private fun changed() {
        typist.restart()
        showSettings()
    }

    private fun showSettings() {
        layoutName.text = host.store.layout.label
        targetName.text = Texts.target(host.store.target)
    }

    private fun strip(vararg v: View) = with(kit) {
        for (b in v) b.layoutParams = weighted()
        row(*v, gap = 6)
    }

    private fun scrolling(vararg v: View) = HorizontalScrollView(host).apply {
        isHorizontalScrollBarEnabled = false
        addView(kit.row(*v, gap = 6))
    }

    override fun release() {
        board?.release()
        typist.release()
    }
}

class MousePanel(host: MainActivity, kit: Kit, withKeyboard: Boolean) : Panel(host, kit) {
    private val pad = TouchPad(host, kit, host.store.stillNew("touchpad")) { Engine.send(DeviceKind.MOUSE, it) }.apply { speed = host.store.pointerSpeed }

    /** The part for typing stands on the plain background, so that it is seen as a thing of its own. */
    private val typing = if (withKeyboard) Kit(host, Palette.plain(host.night, Tone.CONTROL)) else null
    private val typist = typing?.let { Typist(host, it) }

    override val view = FrameLayout(host)

    init {
        onResize()
    }

    override fun onResize() {
        val now = host.resources.configuration
        (pad.parent as? ViewGroup)?.removeView(pad)
        view.removeAllViews()
        view.addView(if (now.screenWidthDp >= 600 && now.screenHeightDp < 480) sideways() else upright())
    }

    /** Then the touchpad matters more than what the keyboard's own page has as well. */
    private val small get() = host.resources.configuration.screenHeightDp < 640

    private fun surface() = with(kit) {
        FrameLayout(host).apply {
            addView(pad)
            addView(iconButton(R.drawable.ic_tune, Texts.SPEED) { askSpeed() }, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.START).apply { setMargins(dp(8), dp(8), 0, 0) })
        }
    }

    private fun hold(label: String, bit: Int, main: Boolean = false) = HoldButton(host, kit, label, main) { down -> pad.button(bit, down) }

    private val volume get() = arrayOf(
        media(Texts.MUTE, R.drawable.ic_volume_off, ConsumerKey.MUTE),
        media(Texts.QUIETER, R.drawable.ic_volume_down, ConsumerKey.VOLUME_DOWN),
        media(Texts.LOUDER, R.drawable.ic_volume_up, ConsumerKey.VOLUME_UP),
    )
    private val music get() = arrayOf(
        media(Texts.PREVIOUS, R.drawable.ic_skip_previous, ConsumerKey.PREVIOUS),
        media(Texts.PLAY, R.drawable.ic_play_pause, ConsumerKey.PLAY_PAUSE),
        media(Texts.NEXT, R.drawable.ic_skip_next, ConsumerKey.NEXT),
    )

    private fun upright(): View = with(kit) {
        val controls = column(
            surface().at(fill()),
            row(
                hold(Texts.LEFT, MouseReport.LEFT, main = true).at(weighted(dp(68), 1.7f)),
                hold(Texts.MIDDLE, MouseReport.MIDDLE).at(weighted(dp(68), 0.9f)),
                hold(Texts.RIGHT, MouseReport.RIGHT).at(weighted(dp(68), 1.2f)),
                gap = 10,
            ),
            *(if (small && typing != null) emptyArray() else arrayOf<View>(row(*music, *volume, gap = 6))),
            gap = 10,
        ).pad(Kit.EDGE, 6)
        if (typing != null && typist != null) column(controls.at(fill()), typingPart(typing, typist).at(matchWide().apply { topMargin = dp(8) }))
        else controls.apply { setPadding(paddingLeft, paddingTop, paddingRight, dp(16)) }
    }

    /** One thumb moves on the right, the other presses on the left. */
    private fun sideways(): View = with(kit) {
        fun key(label: String, icon: String, usage: Int) = button(icon) { typist?.tap(usage) }.apply { contentDescription = label; pad(4, 4) }.at(weighted(dp(48)))
        val keys = if (typist == null) emptyArray() else arrayOf<View>(
            row(key(Texts.KEY_PAGE_UP, "PgUp", Key.PAGE_UP), key("↑", "↑", Key.UP), key(Texts.KEY_PAGE_DOWN, "PgDn", Key.PAGE_DOWN), gap = 6),
            row(key("←", "←", Key.LEFT), key("↓", "↓", Key.DOWN), key("→", "→", Key.RIGHT), gap = 6),
        )
        row(
            column(
                *keys,
                row(*music, gap = 6),
                row(*volume, gap = 6),
                row(
                    hold(Texts.LEFT, MouseReport.LEFT, main = true).at(weighted(ViewGroup.LayoutParams.MATCH_PARENT, 1.5f)),
                    hold(Texts.MIDDLE, MouseReport.MIDDLE).at(weighted(ViewGroup.LayoutParams.MATCH_PARENT)),
                    hold(Texts.RIGHT, MouseReport.RIGHT).at(weighted(ViewGroup.LayoutParams.MATCH_PARENT, 1.2f)),
                    gap = 6,
                ).at(fill()),
                gap = 6,
            ).at(weighted(ViewGroup.LayoutParams.MATCH_PARENT)),
            surface().at(weighted(ViewGroup.LayoutParams.MATCH_PARENT, 1.5f)),
            gap = 14,
        ).pad(Kit.EDGE, 6)
    }

    private fun media(label: String, icon: Int, usage: Int): View = with(kit) {
        iconButton(icon, label, fill = color.soft) {
            Engine.send(DeviceKind.MOUSE, ConsumerKey.report(usage))
            Engine.send(DeviceKind.MOUSE, ConsumerKey.RELEASE)
        }.at(weighted(dp(48)))
    }

    private fun typingPart(plain: Kit, t: Typist): View = with(plain) {
        for (v in listOf(t.live, t.skipped)) (v.parent as? ViewGroup)?.removeView(v)
        fun strip(vararg v: View) = row(*v.map { it.at(weighted()) }.toTypedArray(), gap = 6)
        column(
            t.live,
            t.skipped,
            *(if (small) emptyArray() else arrayOf<View>(
                strip(
                    t.modifierKey("Ctrl", Mod.CTRL), t.modifierKey("Shift", Mod.SHIFT), t.modifierKey("Alt", Mod.ALT),
                    t.modifierKey("Win", Mod.GUI), t.key("Esc", Key.ESC), t.key(Texts.KEY_ENTER, Key.ENTER),
                ),
                strip(
                    button(Texts.SLIDE_BACK) { t.tap(Key.PAGE_UP) },
                    button(Texts.SLIDE_SHOW) { t.tap(Key.F1 + 4) },
                    button(Texts.SLIDE_NEXT) { t.tap(Key.PAGE_DOWN) },
                ),
            )),
            gap = 8,
        ).pad(Kit.EDGE, 16).apply {
            val r = dp(32).toFloat()
            background = shape(if (host.night) color.card else color.background).apply { cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            if (host.night) t.live.background = shape(color.inset, 20)
        }
    }

    private fun askSpeed() {
        val bar = SeekBar(host).apply {
            max = 100
            progress = host.store.pointerSpeed
            contentDescription = Texts.SPEED
            with(kit) { pad(8, 16) }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                    pad.speed = value
                    host.store.pointerSpeed = value
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        host.ask(Texts.SPEED, Texts.PAD_HINT + "\n" + Texts.PAD_HINT_2, bar, Choice(Texts.CLOSE))
    }

    override fun release() {
        pad.release()
        typist?.release()
    }
}

class TouchPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val surface = TouchSurface(host, kit, host.store.stillNew("touchscreen")) { Engine.send(DeviceKind.TOUCHSCREEN, it) }
    private val shapes = kit.row(gap = 8)
    private val note = kit.text(Texts.TOUCH_NOTE, 13f, kit.color.faint)
    override val view: View = with(kit) {
        column(surface.at(fill()), row(note.at(weighted()), shapes, gap = 12), gap = 8).pad(Kit.EDGE, 6)
    }

    init {
        surface.wide = host.store.touchWide
        showShapes()
    }

    private fun showShapes(): Unit = with(kit) {
        shapes.removeAllViews()
        for (wide in listOf(true, false)) {
            val on = surface.wide == wide
            val label = if (wide) "16:9" else Texts.TOUCH_FILL
            shapes.addView(button(label, if (on) Kit.Look.MAIN else Kit.Look.SOFT) {
                surface.wide = wide
                host.store.touchWide = wide
                showShapes()
            }.apply {
                contentDescription = Texts.TOUCH_SHAPE + ", " + label
                isSelected = on
            }, wrap().apply { marginStart = dp(8) })
        }
    }

    override fun release() = surface.release()
}

class GamepadPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val pad = GamepadView(host, kit) { Engine.send(DeviceKind.GAMEPAD, it) }
    private val motion: Motion = Motion(host, aim = true) { aim() }
    override val view = FrameLayout(host)

    init {
        showTools()
    }

    /** In the two corners below, where nothing else is. */
    private fun showTools(): Unit = with(kit) {
        view.removeAllViews()
        view.addView(pad)
        if (!motion.possible) return
        fun corner(v: View, side: Int) = view.addView(v, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM or side).apply { setMargins(dp(12), 0, dp(12), dp(8)) })
        corner(iconButton(R.drawable.ic_tilt, Texts.PAD_TILT, if (motion.on) color.onAccent else color.text, if (motion.on) color.accent else color.soft) { turn(!motion.on) }.apply { isSelected = motion.on }, Gravity.START)
        if (motion.on) corner(iconButton(R.drawable.ic_recenter, Texts.WHEEL_CENTER, fill = color.soft) { motion.center() }, Gravity.END)
    }

    private fun turn(on: Boolean) {
        if (on) motion.start() else motion.stop()
        if (!motion.on) pad.lean(0f, 0f)
        // Aiming must not turn the picture.
        host.still(motion.on)
        showTools()
        if (motion.on && host.store.stillNew("tilt-pad")) host.message(Texts.PAD_TILT, Texts.PAD_TILT_BODY)
    }

    private fun aim() {
        val (x, y) = motion.aiming.stick(FULL, motion.quarter)
        pad.lean(x, y)
    }

    override fun release() {
        if (motion.on) turn(false)
        pad.release()
    }

    private companion object {
        /** Degrees until the stick is all the way out. */
        const val FULL = 25f
    }
}

class DiskPanel(host: MainActivity, kit: Kit, kind: DeviceKind) : Panel(host, kit) {
    override val view: View = with(kit) {
        val image = Engine.current?.image
        val file = File(image?.path.orEmpty())
        val writable = image?.writable == true && kind == DeviceKind.DISK
        // Unknown if it was plugged in again without looking at the list.
        val size = Engine.images.orEmpty().firstOrNull { it.path == image?.path }?.let { ImageScreen.size(it.size) }
        ScrollView(host).apply {
            addView(column(
                card(
                    icon(iconOf(kind), color.text, 56),
                    text(file.name, 22f, bold = true),
                    text(listOfNotNull(size, if (writable) Texts.DISK_WRITABLE else Texts.DISK_READ_ONLY).joinToString(" · "), 15f, color.faint),
                    gap = 8,
                ),
                *(if (writable) arrayOf<View>(
                    row(icon(R.drawable.ic_error, color.text, 26), text(Texts.DISK_END_WRITABLE, 15f).at(weighted()), gap = 14).pad(20, 16)
                        .apply { background = shape(color.card) },
                ) else emptyArray()),
                gap = 12,
            ))
            pad(Kit.EDGE, 8)
        }
    }
}

class SerialPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private var shown = -1
    private val output = kit.text("", 13f).apply {
        typeface = Typeface.MONOSPACE
        setTextIsSelectable(true)
    }
    private val scroll = ScrollView(host).apply {
        addView(output)
        with(kit) { pad(14, 12) }
        background = kit.shape(kit.color.card)
    }
    private val input = EditText(host).apply {
        hint = Texts.SERIAL_INPUT
        textSize = 16f
        setTextColor(kit.color.text)
        setHintTextColor(kit.color.faint)
        background = kit.shape(kit.color.card, 24)
        with(kit) { pad(16, 12) }
        minimumHeight = kit.dp(48)
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEND
        setOnEditorActionListener { _, _, _ ->
            submit()
            true
        }
    }

    override val view: View = with(kit) {
        column(
            text(Texts.SERIAL_HINT, 13f, color.faint),
            scroll.at(fill()),
            row(input.at(weighted()), button(Texts.SEND, Kit.Look.MAIN) { submit() }, gap = 8),
            gap = 10,
        ).pad(Kit.EDGE, 8)
    }

    private fun submit() {
        val text = input.text.toString()
        Engine.send(DeviceKind.SERIAL, (text + "\r\n").toByteArray())
        Engine.serialText.append("› ").append(text).append('\n')
        input.setText("")
        refresh()
    }

    override fun refresh() {
        val now = Engine.serialText.toString()
        if (now.hashCode() == shown) return
        shown = now.hashCode()
        output.text = now.replace("\r", "")
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN); input.requestFocus() }
    }
}

class MidiPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val piano = PianoView(host, kit) { Engine.send(DeviceKind.MIDI, it) }
    private val octave = kit.text("", 16f, bold = true).apply { gravity = Gravity.CENTER }

    override val view: View = with(kit) {
        column(
            text(Texts.MIDI_HINT, 13f, color.faint),
            row(
                button(Texts.OCTAVE_DOWN) { move(-1) }, octave.at(weighted()), button(Texts.OCTAVE_UP) { move(1) }, gap = 8,
            ),
            piano.at(fill()),
            gap = 10,
        ).pad(Kit.EDGE, 8)
    }

    init {
        move(0)
    }

    private fun move(by: Int) {
        piano.shift(by)
        octave.text = Texts.octave(piano.octave - 1)
    }

    override fun release() = piano.release()
}
