// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.Phase
import app.plugas.R
import app.plugas.Root
import app.plugas.core.Compatibility
import app.plugas.core.DeviceKind
import app.plugas.core.PlugRequest
import app.plugas.core.ProbeResult
import app.plugas.core.ScanReport
import app.plugas.core.Stage
import app.plugas.core.Support

/** The full list of what the phone can become, sorted by what works on this very phone. */
class HomeScreen(host: MainActivity) : Screen(host) {
    private val list = kit.column(gap = 0)
    private val bottom = kit.column()
    private val scroll = ScrollView(host).apply {
        addView(list)
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        with(kit) { pad(16, 8) }
    }
    override val view: View = with(kit) { column(scroll.at(fill()), bottom) }

    private var choosing = false
    private val chosen = LinkedHashSet<DeviceKind>()

    /** True if the back button only ended the selection. */
    fun leaveCombo(): Boolean {
        if (!choosing) return false
        choosing = false
        chosen.clear()
        refresh()
        return true
    }

    override fun refresh(): Unit = with(kit) {
        list.removeAllViews()
        bottom.removeAllViews()
        val report = Engine.report
        add(row(
            text(Texts.APP, 28f, bold = true).at(weighted()),
            iconButton(R.drawable.ic_bug_report, Texts.DIAGNOSE, color.faint) { host.show(DiagnosticsScreen(host)) },
        ), 0)
        add(row(icon(R.drawable.ic_info, color.onWarn, 20), text(Texts.UNTESTED, 13f, color.onWarn).at(weighted()), gap = 10)
            .pad(14, 10).apply { background = shape(color.warn, 16) }, 4)

        val waiting = when {
            Engine.root == Root.ASKING -> Texts.ROOT_ASKING
            Engine.phase == Phase.SCANNING -> Texts.SCANNING
            Engine.phase == Phase.CHECKING -> Texts.CHECKING
            Engine.phase == Phase.PLUGGING -> Texts.PLUGGING
            Engine.phase == Phase.UNPLUGGING -> Texts.UNPLUGGING
            else -> null
        }
        if (waiting != null) {
            add(card(row(ProgressBar(host).at(LinearLayout.LayoutParams(dp(28), dp(28))), text(waiting, 17f, bold = true), gap = 14)), 12)
            if (Engine.phase != Phase.SCANNING || report == null) return
        } else if (report == null) {
            add(rootCard(), 12)
            return
        } else {
            add(statusCard(), 12)
        }
        if (!choosing && (report.lastFailure.isNotEmpty() || ProbeResult.CRASHED in report.probes.values)) {
            add(crashCard(report), 12)
        }
        if (!choosing && host.store.lastCheck.isEmpty() && MainActivity.checkable(report) != null) add(checkCard(), 12)
        catalogue(report)
        if (choosing) bottom.addView(comboBar(report))
        list.addView(space(24))
    }

    private fun add(v: View, top: Int) {
        list.addView(v, kit.matchWide().apply { topMargin = kit.dp(top) })
    }

    private fun rootCard() = with(kit) {
        card(
            text(Texts.ROOT_TITLE, 20f, bold = true),
            text(if (Engine.root == Root.REFUSED) Texts.ROOT_REFUSED else Texts.ROOT_BODY, 15f, color.faint),
            button(Texts.ROOT_BUTTON, Kit.Look.MAIN) { Engine.scan() }.at(matchWide().apply { topMargin = dp(6) }),
        )
    }

    private fun checkCard() = with(kit) {
        card(
            text(Texts.CHECK_TITLE, 18f, bold = true),
            text(Texts.CHECK_BODY, 14f, color.faint),
            button(Texts.CHECK_BUTTON) { host.check() },
            gap = 10,
        )
    }

    private fun crashCard(report: ScanReport) = with(kit) {
        val names = report.lastFailure.split(",").mapNotNull { n -> DeviceKind.values().firstOrNull { it.name == n } }
        val what = if (names.isEmpty()) "上次检测到一半，手机重启了，相关的检测先跳过了。"
        else "上次当“${names.joinToString("、") { Texts.name(it) }}”的时候，手机重启了。如果不是你自己重启的，说明内核可能有问题，建议先别用它，把诊断报告发给开发者。"
        card(
            text(what, 14f, color.onWarn),
            button("知道了，重新检测", Kit.Look.PLAIN) { Engine.forgetCrashes() },
            fill = color.warn, gap = 10,
        )
    }

    private fun statusCard() = with(kit) {
        card(
            row(
                column(
                    text(if (choosing) Texts.COMBO else Texts.NOW_NORMAL, 20f, bold = true),
                    text(if (choosing) Texts.COMBO_HINT else Texts.NOW_NORMAL_HINT, 14f, color.faint),
                    gap = 2,
                ).at(weighted()),
                if (choosing) button(Texts.COMBO_CANCEL, Kit.Look.PLAIN) { leaveCombo() }
                else button(Texts.COMBO, icon = R.drawable.ic_layers) {
                    choosing = true
                    refresh()
                },
                gap = 12,
            ),
        )
    }

    private fun catalogue(report: ScanReport) {
        val verdicts = DeviceKind.values().associateWith { Compatibility.verdict(it, report) }
        fun can(k: DeviceKind) = verdicts.getValue(k).support != Support.NO
        section(Texts.SECTION_READY, DeviceKind.values().filter { it.stage == Stage.BUILT_IN && can(it) }, report)
        if (choosing) return
        section(Texts.SECTION_SYSTEM, DeviceKind.values().filter { it.stage == Stage.SYSTEM && can(it) }, report)
        section(Texts.SECTION_PLANNED, DeviceKind.values().filter { it.stage == Stage.PLANNED && can(it) }, report)
        section(Texts.SECTION_NO, DeviceKind.values().filter { !can(it) }, report)
        add(kit.button(Texts.RESCAN, Kit.Look.PLAIN) { Engine.scan() }, 20)
    }

