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
import app.plugas.core.Room
import app.plugas.core.ScanReport
import app.plugas.core.Stage
import app.plugas.core.Support
import app.plugas.core.Verdict
import app.plugas.core.WirelessHid

/** What the lists say about a device, and what happens when it is tapped. */
class Devices(private val host: MainActivity) {
    private val kit = host.kit

    fun verdict(kind: DeviceKind, report: ScanReport): Verdict = when {
        kind == DeviceKind.SCREEN -> screen()
        kind == DeviceKind.NFC_TAG -> if (Engine.touch.isPossible) Verdict(Support.YES) else Verdict(Support.NO, Reason.NO_NFC)
        kind == DeviceKind.SMART_CARD && !Engine.desk.isPossible -> Verdict(Support.NO, Reason.NO_NFC)
        kind == DeviceKind.SENSORS && !Engine.senses.isPossible -> Verdict(Support.NO, Reason.NO_SENSORS)
        kind == DeviceKind.REMOTE -> if (alone(kind)) Verdict(Support.YES) else Verdict(Support.NO, Reason.NO_INFRARED)
        kind == DeviceKind.BEACON -> if (alone(kind)) Verdict(Support.YES) else Verdict(Support.NO, Reason.NO_LOW_ENERGY)
        kind == DeviceKind.SECURITY_KEY && Build.VERSION.SDK_INT < 30 -> Verdict(Support.NO, Reason.BEFORE_ANDROID_11)
        else -> Compatibility.verdict(kind, report)
    }

    /** Has nothing to do with the kernel. */
    private fun screen() = when {
        Engine.screen != null -> Verdict(Support.YES)
        Build.VERSION.SDK_INT < 33 -> Verdict(Support.NO, Reason.OLD_ANDROID)
        else -> Verdict(Support.NO, Reason.NO_DIRECT)
    }

    /** Can be used with a cable right now, in this app or in Android's own. */
    fun wired(kind: DeviceKind, report: ScanReport) = kind.stage != Stage.PLANNED && verdict(kind, report).support != Support.NO

    /** Can be used over Bluetooth, as far as is known. */
    fun wireless(kind: DeviceKind) = kind in WirelessHid.kinds && hasAir

    /** Can be used by touching, which takes neither root nor a cable. */
    fun touching(kind: DeviceKind) = Engine.touch.isPossible && (kind == DeviceKind.NFC_TAG || kind == DeviceKind.SECURITY_KEY && Build.VERSION.SDK_INT >= 30)

    /** Can be used by the phone alone, with nothing at the other end that has to agree. */
    fun alone(kind: DeviceKind) = Alone.can(kind, host)

    private val hasAir get() = Engine.radio != Radio.NONE && Engine.radio != Radio.CLOSED

    /** The way that keyboard and the like take when tapped: the one that was picked, if it can be used. */
    private fun way(kind: DeviceKind, report: ScanReport) = when {
        !wireless(kind) -> Way.USB
        !wired(kind, report) -> Way.BLUETOOTH
        else -> host.store.prefer
    }

