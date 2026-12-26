// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.Phase
import app.plugas.R
import app.plugas.Root
import app.plugas.Way
import app.plugas.core.Category
import app.plugas.core.DeviceKind
import app.plugas.core.PlugRequest
import app.plugas.core.ProbeResult
import app.plugas.core.Room
import app.plugas.core.ScanReport
import app.plugas.core.Stage
import app.plugas.core.Support
import app.plugas.core.WirelessHid
import java.io.File

/** What the phone can become, one block of colour for each of the six categories. */
class HomeScreen(host: MainActivity) : Screen(host) {
    private val left = kit.column()
    private val right = kit.column()
    private val leftScroll = scroll(left)
    private val rightScroll = scroll(right)
    override val view: View = with(kit) {
        row(leftScroll.at(weighted(ViewGroup.LayoutParams.MATCH_PARENT)), rightScroll.at(weighted(ViewGroup.LayoutParams.MATCH_PARENT)))
    }
    private val devices = Devices(host)

    /** On a wide screen the devices of this category are listed next to the blocks. */
    private var open = Category.CONTROL
    private var wide = false

    private fun scroll(content: View) = ScrollView(host).apply {
        addView(content)
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        with(kit) { pad(Kit.EDGE, 12) }
    }

    override fun refresh() {
        wide = host.resources.configuration.screenWidthDp >= WIDE
        left.removeAllViews()
        right.removeAllViews()
        val report = Engine.report
        val ready = report != null && Engine.phase != Phase.SCANNING && Engine.root != Root.ASKING
        rightScroll.visibility = if (wide && ready) View.VISIBLE else View.GONE
        add(left, top(), 0)
        val asking = Engine.phase == Phase.SCANNING || Engine.root == Root.ASKING
        // Someone who has just installed the app should first read what it is for.
        if (report != null || asking) add(left, status(), 14) else add(left, introduction(), 10)
        if (report == null || !ready) {
            if (!asking) add(left, rootCard(), 18)
            if (!asking) bluetoothCard()
            if (!asking) printed(left)
            preview()
            return
        }
        // While USB is being switched everything stays in its place, only paler and out of reach.
        val idle = Engine.phase == Phase.IDLE
        devices.usbCard(report)?.let { add(left, it, 12) }
        if (idle && report.room == Room.OPEN && (report.lastFailure.isNotEmpty() || ProbeResult.CRASHED in report.probes.values)) add(left, crashCard(report), 12)
        // It worked before and was refused now, so everything below would fail without a word.
        if (idle && Engine.root == Root.REFUSED) add(left, rootCard(), 12)
        val from = left.childCount
        blocks(report)
        val side = if (wide) right else left
        if (wide) {
            add(side, kit.heading(Texts.name(open)), 4)
            for (k in devices.sorted(open, report)) add(side, devices.row(k, report), 10)
        }
        lastUsed(side, report)
        with(kit) {
            if (host.store.lastCheck.isEmpty() && MainActivity.checkable(report) != null) {
                add(side, button(Texts.CHECK_TITLE, icon = R.drawable.ic_check_circle) { if (!Engine.isBusy) host.askCheck() }, 12)
            }
            val open = report.room == Room.OPEN
            add(side, row(
                *(if (open) arrayOf(button(Texts.COMBO, Kit.Look.PLAIN, R.drawable.ic_layers) { if (!Engine.isBusy) host.open(ComboScreen(host)) }.at(weighted())) else emptyArray()),
                button(Texts.RESULT, Kit.Look.PLAIN, R.drawable.ic_check_circle) { if (!Engine.isBusy) host.open(ResultScreen(host)) }.at(weighted()),
                gap = 12,
            ), 12)
            // Whoever needs this is in a hurry, so it is not left to the diagnostics page alone.
            if (open) add(side, button(Texts.RECOVER_SHORT, Kit.Look.PLAIN, R.drawable.ic_settings_backup_restore) { if (!Engine.isBusy) host.recover() }, 12)
            add(side, text(Texts.UNTESTED_SHORT, 12f, color.faint).apply { gravity = Gravity.CENTER }, 16)
        }
        printed(side)
        for (i in from until left.childCount) left.getChildAt(i).alpha = if (idle) 1f else 0.35f
        right.alpha = if (idle) 1f else 0.35f
    }

    private fun add(to: LinearLayout, v: View, top: Int) = to.addView(v, kit.matchWide().apply { topMargin = kit.dp(top) })

