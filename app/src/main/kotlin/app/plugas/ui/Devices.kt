// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.R
import app.plugas.Radio
import app.plugas.Way
import app.plugas.core.Category
import app.plugas.core.Compatibility
import app.plugas.core.DeviceKind
import app.plugas.core.PlugRequest
import app.plugas.core.Reason
import app.plugas.core.ScanReport
import app.plugas.core.Stage
import app.plugas.core.Support
import app.plugas.core.Verdict
import app.plugas.core.WirelessHid

/** What the lists say about a device, and what happens when it is tapped. */
class Devices(private val host: MainActivity) {
    private val kit = host.kit

    fun verdict(kind: DeviceKind, report: ScanReport): Verdict = if (kind == DeviceKind.SCREEN) screen() else Compatibility.verdict(kind, report)

    /** Has nothing to do with the kernel. */
    private fun screen() = when {
        Engine.screen != null -> Verdict(Support.YES)
        Build.VERSION.SDK_INT < 33 -> Verdict(Support.NO, Reason.OLD_ANDROID)
        else -> Verdict(Support.NO, Reason.NO_DIRECT)
    }

    /** Can be used with a cable right now, in this app or in Android's own. */
    fun wired(kind: DeviceKind, report: ScanReport) = kind.stage != Stage.PLANNED && verdict(kind, report).support != Support.NO

    /** Can be used over Bluetooth, as far as is known. */
    fun wireless(kind: DeviceKind) = kind in WirelessHid.kinds && Engine.radio != Radio.NONE && Engine.radio != Radio.CLOSED

    fun works(kind: DeviceKind, report: ScanReport) = wired(kind, report) || wireless(kind)

    /** What works on this phone comes first. */
    fun sorted(category: Category, report: ScanReport) =
        DeviceKind.values().filter { it.category == category }.sortedBy {
            if (works(it, report)) 0 else if (verdict(it, report).support != Support.NO) 1 else 2
        }

    fun note(kind: DeviceKind, report: ScanReport): String {
        val v = verdict(kind, report)
        return when {
            v.support == Support.NO && wireless(kind) -> Texts.OVER_BLUETOOTH
            v.support != Support.YES -> Texts.reason(v.reason)
            kind.stage == Stage.PLANNED -> Texts.PLANNED_SHORT
            kind.stage == Stage.SYSTEM -> Texts.SECTION_SYSTEM
            host.store.feedback(kind) == Store.GOOD -> Texts.CONFIRMED
            host.store.feedback(kind) == Store.BAD -> Texts.REPORTED_BAD
            else -> Texts.NOT_CONFIRMED
        }
    }

    /**
     * One line of a list. That nobody has confirmed a device yet is said once below the list, not in
     * every line. [end] stands at its right side, a check mark or a dash if left out.
     */
    fun row(kind: DeviceKind, report: ScanReport, end: View? = null, onTap: () -> Unit = { tap(kind, report) }): View = with(kit) {
        val works = works(kind, report)
        val tone = Tone.of(kind)
        val note = note(kind, report).takeUnless { it == Texts.NOT_CONFIRMED }
        val about = Texts.describe(kind)
        val sign = end ?: when {
            !works -> text("–", 20f, color.faint)
            else -> icon(R.drawable.ic_check_circle, color.good, 26)
        }
        row(
            if (works) chip(iconOf(kind), tone.fill, tone.ink) else chip(iconOf(kind), color.inset, color.faint),
            column(
                text(Texts.name(kind), 17f, if (works) color.text else color.faint, bold = true),
                *(if (about.isEmpty()) emptyArray() else arrayOf<View>(text(about, 13f, color.faint))),
                *(if (note == null) emptyArray() else arrayOf<View>(
                    text(note, 12f, if (works && verdict(kind, report).support == Support.UNKNOWN) color.danger else color.faint),
                )),
                gap = 1,
            ).at(weighted()),
            sign,
            gap = 14,
        ).pad(14, 12).apply {
            background = pressable(color.card, 24)
            minimumHeight = dp(68)
            tappable(listOfNotNull(Texts.name(kind), about.ifEmpty { null }, note).joinToString(", "), onTap)
        }
    }

    fun tap(kind: DeviceKind, report: ScanReport) {
        val v = verdict(kind, report)
        when {
            Engine.isBusy -> Unit
            wireless(kind) -> choose(kind, report)
            // Some phones have a camera mode of their own where ours can't work.
            v.support == Support.NO && kind == DeviceKind.WEBCAM -> explainSystem(kind)
            v.support == Support.NO -> host.message(Texts.cant(kind), Texts.cantBody(v.reason))
            kind.stage == Stage.PLANNED -> host.message(Texts.planned(kind), Texts.PLANNED_BODY)
            kind.stage == Stage.SYSTEM -> explainSystem(kind)
            kind == DeviceKind.SCREEN -> host.goScreen()
            HomeScreen.needsImage(setOf(kind)) -> host.open(ImageScreen(host, setOf(kind)))
            else -> plug(kind, report)
        }
    }