    /**
     * Cable or Bluetooth, always in sight. What can't be used stays where it is and says why, so that
     * nobody has to guess which way a device takes.
     */
    fun ways(report: ScanReport, ink: Int, deep: Int, changed: () -> Unit): View = with(kit) {
        val reason = verdict(DeviceKind.KEYBOARD, report).takeIf { it.support == Support.NO }?.reason
        val now = if (reason != null) Way.BLUETOOTH else if (!hasAir) Way.USB else host.store.prefer
        fun side(way: Way, id: Int, name: String, short: String?, blocked: () -> Unit): View {
            val on = way == now && short == null
            val label = if (short == null) name else "$name · $short"
            return row(
                icon(id, if (on) deep else ink, 20),
                column(
                    text(name, 14f, if (on) deep else ink, bold = on).apply { maxLines = 1 },
                    *(if (short == null) emptyArray() else arrayOf<View>(text(short, 11f, ink).apply { maxLines = 1 })),
                ).at(wrap()),
                gap = 8,
            ).pad(12, 6).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                background = if (on) shape(-1, 24) else outline(ink and 0x00FFFFFF or 0x80000000.toInt(), 24)
                isSelected = on
                tappable(label) {
                    if (short != null) return@tappable blocked()
                    host.store.prefer = way
                    changed()
                }
            }.at(weighted())
        }
        row(
            side(Way.USB, R.drawable.ic_cable, Texts.WAY_USB, reason?.let { if (it == Reason.USB_UNTRIED) Texts.UNTRIED_SHORT else Texts.NO_SHORT }) {
                explain(Texts.WAY_USB, reason ?: Reason.NONE)
            },
            side(Way.BLUETOOTH, R.drawable.ic_bluetooth, Texts.WAY_BLUETOOTH, if (hasAir) null else Texts.NO_SHORT) {
                host.message(Texts.WAY_BLUETOOTH, Texts.radio(Engine.radio, host.store.air))
            },
            gap = 10,
        )
    }

    /** Why something doesn't go over USB here, and the way on if there is one. */
    private fun explain(title: String, reason: Reason) = when (reason) {
        Reason.USB_UNTRIED -> host.askUsb()
        Reason.USB_RESTARTED -> host.ask(title, Texts.USB_RESTARTED_BODY, null, Choice(Texts.CLOSE), Choice(Texts.USB_AGAIN) { host.askUsb() })
        else -> host.message(title, Texts.cantBody(reason))
    }

    /** Not only over a way that nobody has tried yet, or that was refused. */
    fun sure(kind: DeviceKind, report: ScanReport) = wired(kind, report) || touching(kind) || wireless(kind) && host.store.air == true

    fun works(kind: DeviceKind, report: ScanReport) = wired(kind, report) || touching(kind) || wireless(kind)

    /** What works on this phone comes first. */
    fun sorted(category: Category, report: ScanReport) =
        DeviceKind.values().filter { it.category == category }.sortedBy {
            if (works(it, report)) 0 else if (verdict(it, report).support != Support.NO) 1 else 2
        }

    fun note(kind: DeviceKind, report: ScanReport): String {
        val v = verdict(kind, report)
        return when {
            v.support == Support.NO && touching(kind) -> Texts.OVER_NFC
            v.support == Support.NO && wireless(kind) -> when (host.store.air) {
                true -> Texts.OVER_BLUETOOTH
                false -> Texts.BT_FAILED
                null -> Texts.BT_UNTRIED
            }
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
            !sure(kind, report) -> icon(if (host.store.air == false) R.drawable.ic_error else R.drawable.ic_bluetooth, color.faint, 24)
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
            alone(kind) -> host.open(Alone.screen(kind, host))
            way(kind, report) == Way.BLUETOOTH -> air(kind)
            touching(kind) && (v.support == Support.NO || kind == DeviceKind.NFC_TAG) -> touch(kind)
            // Both ways are open, and only the user knows what is at the other end.
            touching(kind) -> host.ask(
                Texts.name(kind), Texts.KEY_WAYS, null,
                Choice(Texts.WAY_USB) { plug(kind, report) }, Choice(Texts.WAY_NFC) { touch(kind) }, Choice(Texts.CANCEL),
            )
            // Some phones have a camera mode of their own where ours can't work. Older ones have no such setting.
            v.support == Support.NO && kind == DeviceKind.WEBCAM && Build.VERSION.SDK_INT >= 34 && v.reason != Reason.USB_UNTRIED -> explainSystem(kind)
            v.support == Support.NO -> explain(Texts.cant(kind), v.reason)
            kind.stage == Stage.PLANNED -> host.message(Texts.planned(kind), Texts.PLANNED_BODY)
            kind.stage == Stage.SYSTEM -> explainSystem(kind)
            kind == DeviceKind.SCREEN -> host.goScreen()
            HomeScreen.needsImage(setOf(kind)) -> host.open(ImageScreen(host, setOf(kind)))
            else -> plug(kind, report)
        }
    }

    fun touch(kind: DeviceKind) {
        if (Engine.isBusy) return
        host.prefer = kind
        if (kind == DeviceKind.NFC_TAG) host.open(TagScreen(host)) else host.goTouch(kind)
    }

    private fun plug(kind: DeviceKind, report: ScanReport) {
        host.prefer = kind
        if (kind == DeviceKind.DISPLAY) return host.plug(PlugRequest(setOf(kind, DeviceKind.TOUCHSCREEN).takeIf { !Compatibility.check(it, report).blocked } ?: setOf(kind)))
        host.plug(PlugRequest(if (kind in PAIR && !Compatibility.check(PAIR, report).blocked) PAIR else setOf(kind)))
    }

    /** What has to be said about USB before anything else, or null. */
    fun usbCard(report: ScanReport): View? = with(kit) {
        when {
            report.restartFirst -> card(
                row(icon(R.drawable.ic_error, color.danger, 26), text(Texts.USB_RESTART_TITLE, 19f, bold = true).at(weighted()), gap = 12),
                text(Texts.USB_RESTART_BODY, 14f, color.faint),
                gap = 8,
            )
            report.room == Room.RESTARTED -> card(
                row(icon(R.drawable.ic_error, color.danger, 26), text(Texts.USB_RESTARTED_BODY, 14f).at(weighted()), gap = 12),
                button(Texts.USB_AGAIN, Kit.Look.PLAIN) { host.askUsb() },
                gap = 10,
            )
            report.room == Room.UNTRIED && report.configFs && report.controllers.isNotEmpty() -> row(
                column(text(Texts.USB_TRY_TITLE, 17f, bold = true), text(Texts.USB_TRY_SHORT, 13f, color.faint), gap = 2).at(weighted()),
                button(Texts.CHECK_BUTTON, Kit.Look.MAIN) { host.askUsb() },
                gap = 12,
            ).pad(18, 12).apply { background = shape(color.card) }
            else -> null
        }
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
        if (category == Category.CONTROL) add(devices.ways(report, tone.ink, tone.deep) { refresh() }.apply { background = shape(tone.fill, 30); pad(6, 6) }, 12)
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
        val possible = all.filter { devices.verdict(it, report).support != Support.NO || devices.wireless(it) || devices.touching(it) }
        val (ready, maybe) = possible.filter { it.stage == Stage.BUILT_IN }.partition { devices.sure(it, report) }
        val system = possible.filter { it.stage == Stage.SYSTEM }
        val planned = possible.filter { it.stage == Stage.PLANNED }
        val no = all - possible.toSet()
        add(row(
            text("${ready.size}", 88f, color.onSoft, bold = true).apply { includeFontPadding = false },
            column(
                text(Texts.readyCount(ready.size), 22f, bold = true),
                text(Texts.otherCounts(maybe.size, system.size, planned.size, no.size, report.room == Room.UNTRIED), 14f, color.faint),
                gap = 4,
            ).at(weighted()),
            gap = 14,
        ), 4)
        // The same in one glance: a coloured dash for each that works, grey ones for the rest.
        add(row(*all.sortedBy { k -> listOf(ready, system, maybe, planned, no).indexOfFirst { k in it } }.map { k ->
            View(host).apply {
                background = shape(if (k in ready || k in system) Tone.of(k).fill else if (k in maybe) Tone.of(k).fill and 0x00FFFFFF or 0x66000000 else if (k in planned) color.faint and 0x00FFFFFF or 0x66000000 else color.inset, 6)
            }.at(weighted(dp(12)))
        }.toTypedArray(), gap = 4), 10)

        fun section(title: String, kinds: List<DeviceKind>) {
            if (kinds.isEmpty()) return
            add(heading(title), 22)
            for (k in kinds) add(devices.row(k, report), 8)
        }
        devices.usbCard(report)?.let { add(it, 20) }
        if (ready.isEmpty() && maybe.isEmpty() && report.room == Room.OPEN) add(card(text(Texts.EMPTY_READY, 15f), button(Texts.DIAGNOSE) { host.open(DiagnosticsScreen(host)) }, gap = 12), 20)
        add(text(Texts.UNTESTED_SHORT, 13f, color.faint).pad(4, 0), 12)
        add(row(icon(R.drawable.ic_bluetooth, color.faint, 20), text(Texts.radio(Engine.radio, host.store.air), 13f, color.faint).at(weighted()), gap = 8).pad(4, 0), 8)
        section(Texts.SECTION_READY, ready)
        section(Texts.SECTION_MAYBE, maybe)
        section(Texts.SECTION_SYSTEM, system)
        section(Texts.SECTION_PLANNED, planned)
        section(if (report.room == Room.UNTRIED) Texts.SECTION_UNTRIED else Texts.SECTION_NO, no)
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
        for (k in DeviceKind.builtIn.filter { it.functions.isNotEmpty() && devices.wired(it, report) }) {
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
