// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import app.plugas.Engine
import app.plugas.R
import app.plugas.core.ConsumerKey
import app.plugas.core.DeviceKind
import app.plugas.core.Key
import app.plugas.core.KeyStroke
import app.plugas.core.KeyboardReport
import app.plugas.core.Layouts
import app.plugas.core.Mod
import java.io.File

/** The controls for one plugged device. */
abstract class Panel(val host: MainActivity) {
    val kit: Kit get() = host.kit
    abstract val view: View
    open fun refresh() {}

    /** Let go of everything that is held down. */
    open fun release() {}

    companion object {
        fun create(host: MainActivity, kind: DeviceKind, all: List<DeviceKind>): Panel = when (kind) {
            DeviceKind.KEYBOARD -> KeyboardPanel(host)
            DeviceKind.MOUSE -> MousePanel(host, DeviceKind.KEYBOARD in all)
            DeviceKind.GAMEPAD -> GamepadPanel(host)
            DeviceKind.DISK, DeviceKind.CDROM -> DiskPanel(host, kind)
            DeviceKind.SERIAL -> SerialPanel(host)
            DeviceKind.MIDI -> MidiPanel(host)
            else -> throw IllegalArgumentException(kind.name)
        }
    }
}

class KeyboardPanel(host: MainActivity) : Panel(host) {
    private val layout = Layouts.US.layout
    private var held = 0
    private var before = ""
    private var ignore = false
    private val modifiers = LinkedHashMap<Int, View>()
    private val skipped = kit.text("", 13f, kit.color.danger)
    private val keys = kit.column(gap = 0)

    /** Whatever changes in here is typed on the computer at once, deletions included. */
    private val live = field("点这里，打什么电脑就出什么").apply {
        // The password type keeps the phone's keyboard from rewriting words behind our back.
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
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

    private val long = field("或者在这里写好一段，一次打过去").apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        maxLines = 5
    }

    override val view: View = with(kit) {
        ScrollView(context).apply {
            addView(column(
                live,
                strip(modifierKey("Ctrl", Mod.CTRL), modifierKey("Shift", Mod.SHIFT), modifierKey("Alt", Mod.ALT), modifierKey("Win", Mod.GUI)),
                strip(key("Esc", Key.ESC), key("Tab", Key.TAB), key("回车", Key.ENTER), key("退格", Key.BACKSPACE), key("Del", Key.DELETE)),
                strip(key("←", Key.LEFT), key("↑", Key.UP), key("↓", Key.DOWN), key("→", Key.RIGHT)),
                strip(key("Home", Key.HOME), key("End", Key.END), key("上翻", Key.PAGE_UP), key("下翻", Key.PAGE_DOWN), key("截屏", Key.PRINT_SCREEN)),
                scrolling(*Array(12) { key("F${it + 1}", Key.F1 + it) }),
                text("常用操作（Windows）", 14f, color.faint, bold = true).pad(4, 6),
                scrolling(
                    shortcut("复制", Mod.CTRL, 'c'), shortcut("粘贴", Mod.CTRL, 'v'), shortcut("撤销", Mod.CTRL, 'z'),
                    shortcut("全选", Mod.CTRL, 'a'), shortcut("保存", Mod.CTRL, 's'),
                ),
                scrolling(
                    shortcut("显示桌面", Mod.GUI, 'd'), shortcut("锁屏", Mod.GUI, 'l'), shortcut("运行", Mod.GUI, 'r'),
                    button("切换窗口") { tap(Key.TAB, Mod.ALT) },
                    button("任务管理器") { tap(Key.ESC, Mod.CTRL or Mod.SHIFT) },
                ),
                text("发一段文字", 14f, color.faint, bold = true).pad(4, 6),
                long,
                skipped,
                button("打到电脑上", Kit.Look.MAIN) { sendLong() },
                text("USB 键盘只能发按键，打不出中文；电脑要用英文（美国）键盘布局，并切到英文输入。", 13f, color.faint).pad(4, 4),
                space(16),
                gap = 8,
            ))
            pad(16, 8)
        }
    }

    init {
        skipped.visibility = View.GONE
    }

    private fun field(hintText: String) = EditText(host).apply {
        hint = hintText
        textSize = 16f
        setTextColor(kit.color.text)
        setHintTextColor(kit.color.faint)
        background = kit.shape(kit.color.card, 16)
        with(kit) { pad(16, 14) }
        layoutParams = kit.matchWide()
    }

