// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import app.plugas.R

/** Says what this app is, for someone who finds it on their phone, and where to go with questions. */
class AboutScreen(host: MainActivity) : Screen(host) {
    override val view: View = with(kit) {
        ScrollView(host).apply {
            isVerticalScrollBarEnabled = false
            addView(column(
                header(Texts.ABOUT_TITLE) { host.show(HomeScreen(host)) },
                hero(),
                heading(Texts.ABOUT_USES).at(matchWide().apply { topMargin = dp(8) }),
                *Texts.ABOUT_USE_LIST.map { (kind, words) ->
                    row(chip(iconOf(kind), Tone.of(kind).fill, Tone.of(kind).ink, 44), text(words, 15f).at(weighted()), gap = 14)
                }.toTypedArray(),
                heading(Texts.ABOUT_HOW).at(matchWide().apply { topMargin = dp(8) }),
                *Texts.ABOUT_STEPS.mapIndexed { i, words ->
                    row(text("${i + 1}", 26f, color.onSoft, bold = true).at(LinearLayout.LayoutParams(dp(30), LinearLayout.LayoutParams.WRAP_CONTENT)), text(words, 15f).at(weighted()), gap = 10).pad(4, 0)
                }.toTypedArray(),
                heading(Texts.ABOUT_SAFE).at(matchWide().apply { topMargin = dp(8) }),
                text(Texts.ABOUT_SAFE_BODY).pad(4, 0),
                text(Texts.WHY_ROOT).pad(4, 0),
                heading(Texts.ABOUT_LINKS).at(matchWide().apply { topMargin = dp(8) }),
                link(R.drawable.ic_code, Texts.LINK_REPO, Texts.LINK_REPO_BODY, REPOSITORY),
                link(R.drawable.ic_feedback, Texts.LINK_ISSUES, Texts.LINK_ISSUES_BODY, "$REPOSITORY/issues"),
                heading(Texts.LICENSE_TITLE).at(matchWide().apply { topMargin = dp(8) }),
                text(Texts.LICENSE_BODY, 13f, color.faint).pad(4, 0),
                space(20),
                gap = 12,
            ))
            pad(Kit.EDGE, 12)
        }
    }

    private fun hero() = with(kit) {
        val tone = Tone.CONTROL
        column(
            icon(R.drawable.ic_plug, tone.ink, 52),
            text(Texts.TAGLINE, 22f, tone.ink, bold = true),
            text(Texts.INTRO, 15f, tone.ink),
            text(Texts.version(host.version) + "\n" + Texts.UNTESTED_SHORT, 13f, tone.ink),
            gap = 10,
        ).pad(22, 22).apply { background = shape(tone.fill) }
    }

    /** Opened by the browser, because this app can't go online. */
    private fun link(icon: Int, title: String, body: String, address: String): View = with(kit) {
        row(
            icon(icon, color.onSoft, 26),
            column(text(title, 16f, bold = true), text(body, 13f, color.faint), gap = 1).at(weighted()),
            icon(R.drawable.ic_open_in_new, color.faint, 20),
            gap = 14,
        ).pad(18, 12).apply {
            minimumHeight = dp(64)
            background = pressable(color.card, 24)
            tappable("$title, $body") {
                try {
                    host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (_: ActivityNotFoundException) {
                    host.message(title, Texts.NO_BROWSER + "\n" + address)
                }
            }
        }
    }

    override fun refresh() = Unit

    private companion object {
        const val REPOSITORY = "https://github.com/hanchenzichen/plugas"
    }
}