    private fun section(title: String, kinds: List<DeviceKind>, report: ScanReport) = with(kit) {
        if (kinds.isEmpty()) {
            if (title == Texts.SECTION_READY) add(card(text(Texts.EMPTY_READY, 15f, color.faint)), 12)
            return@with
        }
        add(text(title, 14f, color.faint, bold = true).pad(6, 0), 22)
        for (pair in kinds.chunked(2)) {
            val cells = pair.map { tile(it, report).at(LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)) }
            // An empty cell keeps a single tile at half width.
            val filled = if (cells.size == 2) cells else cells + space(1).at(weighted())
            add(row(*filled.toTypedArray(), gap = 10).apply { gravity = Gravity.FILL_VERTICAL }, 10)
        }
    }

    private fun tile(kind: DeviceKind, report: ScanReport): View = with(kit) {
        val verdict = Compatibility.verdict(kind, report)
        val usable = kind.stage == Stage.BUILT_IN && verdict.support != Support.NO
        val picked = kind in chosen
        val ink = if (picked) color.onSoft else if (verdict.support == Support.NO) color.faint else color.text
        val feedback = host.store.feedback(kind)
        val note = when {
            verdict.support != Support.YES -> Texts.reason(verdict.reason) to color.danger
            !usable -> null
            feedback == Store.GOOD -> Texts.CONFIRMED to color.good
            feedback == Store.BAD -> Texts.REPORTED_BAD to color.danger
            else -> Texts.NOT_CONFIRMED to color.faint
        }
        val mark = when {
            picked -> icon(R.drawable.ic_check_circle, color.onSoft, 22)
            choosing -> icon(R.drawable.ic_add, color.faint, 22)
            else -> space(1).at(LinearLayout.LayoutParams(dp(1), dp(1)))
        }
        column(
            row(
                icon(iconOf(kind), if (usable && !picked) color.accent else ink, 28),
                space(1).at(weighted(1)), mark,
            ),
            text(Texts.name(kind), 17f, ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
            text(Texts.describe(kind), 13f, if (picked) color.onSoft else color.faint),
            *listOfNotNull(note?.let { text(it.first, 12f, it.second) }).toTypedArray(),
            gap = 4,
        ).pad(16, 14).apply {
            background = pressable(if (picked) color.soft else color.card)
            contentDescription = Texts.name(kind) + "，" + Texts.describe(kind)
            setOnClickListener { tapped(kind, report) }
        }
    }

    private fun tapped(kind: DeviceKind, report: ScanReport) {
        val verdict = Compatibility.verdict(kind, report)
        when {
            Engine.isBusy -> Unit
            verdict.support == Support.NO -> host.message(
                Texts.name(kind) + "：用不了",
                Texts.reason(verdict.reason) + "。\n\n这是手机系统内核决定的，换一个带这个驱动的内核才可能支持。",
            )
            kind.stage == Stage.PLANNED -> host.message(
                Texts.name(kind) + "：还没做好",
                "检测显示这台手机的内核带这个驱动，PlugAs 之后的版本会把功能补上。",
            )
            kind.stage == Stage.SYSTEM -> explainSystem(kind)
            choosing -> {
                if (!chosen.remove(kind)) chosen.add(kind)
                refresh()
            }
            needsImage(setOf(kind)) -> host.show(ImageScreen(host, setOf(kind)))
            else -> host.plug(PlugRequest(setOf(kind)))
        }
    }

    private fun comboBar(report: ScanReport) = with(kit) {
        val check = Compatibility.check(chosen, report)
        val note = if (check.problems.isEmpty()) "可以一起用：" + chosen.joinToString("、") { Texts.name(it) }
        else check.problems.joinToString("，") { Texts.problem(it) }
        row(
            text(note, 14f, if (check.blocked && chosen.isNotEmpty()) color.danger else color.faint).at(weighted()),
            button(Texts.PLUG, Kit.Look.MAIN, R.drawable.ic_cable) {
                if (!check.blocked) {
                    val kinds = chosen.toSet()
                    if (needsImage(kinds)) host.show(ImageScreen(host, kinds)) else host.plug(PlugRequest(kinds))
                }
            }.apply { alpha = if (check.blocked) 0.4f else 1f },
            gap = 12,
        ).pad(20, 12).apply { setBackgroundColor(color.card) }
    }

    private fun explainSystem(kind: DeviceKind) {
        val (body, intent) = if (kind == DeviceKind.NETWORK) {
            "安卓自带 USB 网络共享，会自动分配地址，比自己模拟更稳。插上数据线，在下一页打开“USB 网络共享”。" to
                Intent().setClassName("com.android.settings", "com.android.settings.TetherSettings")
        } else {
            "安卓 14 起，很多手机自带摄像头模式。插上数据线，在系统的 USB 选项里选“网络摄像头”。\n\n没有这一项，说明厂商没开放；PlugAs 自己的摄像头功能排在后面做。" to
                Intent().setClassName("com.android.settings", "com.android.settings.Settings\$UsbDetailsActivity")
        }
        host.open(
            AlertDialog.Builder(host).setTitle(Texts.name(kind)).setMessage(body)
                .setNegativeButton(Texts.CANCEL, null)
                .setPositiveButton("打开设置") { _, _ -> openSettings(intent) }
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

    companion object {
        fun needsImage(kinds: Set<DeviceKind>) = DeviceKind.DISK in kinds || DeviceKind.CDROM in kinds
    }
}