    private fun strip(vararg v: View) = with(kit) {
        for (b in v) b.layoutParams = weighted()
        row(*v, gap = 6)
    }

    private fun scrolling(vararg v: View) = HorizontalScrollView(host).apply {
        isHorizontalScrollBarEnabled = false
        addView(kit.row(*v, gap = 6))
    }

    private fun narrow(v: View) = v.apply { with(kit) { pad(6, 8) } }

    private fun key(label: String, usage: Int) = narrow(kit.button(label, Kit.Look.PLAIN) { tap(usage) }).apply {
        minimumWidth = kit.dp(52)
    }

    private fun shortcut(label: String, modifier: Int, letter: Char) =
        kit.button(label) { tap(Key.letter(letter), modifier) }

    private fun modifierKey(label: String, bit: Int): View = narrow(kit.button(label, Kit.Look.PLAIN) {
        held = held xor bit
        // Windows opens the start menu when its key is tapped alone, so send the press right away.
        Engine.send(DeviceKind.KEYBOARD, KeyboardReport.press(held))
        showModifiers()
    }).also { modifiers[bit] = it }

    private fun showModifiers() {
        for ((bit, v) in modifiers) {
            v.background = kit.pressable(if (held and bit != 0) kit.color.accent else kit.color.inset, 24)
            v.alpha = if (held and bit != 0) 0.85f else 1f
        }
    }

    private fun tap(usage: Int, extra: Int = 0) {
        play(listOf(KeyStroke(usage, extra)))
    }

    /** Held modifiers apply to the next key only, like on a phone keyboard. */
    private fun play(strokes: List<KeyStroke>) {
        val all = strokes.mapIndexed { i, s -> if (i == 0) s.copy(modifiers = s.modifiers or held) else s }
        KeyboardReport.sequence(all).forEach { Engine.send(DeviceKind.KEYBOARD, it) }
        if (held != 0 && strokes.isNotEmpty()) {
            held = 0
            showModifiers()
        }
    }

    private fun typed(now: String) {
        if (ignore) return
        val edit = layout.edit(before, now)
        before = now
        play(edit.strokes)
        note(edit.skipped)
        // Starting afresh now and then keeps the comparison short. The computer keeps its text.
        if (now.length > 200) restart()
    }

    private fun restart() {
        ignore = true
        live.setText("")
        before = ""
        ignore = false
    }

    private fun sendLong() {
        val text = layout.type(long.text.toString())
        if (text.strokes.size > LIMIT) {
            note("", "一次最多打 $LIMIT 个字符，请分几次发。")
            return
        }
        play(text.strokes)
        note(text.skipped)
    }

    private fun note(characters: String, message: String = "这些字符打不出来，已跳过：${characters.take(20)}") {
        skipped.visibility = if (characters.isEmpty() && message.startsWith("这些")) View.GONE else View.VISIBLE
        skipped.text = message
    }

    override fun release() {
        held = 0
        showModifiers()
        Engine.send(DeviceKind.KEYBOARD, KeyboardReport.RELEASE)
    }

    private companion object {
        /** Two reports per character have to fit in the helper's queue. */
        const val LIMIT = 2000
    }
}

class MousePanel(host: MainActivity, withKeyboard: Boolean) : Panel(host) {
    private val pad = TouchPad(host, kit) { Engine.send(DeviceKind.MOUSE, it) }