    private fun top() = with(kit) {
        row(
            chip(R.drawable.ic_plug, Tone.CONTROL.fill, Tone.CONTROL.ink, 38, 34),
            text(Texts.APP, 27f, bold = true).at(weighted().apply { marginStart = dp(6) }).apply { isAccessibilityHeading = true },
            iconButton(R.drawable.ic_info, Texts.ABOUT_TITLE, color.faint) { host.open(AboutScreen(host)) },
            iconButton(R.drawable.ic_bug_report, Texts.DIAGNOSE, color.faint) { host.open(DiagnosticsScreen(host)) },
            gap = 4,
        )
    }

    private fun status() = with(kit) {
        val waiting = when {
            Engine.root == Root.ASKING -> Texts.ROOT_ASKING
            Engine.phase == Phase.SCANNING -> Texts.SCANNING
            Engine.phase == Phase.CHECKING -> Texts.CHECKING
            Engine.phase == Phase.PLUGGING -> Texts.opening(Engine.way)
            Engine.phase == Phase.UNPLUGGING -> Texts.closing(Engine.way)
            else -> null
        }
        val words = if (waiting != null) text(waiting, 19f, WHITE, bold = true)
        else text(Texts.NOW_NORMAL, 19f, WHITE, bold = true)
        val sign = if (waiting != null) ProgressBar(host).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(YELLOW)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        } else CableView(host, WHITE, YELLOW, YELLOW).at(LinearLayout.LayoutParams(dp(64), dp(38)))
        row(words.at(weighted()), sign, gap = 12).pad(22, 14).apply {
            background = shape(color.block)
            minimumHeight = dp(72)
        }
    }

    private fun introduction() = with(kit) {
        text(Texts.TAGLINE, 24f, bold = true).pad(4, 6)
    }

    private fun rootCard() = with(kit) {
        val tone = Tone.CONTROL
        column(
            text(Texts.ROOT_TITLE, 24f, tone.ink, bold = true),
            text(if (Engine.root == Root.REFUSED) Texts.ROOT_REFUSED else Texts.ROOT_BODY, 15f, tone.ink),
            row(text(Texts.ROOT_BUTTON, 16f, tone.deep, bold = true)).pad(18, 12).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(52)
                background = pressable(WHITE, 26, tone.deep)
                tappable(Texts.ROOT_BUTTON) { Engine.scan() }
            }.at(matchWide().apply { topMargin = dp(8) }),
            gap = 8,
        ).pad(22, 22).apply { background = shape(tone.fill) }
    }

    private fun way(sign: Int, name: String) = with(kit) { row(icon(sign, color.faint, 18), text(name, 13f, color.faint).at(weighted()), gap = 8) }

    /** What works without root, so that nobody has to stop at the card above. */
    private fun bluetoothCard() = with(kit) {
        val kinds = WirelessHid.kinds.filter { devices.wireless(it) }.sorted()
        val touched = listOf(DeviceKind.NFC_TAG, DeviceKind.SECURITY_KEY).filter { devices.touching(it) }
        val alone = listOf(DeviceKind.REMOTE, DeviceKind.BEACON).filter { devices.alone(it) }
        if (kinds.isEmpty() && touched.isEmpty() && alone.isEmpty()) return@with
        fun line(all: List<DeviceKind>, how: String, go: (DeviceKind) -> Unit) = row(*(all.map { k ->
            column(
                chip(iconOf(k), Tone.of(k).fill, Tone.of(k).ink, if (host.resources.configuration.screenWidthDp < 360) 44 else 52),
                text(Texts.name(k), 12f).at(wrap()).apply { gravity = Gravity.CENTER },
                gap = 6,
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                tappable(Texts.name(k) + ", " + how) { go(k) }
            }.at(weighted())
        } + List(maxOf(0, kinds.size - all.size)) { space(1).at(weighted()) }).toTypedArray()).apply { gravity = Gravity.TOP }
        val last = host.store.last?.takeIf { host.store.way == Way.BLUETOOTH }
        add(left, card(
            text(Texts.BT_FREE_TITLE, 20f, bold = true),
            *(if (kinds.isEmpty()) emptyArray() else arrayOf<View>(way(R.drawable.ic_bluetooth, Texts.WAY_BLUETOOTH), line(kinds, Texts.OVER_BLUETOOTH) { devices.air(it) })),
            *(if (touched.isEmpty()) emptyArray() else arrayOf<View>(way(R.drawable.ic_contactless, Texts.WAY_NFC), line(touched, Texts.OVER_NFC) { devices.touch(it) })),
            *(if (alone.isEmpty()) emptyArray() else arrayOf<View>(way(R.drawable.ic_mobile, Texts.WAY_ALONE), line(alone, Texts.WAY_ALONE) { if (!Engine.isBusy) host.open(Alone.screen(it, host)) })),
            gap = 12,
        ), 12)
        if (last != null) lastUsed(left, null)
    }

    /** Before the check nothing is known about this phone, so this only shows what the app is about. */
    private fun preview() = with(kit) {
        for (part in Category.values().toList().chunked(3)) add(left, row(*part.map { c ->
            val tone = Tone.of(c)
            column(icon(iconOf(c), tone.ink, 26), text(Texts.name(c), 15f, tone.ink, bold = true), gap = 6).pad(14, 14).apply {
                background = pressable(tone.fill, 22, tone.ink)
                val names = Texts.names(DeviceKind.values().filter { it.category == c })
                tappable(Texts.name(c) + ", " + names) { host.message(Texts.name(c), names) }
            }.at(weighted())
        }.toTypedArray(), gap = 10), 12)
        add(left, text(Texts.UNTESTED, 13f, color.faint).pad(4, 0), 16)
    }

    private fun crashCard(report: ScanReport) = with(kit) {
        val names = report.lastFailure.split(",").mapNotNull { n -> DeviceKind.values().firstOrNull { it.name == n } }
        card(
            row(icon(R.drawable.ic_error, color.danger, 24), text(Texts.crashed(names), 14f).at(weighted()), gap = 12),
            button(Texts.CRASH_BUTTON) { Engine.forgetCrashes() },
            gap = 12,
        )
    }

    private fun blocks(report: ScanReport) = with(kit) {
        val high = ViewGroup.LayoutParams.MATCH_PARENT
        add(left, big(report), 12)
        add(left, row(
            block(Category.STORAGE, report, 24f).at(weighted(high)), block(Category.MEDIA, report, 24f).at(weighted(high)), gap = 12,
        ).apply { gravity = Gravity.FILL_VERTICAL }, 12)
        add(left, row(
            block(Category.MUSIC, report, 20f).at(weighted(high)), block(Category.DEVELOP, report, 20f).at(weighted(high)),
            block(Category.SECURITY, report, 20f).at(weighted(high)), gap = 12,
        ).apply { gravity = Gravity.FILL_VERTICAL }, 12)
    }

    private fun visit(c: Category) {
        if (Engine.isBusy) return
        if (!wide) return host.open(CategoryScreen(host, c))
        open = c
        refresh()
    }

    /** The most used category shows its devices right away. */
    private fun big(report: ScanReport): View = with(kit) {
        val tone = Tone.CONTROL
        val words = text(Texts.name(Category.CONTROL), 29f, tone.ink, bold = true)
        val kinds = devices.sorted(Category.CONTROL, report).let { it.chunked((it.size + 1) / 2) }.map { some -> row(*some.map { round(it, report).at(weighted()) }.toTypedArray()).apply { gravity = Gravity.TOP } }
        val ways = devices.ways(report, tone.ink, tone.deep) { refresh() }
        val content = column(words, ways, *kinds.toTypedArray(), gap = 14).pad(20, 18)
        FrameLayout(host).apply {
            background = pressable(tone.fill, ink = tone.ink)
            clipToOutline = true
            addView(icon(R.drawable.ic_mouse, tone.ink and 0x00FFFFFF or 0x26000000), FrameLayout.LayoutParams(dp(58), dp(58), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(10), dp(18), 0) })
            addView(content)
            tappable(Texts.more(Texts.name(Category.CONTROL))) { visit(Category.CONTROL) }
        }
    }

    private fun round(kind: DeviceKind, report: ScanReport): View = with(kit) {
        val tone = Tone.CONTROL
        val works = devices.works(kind, report)
        val size = if (host.resources.configuration.screenWidthDp < 360) 44 else 52
        column(
            FrameLayout(host).apply {
                addView(icon(iconOf(kind), if (works) tone.deep else tone.ink), FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                // Not only another colour: what can't be used is an empty ring.
                background = if (works) shape(WHITE, 26) else outline(tone.ink and 0x00FFFFFF or 0x80000000.toInt(), 26)
            }.at(LinearLayout.LayoutParams(dp(size), dp(size))),
            text(Texts.name(kind), 12f, tone.ink).at(wrap()).apply { gravity = Gravity.CENTER },
            gap = 6,
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            tappable(Texts.name(kind) + ", " + devices.note(kind, report)) { devices.tap(kind, report) }
        }
    }

    private fun block(c: Category, report: ScanReport, size: Float): View = with(kit) {
        val tone = Tone.of(c)
        val kinds = DeviceKind.values().filter { it.category == c }
        val works = kinds.filter { devices.works(it, report) }
        val note = when {
            works.isNotEmpty() -> Texts.names(works)
            kinds.any { devices.verdict(it, report).support != Support.NO } -> Texts.PLANNED_SHORT
            kinds.all { it.stage == Stage.PLANNED } && report.room == Room.UNTRIED -> Texts.PLANNED_SHORT
            report.room == Room.UNTRIED -> Texts.UNTRIED_SHORT
            else -> Texts.NO_SHORT
        }
        column(
            icon(iconOf(c), tone.ink, if (size > 22) 40 else 32),
            space(1).at(fill()),
            text(Texts.name(c), size, tone.ink, bold = true),
            text(note, 12f, tone.ink),
        ).pad(if (size > 22) 18 else 14, 16).apply {
            minimumHeight = dp(if (size > 22) 140 else 128)
            background = pressable(tone.fill, ink = tone.ink)
            tappable(Texts.name(c) + ", " + note) { visit(c) }
            if (wide && open == c) isSelected = true
        }
    }

    /** Printed pages stay after the printer is unplugged. */
    private fun printed(to: LinearLayout) = with(kit) {
        val all = Engine.tray.papers
        if (all.isEmpty()) return@with
        add(to, row(
            icon(R.drawable.ic_print, color.text, 26),
            text(Texts.PRINTS, 16f, bold = true).at(weighted()),
            text("${all.size}", 15f, color.faint).at(wrap()),
            gap = 14,
        ).pad(18, 12).apply {
            minimumHeight = dp(64)
            background = pressable(color.card, 24, color.text)
            tappable("${Texts.PRINTS}, ${all.size}") { host.open(PrintsScreen(host)) }
        }, 12)
    }

    private fun lastUsed(to: LinearLayout, report: ScanReport?) = with(kit) {
        val air = host.store.way == Way.BLUETOOTH
        val touch = host.store.way == Way.NFC
        val last = host.store.last?.takeIf { r -> r.kinds.all { if (air) devices.wireless(it) else if (touch) devices.touching(it) else report != null && devices.wired(it, report) } }
        val pair = PlugRequest(setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE))
        val offer = last ?: pair.takeIf { r -> report != null && r.kinds.all { devices.wired(it, report) } } ?: return@with
        val wireless = last != null && air
        val screen = DeviceKind.SCREEN in offer.kinds
        add(to, heading(if (last != null) Texts.LAST else Texts.POPULAR), 20)
        val signs = offer.kinds.sorted().take(3).map { icon(iconOf(it), color.text, 26) }
        val file = offer.image?.let { File(it.path).name } ?: if (wireless) Texts.OVER_BLUETOOTH else if (last != null && touch) Texts.OVER_NFC else null
        add(to, row(
            row(*signs.toTypedArray(), gap = 8),
            column(
                text(Texts.names(offer.kinds), 16f, bold = true),
                *(if (file != null) arrayOf<View>(text(file, 12f, color.faint)) else emptyArray()),
            ).at(weighted()),
            button(if (screen || last != null && touch) Texts.OPEN else if (wireless) Texts.CONNECT else Texts.PLUG, Kit.Look.MAIN) {
                when {
                    Engine.isBusy -> Unit
                    screen -> host.goScreen()
                    wireless -> host.goWireless(offer, host.store.host)
                    last != null && touch -> devices.touch(offer.kinds.first())
                    else -> host.plug(offer)
                }
            },
            gap = 12,
        ).pad(18, 12).apply { background = shape(color.card) }, 8)
    }

    companion object {
        private const val WIDE = 600
        private const val WHITE = -1
        private const val YELLOW = 0xFFFFC61A.toInt()

        fun needsImage(kinds: Set<DeviceKind>) = DeviceKind.DISK in kinds || DeviceKind.CDROM in kinds
    }
}