    private fun plug(kind: DeviceKind, report: ScanReport) {
        host.prefer = kind
        host.plug(PlugRequest(if (kind in PAIR && !Compatibility.check(PAIR, report).blocked) PAIR else setOf(kind)))
    }

    /** Asks for cable or Bluetooth if there is a choice, with the way that was taken last time on top. */
    private fun choose(kind: DeviceKind, report: ScanReport) {
        if (!wired(kind, report)) return air(kind)
        val ways = listOf(Choice(Texts.WAY_USB) { plug(kind, report) }, Choice(Texts.WAY_BLUETOOTH) { air(kind) })
        host.ask(Texts.wayTitle(kind), Texts.WAY_BODY, null, *(if (host.store.way == Way.BLUETOOTH) ways.reversed() else ways).toTypedArray())
    }

    /** Over Bluetooth, with or without root. */
    fun air(kind: DeviceKind) {
        if (Engine.isBusy) return
        host.prefer = kind
        host.goWireless(PlugRequest(if (kind in PAIR) PAIR else setOf(kind)))
    }

    private fun explainSystem(kind: DeviceKind) {
        val network = kind == DeviceKind.NETWORK
        val page = if (network) "com.android.settings.TetherSettings" else "com.android.settings.Settings\$UsbDetailsActivity"
        host.ask(
            Texts.name(kind), if (network) Texts.TETHER_BODY else Texts.WEBCAM_BODY, null,
            Choice(Texts.OPEN_SETTINGS) { openSettings(Intent().setClassName("com.android.settings", page)) },
            Choice(Texts.CANCEL),
        )
    }

    private fun openSettings(intent: Intent) {
        try {
            host.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            host.startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: SecurityException) {
            host.startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private companion object {
        /** Both or neither is what people expect at a computer, and changing over then takes no unplugging. */
        val PAIR = setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE)
    }
}

/** The devices of one category. */
class CategoryScreen(host: MainActivity, private val category: Category) : Screen(host) {
    private val list = kit.column()
    private val devices = Devices(host)
    override val view: View = with(kit) { ScrollView(host).apply { addView(list); isVerticalScrollBarEnabled = false; pad(Kit.EDGE, 12) } }

    override fun refresh(): Unit = with(kit) {
        list.removeAllViews()
        val report = Engine.report ?: return host.show(HomeScreen(host))
        val tone = Tone.of(category)
        fun add(v: View, top: Int) = list.addView(v, matchWide().apply { topMargin = dp(top) })
        add(FrameLayout(host).apply {
            background = shape(tone.fill)
            addView(icon(iconOf(category), tone.ink and 0x00FFFFFF or 0x30000000), FrameLayout.LayoutParams(dp(92), dp(92), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(16), dp(10)) })
            addView(column(
                iconButton(R.drawable.ic_arrow_back, Texts.BACK, tone.ink) { host.goBack() },
                text(Texts.name(category), 32f, tone.ink, bold = true).apply { isAccessibilityHeading = true }.pad(12, 0),
                gap = 4,
            ).pad(10, 10).apply { setPadding(dp(10), dp(8), dp(10), dp(18)) })
        }, 0)
        for (kind in devices.sorted(category, report)) add(devices.row(kind, report), 12)
        add(text(Texts.UNTESTED, 12f, color.faint).pad(6, 0), 16)
        add(space(16), 0)
    }
}

/** Everything the check found out about this phone, sorted by what can be used. */
class ResultScreen(host: MainActivity) : Screen(host) {
    private val list = kit.column()
    private val devices = Devices(host)
    override val view: View = with(kit) {
        column(
            ScrollView(host).apply { addView(list); isVerticalScrollBarEnabled = false; pad(Kit.EDGE, 12) }.at(fill()),
            column(button(Texts.START, Kit.Look.MAIN) { host.show(HomeScreen(host)) }).pad(Kit.EDGE, 12),
        )
    }