    override val view: View = with(kit) {
        column(
            pad.at(fill()),
            row(
                HoldButton(context, kit, "左键") { down -> pad.button(1, down) }.at(weighted(dp(64))),
                HoldButton(context, kit, "右键") { down -> pad.button(2, down) }.at(weighted(dp(64))),
                gap = 10,
            ),
            row(text("速度", 13f, color.faint), SeekBar(context).apply {
                max = 100
                progress = host.store.pointerSpeed
                pad.speed = progress
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) { pad.speed = value }
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) { host.store.pointerSpeed = bar.progress }
                })
            }.at(weighted()), gap = 8),
            row(
                media("上一首", R.drawable.ic_skip_previous, ConsumerKey.PREVIOUS),
                media("播放或暂停", R.drawable.ic_play_pause, ConsumerKey.PLAY_PAUSE),
                media("下一首", R.drawable.ic_skip_next, ConsumerKey.NEXT),
                media("静音", R.drawable.ic_volume_off, ConsumerKey.MUTE),
                media("音量减", R.drawable.ic_volume_down, ConsumerKey.VOLUME_DOWN),
                media("音量加", R.drawable.ic_volume_up, ConsumerKey.VOLUME_UP),
            ),
            *(if (withKeyboard) arrayOf<View>(slides()) else emptyArray()),
            gap = 10,
        ).pad(16, 8)
    }

    private fun media(label: String, icon: Int, usage: Int) = with(kit) {
        iconButton(icon, label) {
            Engine.send(DeviceKind.MOUSE, ConsumerKey.report(usage))
            Engine.send(DeviceKind.MOUSE, ConsumerKey.RELEASE)
        }.at(LinearLayout.LayoutParams(0, dp(48), 1f))
    }

    private fun slides() = with(kit) {
        row(
            button("上一页") { press(Key.PAGE_UP) }.at(weighted()),
            button("放映") { press(Key.F1 + 4) }.at(weighted()),
            button("下一页") { press(Key.PAGE_DOWN) }.at(weighted()),
            gap = 8,
        )
    }

    private fun press(usage: Int) =
        KeyboardReport.sequence(listOf(KeyStroke(usage))).forEach { Engine.send(DeviceKind.KEYBOARD, it) }

    override fun release() = pad.release()
}

class GamepadPanel(host: MainActivity) : Panel(host) {
    private val pad = GamepadView(host, kit) { Engine.send(DeviceKind.GAMEPAD, it) }
    override val view: View get() = pad
    override fun release() = pad.release()
}

class DiskPanel(host: MainActivity, kind: DeviceKind) : Panel(host) {
    override val view: View = with(kit) {
        val image = Engine.current?.image
        val file = File(image?.path.orEmpty())
        val writable = image?.writable == true && kind == DeviceKind.DISK
        column(
            card(
                row(icon(iconOf(kind), color.accent, 32), column(
                    text(file.name, 17f, bold = true),
                    text(if (writable) "电脑可以读写" else "电脑只能读", 13f, color.faint),
                    gap = 2,
                ).at(weighted()), gap = 14),
                gap = 10,
            ),
            card(
                text("用完怎么拔", 17f, bold = true),
                text(
                    if (writable) "先在电脑上弹出（安全删除）U 盘，再点右上角“断开并恢复”。直接断开可能弄坏里面的文件。\n\n插着的时候，不要在手机上打开、移动或删除这个镜像。"
                    else "电脑只是读取，不会改动镜像，用完直接点右上角“断开并恢复”。",
                    15f, color.faint,
                ),
            ),
            gap = 12,
        ).pad(16, 8)
    }
}

class SerialPanel(host: MainActivity) : Panel(host) {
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
        hint = "发给电脑的文字"
        textSize = 16f
        setTextColor(kit.color.text)
        setHintTextColor(kit.color.faint)
        background = kit.shape(kit.color.card, 24)
        with(kit) { pad(16, 12) }
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEND
        setOnEditorActionListener { _, _, _ ->
            submit()
            true
        }
    }

    override val view: View = with(kit) {
        column(
            text("电脑上打开对应的 COM 口就能互发文字，波特率随便选。Windows 在设备管理器的“端口”里能看到编号。", 13f, color.faint),
            scroll.at(fill()),
            row(input.at(weighted()), button("发送", Kit.Look.MAIN) { submit() }, gap = 8),
            gap = 10,
        ).pad(16, 8)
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

class MidiPanel(host: MainActivity) : Panel(host) {
    private val piano = PianoView(host, kit) { Engine.send(DeviceKind.MIDI, it) }
    private val octave = kit.text("", 16f, bold = true).apply { gravity = Gravity.CENTER }

    override val view: View = with(kit) {
        column(
            text("在电脑的编曲软件里把 MIDI 输入选成 PlugAs。横过手机，琴键更宽。", 13f, color.faint),
            row(
                button("低八度") { move(-1) }, octave.at(weighted()), button("高八度") { move(1) }, gap = 8,
            ),
            piano.at(fill()),
            gap = 10,
        ).pad(16, 8)
    }

    init {
        move(0)
    }

    private fun move(by: Int) {
        piano.shift(by)
        octave.text = "C${piano.octave - 1} 起"
    }

    override fun release() = piano.release()
}
