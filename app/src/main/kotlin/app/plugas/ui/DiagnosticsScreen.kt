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
import app.plugas.Way
import app.plugas.core.Compatibility
import app.plugas.core.DeviceKind
import app.plugas.core.Room
import app.plugas.core.Redact

/** A report the user can read in full before sharing it, plus the way out when USB misbehaves. */
class DiagnosticsScreen(host: MainActivity) : Screen(host) {
    private val body = kit.text("", 12f).apply {
        typeface = Typeface.MONOSPACE
        setTextIsSelectable(true)
    }

    private val checkButton = kit.button(Texts.CHECK_TITLE, Kit.Look.PLAIN, R.drawable.ic_check_circle) { host.askCheck() }

    private val showButton: View = kit.button(Texts.REPORT_SHOW, Kit.Look.PLAIN) {
        body.visibility = View.VISIBLE
        hideButton()
    }

    override val view: View = with(kit) {
        ScrollView(host).apply {
            addView(column(
                header(Texts.DIAGNOSE) { host.goBack() },
                *(if (Engine.report?.room?.let { it != Room.OPEN } == true) emptyArray() else arrayOf(card(
                    text(Texts.RECOVER_TITLE, 18f, bold = true),
                    text(Texts.RECOVER_BODY, 14f, color.faint),
                    button(Texts.RECOVER_BUTTON, Kit.Look.MAIN, R.drawable.ic_settings_backup_restore) {
                        host.recover()
                    },
                    gap = 10,
                ), checkButton)),
                card(
                    text(Texts.REPORT_TITLE, 18f, bold = true),
                    text(Texts.REPORT_BODY, 14f, color.faint),
                    row(
                        button(Texts.SHARE, icon = R.drawable.ic_share) { share() }.at(weighted()),
                        button(Texts.COPY, icon = R.drawable.ic_content_copy) { copy() }.at(weighted()),
                        gap = 10,
                    ),
                    showButton,
                    body.pad(14, 12).apply {
                        background = shape(color.inset, 16)
                        visibility = View.GONE
                    },
                    gap = 10,
                ),
                space(24),
                gap = 12,
            ))
            isVerticalScrollBarEnabled = false
            pad(Kit.EDGE, 12)
        }
    }

    private fun hideButton() {
        showButton.visibility = View.GONE
    }

    override fun onBack(): Boolean {
        if (body.visibility != View.VISIBLE) return false
        body.visibility = View.GONE
        showButton.visibility = View.VISIBLE
        return true
    }

    override fun refresh() {
        body.text = report()
        checkButton.alpha = if (Engine.isBusy || Engine.phase == Phase.PLUGGED) 0.4f else 1f
    }

    private fun report(): String = buildString {
        appendLine("PlugAs ${host.version}")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}, ${Build.VERSION.CODENAME}, patch ${Build.VERSION.SECURITY_PATCH})")
        appendLine("bluetooth: ${Engine.radio}, " + when (host.store.air) { true -> "worked"; false -> "refused last time"; null -> "never tried" })
        appendLine("root: ${Engine.root} ${Engine.rootDetail}".trim())
        if (host.store.lastCheck.isNotEmpty()) appendLine(Redact.report(host.store.lastCheck))
        if (host.store.lastDelay.isNotEmpty()) appendLine(host.store.lastDelay)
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
            appendLine("room ${r.room}" + if (r.restartFirst) ", restart first" else "")
            if (r.lastWords.isNotEmpty()) appendLine("--- the kernel's last words\n${Redact.report(r.lastWords)}\n---")
            if (r.lastFailure.isNotEmpty()) appendLine("phone restarted while plugged as ${r.lastFailure}")
        }
        appendLine("second screen: " + (Engine.screen?.let { "up to ${it.player.best}" } ?: "not possible"))
        appendLine("nfc: " + if (!Engine.touch.isPossible) "not possible" else if (Engine.touch.isOn) "on" else "off")
        for (way in Way.values()) appendLine("feedback $way " + DeviceKind.builtIn.filter {
            when (way) {
                Way.DIRECT -> it == DeviceKind.SCREEN
                Way.NFC -> it == DeviceKind.NFC_TAG || it == DeviceKind.SECURITY_KEY
                else -> it.functions.isNotEmpty()
            }
        }.joinToString(" ") { "$it=${host.store.feedback(it, way).ifEmpty { "?" }}" })
        appendLine("--- log")
        append(Redact.report(Engine.log))
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body.text.toString())
        host.startActivity(Intent.createChooser(send, Texts.REPORT_TITLE))
    }

    private fun copy() {
        checkNotNull(host.getSystemService(ClipboardManager::class.java))
            .setPrimaryClip(ClipData.newPlainText("PlugAs", body.text.toString()))
        if (Build.VERSION.SDK_INT < 33) host.message(Texts.APP, Texts.COPIED)
    }
}