    override fun refresh(): Unit = with(kit) {
        list.removeAllViews()
        val report = Engine.report ?: return host.show(HomeScreen(host))
        fun add(v: View, top: Int) = list.addView(v, matchWide().apply { topMargin = dp(top) })
        add(header(Texts.RESULT) { host.goBack() }, 0)

        val all = DeviceKind.values().toList()
        val possible = all.filter { devices.verdict(it, report).support != Support.NO || devices.wireless(it) }
        val ready = possible.filter { it.stage == Stage.BUILT_IN }
        val system = possible.filter { it.stage == Stage.SYSTEM }
        val planned = possible.filter { it.stage == Stage.PLANNED }
        val no = all - possible.toSet()
        add(row(
            text("${ready.size}", 88f, color.onSoft, bold = true).apply { includeFontPadding = false },
            column(
                text(Texts.readyCount(ready.size), 22f, bold = true),
                text(Texts.otherCounts(system.size, planned.size, no.size), 14f, color.faint),
                gap = 4,
            ).at(weighted()),
            gap = 14,
        ), 4)
        // The same in one glance: a coloured dash for each that works, grey ones for the rest.
        add(row(*all.sortedBy { k -> listOf(ready, system, planned, no).indexOfFirst { k in it } }.map { k ->
            View(host).apply {
                background = shape(if (k in ready || k in system) Tone.of(k).fill else if (k in planned) color.faint and 0x00FFFFFF or 0x66000000 else color.inset, 6)
            }.at(weighted(dp(12)))
        }.toTypedArray(), gap = 4), 10)

        fun section(title: String, kinds: List<DeviceKind>) {
            if (kinds.isEmpty()) return
            add(heading(title), 22)
            for (k in kinds) add(devices.row(k, report), 8)
        }
        if (ready.isEmpty()) add(card(text(Texts.EMPTY_READY, 15f), button(Texts.DIAGNOSE) { host.open(DiagnosticsScreen(host)) }, gap = 12), 20)
        add(text(Texts.UNTESTED_SHORT, 13f, color.faint).pad(4, 0), 12)
        add(row(icon(R.drawable.ic_bluetooth, color.faint, 20), text(Texts.radio(Engine.radio), 13f, color.faint).at(weighted()), gap = 8).pad(4, 0), 8)
        section(Texts.SECTION_READY, ready)
        section(Texts.SECTION_SYSTEM, system)
        section(Texts.SECTION_PLANNED, planned)
        section(Texts.SECTION_NO, no)
        add(button(Texts.RESCAN, Kit.Look.PLAIN, R.drawable.ic_refresh) {
            host.show(HomeScreen(host))
            Engine.scan()
        }, 20)
        add(space(12), 0)
    }
}

/** Picks several devices that go to the computer together. */
class ComboScreen(host: MainActivity) : Screen(host) {
    private val list = kit.column()
    private val bottom = kit.column()
    private val devices = Devices(host)
    private val chosen = LinkedHashSet<DeviceKind>()
    override val view: View = with(kit) {
        column(ScrollView(host).apply { addView(list); isVerticalScrollBarEnabled = false; pad(Kit.EDGE, 12) }.at(fill()), bottom)
    }

    override fun refresh(): Unit = with(kit) {
        list.removeAllViews()
        bottom.removeAllViews()
        val report = Engine.report ?: return host.show(HomeScreen(host))
        fun add(v: View, top: Int) = list.addView(v, matchWide().apply { topMargin = dp(top) })
        add(header(Texts.COMBO) { host.goBack() }, 0)
        add(text(Texts.UNTESTED_SHORT, 13f, color.faint).pad(2, 0), 4)
        for (k in DeviceKind.builtIn.filter { it != DeviceKind.SCREEN && devices.wired(it, report) }) {
            val on = k in chosen
            val mark = if (on) icon(R.drawable.ic_check_circle, color.onSoft, 28) else icon(R.drawable.ic_add, color.faint, 28)
            add(devices.row(k, report, mark) {
                if (!chosen.remove(k)) chosen.add(k)
                refresh()
            }.apply {
                isSelected = on
                if (on) background = pressable(color.soft, 24)
            }, 10)
        }
        add(space(12), 0)
        val check = Compatibility.check(chosen, report)
        val note = if (check.problems.isEmpty()) Texts.COMBO_OK else check.problems.joinToString("\n") { Texts.problem(it) }
        bottom.addView(row(
            text(note, 14f, if (check.blocked && chosen.isNotEmpty()) color.danger else color.faint).at(weighted()),
            button(Texts.PLUG, Kit.Look.MAIN, R.drawable.ic_cable) {
                if (!check.blocked && !Engine.isBusy) {
                    val kinds = chosen.toSet()
                    if (HomeScreen.needsImage(kinds)) host.open(ImageScreen(host, kinds)) else host.plug(PlugRequest(kinds))
                }
            }.apply {
                alpha = if (check.blocked) 0.4f else 1f
                isEnabled = !check.blocked
            },
            gap = 12,
        ).pad(Kit.EDGE, 12).apply { setBackgroundColor(color.card) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }
}
