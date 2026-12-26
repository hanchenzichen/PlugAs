// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.PrintTray
import app.plugas.R
import app.plugas.core.DeviceKind

/** What has been printed so far, the newest first. A tap opens the choices for one of them. */
private class PaperList(private val host: MainActivity, private val kit: Kit) {
    fun fill(into: LinearLayout) = with(kit) {
        for (p in Engine.tray.papers) into.addView(paper(p), matchWide().apply { topMargin = dp(8) })
    }

    private fun paper(p: PrintTray.Paper) = with(kit) {
        val now = System.currentTimeMillis()
        val time = if (now - p.time < DateUtils.MINUTE_IN_MILLIS) Texts.JUST_NOW else DateUtils.getRelativeTimeSpanString(p.time, now, DateUtils.MINUTE_IN_MILLIS).toString()
        val about = time + " · " + Formatter.formatShortFileSize(host, p.size)
        row(
            icon(R.drawable.ic_print, color.text, 26),
            column(text(p.name, 16f, bold = true).apply { maxLines = 2 }, text(about, 13f, color.faint)).at(weighted()),
            gap = 14,
        ).pad(18, 12).apply {
            minimumHeight = dp(64)
            background = pressable(color.card, 24, color.text)
            tappable("${p.name}, $about") { choose(p) }
        }
    }

    private fun choose(p: PrintTray.Paper) = host.ask(
        p.name, Texts.PRINT_PLACE, null,
        Choice(Texts.PRINT_OPEN) { hand(Intent(Intent.ACTION_VIEW).setDataAndType(p.uri, PDF)) },
        Choice(Texts.PRINT_KEEP) { host.keep(p) },
        Choice(Texts.PRINT_SHARE) {
            // The permission to read goes along with the clip.
            val send = Intent(Intent.ACTION_SEND).setType(PDF).putExtra(Intent.EXTRA_STREAM, p.uri)
            send.clipData = android.content.ClipData.newRawUri(null, p.uri)
            hand(Intent.createChooser(send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), p.name))
        },
        Choice(Texts.PRINT_DELETE) { Engine.tray.delete(p) },
    )

    private fun hand(what: Intent) = try {
        host.startActivity(what.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: ActivityNotFoundException) {
        host.message(Texts.name(DeviceKind.PRINTER), Texts.PRINT_NO_READER)
    }

    companion object {
        const val PDF = "application/pdf"
    }
}

class PrintPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val content = kit.column()
    private val list = PaperList(host, kit)
    private var shown: Any? = null
    override val view: View = ScrollView(host).apply {
        isVerticalScrollBarEnabled = false
        addView(content)
    }

    init {
        with(kit) { content.pad(Kit.EDGE, 8) }
        refresh()
    }

    override fun refresh() {
        val tray = Engine.tray
        val now = listOf(tray.coming, tray.failure, tray.papers)
        if (now == shown) return
        shown = now
        content.removeAllViews()
        with(kit) {
            val name = tray.coming
            val failure = tray.failure
            content.addView(column(
                icon(R.drawable.ic_print, color.text, 48),
                text(if (name != null) Texts.PRINT_COMING else Texts.PRINT_IDLE, 22f, bold = true).apply { gravity = Gravity.CENTER },
                text(if (name != null) PrintTray.tidy(name) else Texts.PRINT_HOW, 15f, color.faint).apply { gravity = Gravity.CENTER },
                *(if (failure == null || name != null) emptyArray() else arrayOf<View>(text(Texts.printFailure(failure), 15f, color.danger).apply { gravity = Gravity.CENTER })),
                gap = 10,
            ).pad(22, 26).apply {
                gravity = Gravity.CENTER
                background = shape(color.card, 28)
            }, matchWide())
            list.fill(content)
        }
    }
}

/** The same list without anything being plugged in. */
class PrintsScreen(host: MainActivity) : Screen(host) {
    override val kit = Kit(host, Palette.plain(host.night, Tone.DEVELOP))
    private val content = kit.column()
    private val list = PaperList(host, kit)
    private var shown: Any? = null
    override val view: View = with(kit) { ScrollView(host).apply { addView(content); isVerticalScrollBarEnabled = false; pad(Kit.EDGE, 12) } }

    init {
        refresh()
    }

    override fun refresh() {
        val now = Engine.tray.papers
        if (now == shown) return
        shown = now
        content.removeAllViews()
        content.addView(kit.header(Texts.PRINTS) { host.goBack() }, kit.matchWide())
        list.fill(content)
        if (now.isEmpty()) content.addView(with(kit) { text(Texts.PRINT_NONE, 15f, color.faint).pad(4, 12) }, kit.matchWide())
    }

    override fun onResize() = Unit
    override fun onLeave() = Unit
}
