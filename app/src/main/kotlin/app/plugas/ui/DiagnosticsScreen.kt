// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.Phase
import app.plugas.R
import app.plugas.core.Compatibility
import app.plugas.core.DeviceKind
import app.plugas.core.Redact

/** A report the user can read in full before sharing it, plus the way out when USB misbehaves. */
class DiagnosticsScreen(host: MainActivity) : Screen(host) {
    private val body = kit.text("", 12f).apply {
        typeface = Typeface.MONOSPACE
        setTextIsSelectable(true)
    }

    private val checkButton = kit.button(Texts.CHECK_BUTTON) { host.check() }

    override val view: View = with(kit) {
        ScrollView(host).apply {
            addView(column(
                row(
                    iconButton(R.drawable.ic_arrow_back, "返回") { host.show(HomeScreen(host)) },
                    text(Texts.DIAGNOSE, 22f, bold = true).at(weighted()),
                    gap = 4,
                ),
                card(
                    text("USB 不正常？", 18f, bold = true),
                    text("传文件或 USB 调试没回来时点这里。还不行就重启手机，PlugAs 不留任何开机设置，重启一定会恢复。", 14f, color.faint),
                    button("恢复手机原来的 USB", Kit.Look.MAIN, R.drawable.ic_settings_backup_restore) {
                        Engine.recover { ok -> if (ok) host.message(Texts.APP, "已经恢复成手机原来的 USB。") }
                    },
                    gap = 10,
                ),
                card(
                    text(Texts.CHECK_TITLE, 18f, bold = true),
                    text(Texts.CHECK_BODY, 14f, color.faint),
                    checkButton,
                    gap = 10,
                ),
                card(
                    text("诊断报告", 18f, bold = true),
                    text("发给开发者就能看出问题在哪。里面没有序列号、账号和文件名，发之前可以自己看一遍。", 14f, color.faint),
                    row(
                        button("分享", icon = R.drawable.ic_share) { share() }.at(weighted()),
                        button("复制", icon = R.drawable.ic_content_copy) { copy() }.at(weighted()),
                        gap = 10,
                    ),
                    body.pad(12, 12).apply { background = shape(color.inset, 12) },
                    gap = 10,
                ),
                card(
                    text("关于 PlugAs", 18f, bold = true),
                    text("版本 ${version()}\n\n自由软件，按 GPL-3.0 发布。做法学自 tejado 的 USB Gadget Tool，代码是全新写的。图标来自 Google Material Symbols（Apache 2.0）。\n\nPlugAs 没有联网权限，不会自己往外发任何东西。", 14f, color.faint),
                ),
                space(24),
                gap = 12,
            ))
            pad(16, 8)
        }
    }

    override fun refresh() {
        body.text = report()
        checkButton.alpha = if (Engine.isBusy || Engine.phase == Phase.PLUGGED) 0.4f else 1f
    }

    private fun version(): String = host.packageManager.getPackageInfo(host.packageName, 0).versionName.orEmpty()

    private fun report(): String = buildString {
        appendLine("PlugAs ${version()}")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}, ${Build.VERSION.CODENAME}, patch ${Build.VERSION.SECURITY_PATCH})")
        appendLine("root: ${Engine.root} ${Engine.rootDetail}".trim())
        if (host.store.lastCheck.isNotEmpty()) appendLine(Redact.report(host.store.lastCheck))
        val r = Engine.report
        if (r == null) {
            appendLine("scan: none")
        } else {
            appendLine("kernel ${r.kernel}, SELinux ${r.selinux}, ConfigFS ${r.configFs}, HID ${r.hidInUse}/${Compatibility.HID_SLOTS}")
            for ((k, v) in r.facts) appendLine("$k: $v")
            for (c in r.controllers) appendLine("controller ${c.name}: ${c.state}, ${c.maxSpeed}")
            for (g in r.gadgets) {
                appendLine("gadget ${g.name} on ${g.controller.ifEmpty { "-" }}")
                appendLine("  has ${g.functions.joinToString(" ")}")
                appendLine("  uses ${g.linked.joinToString(" ")}")
            }
            appendLine("drivers " + r.probes.entries.joinToString(" ") { "${it.key}=${it.value}" })
            for ((k, v) in r.probeErrors) appendLine("  $k: $v")
            if (r.lastFailure.isNotEmpty()) appendLine("phone restarted while plugged as ${r.lastFailure}")
        }
        appendLine("feedback " + DeviceKind.builtIn.joinToString(" ") { "$it=${host.store.feedback(it).ifEmpty { "?" }}" })
        appendLine("--- log")
        append(Redact.report(Engine.log))
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body.text.toString())
        host.startActivity(Intent.createChooser(send, "诊断报告"))
    }

    private fun copy() {
        checkNotNull(host.getSystemService(ClipboardManager::class.java))
            .setPrimaryClip(ClipData.newPlainText("PlugAs", body.text.toString()))
        if (Build.VERSION.SDK_INT < 33) host.message(Texts.APP, "已经复制。")
    }
}
