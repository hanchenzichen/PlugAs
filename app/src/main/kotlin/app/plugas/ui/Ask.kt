// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.ScrollView
import app.plugas.R

/** One button of a [Sheet]. The first one is the main one. */
class Choice(val label: String, val run: () -> Unit = {})

/** A question or a message at the bottom of the screen. Tapping beside it means "never mind". */
object Sheet {
    fun show(
        host: Activity, kit: Kit, title: String, body: CharSequence = "", content: View? = null, choices: List<Choice>,
    ): Dialog = Dialog(host).apply {
        val parts = ArrayList<View>()
        with(kit) {
            parts.add(text(title, 21f, bold = true).apply { isAccessibilityHeading = true })
            if (body.isNotEmpty()) parts.add(text(body, 15f, color.faint))
            content?.let { parts.add(it) }
            for ((i, c) in choices.withIndex()) {
                parts.add(button(c.label, if (i == 0) Kit.Look.MAIN else Kit.Look.PLAIN) {
                    dismiss()
                    c.run()
                }.at(matchWide().apply { if (i == 0) topMargin = dp(6) }))
            }
        }
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(ScrollView(host).apply {
            isVerticalScrollBarEnabled = false
            addView(kit.column(*parts.toTypedArray(), gap = 10).apply { with(kit) { pad(22, 22) } })
            background = kit.shape(kit.color.background).apply {
                // At night nothing but a line tells it from what is behind.
                if (kit.color.isDark) setStroke(kit.dp(1), kit.color.inset)
            }
            clipToOutline = true
        })
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val screen = host.resources.displayMetrics.widthPixels
            setLayout(minOf(screen - kit.dp(24), kit.dp(480)), WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            attributes = attributes.apply { y = kit.dp(12) }
        }
        show()
    }

    /** A list to pick one from. The current one has a check mark. */
    fun <T> options(kit: Kit, items: List<T>, current: T, label: (T) -> String, pick: (T) -> Unit): View = with(kit) {
        column(*items.map { item ->
            val on = item == current
            row(
                text(label(item), 16f, if (on) color.onSoft else color.text, bold = on).at(weighted()),
                *(if (on) arrayOf<View>(icon(R.drawable.ic_check, color.onSoft, 22)) else emptyArray()),
                gap = 8,
            ).pad(16, 8).apply {
                minimumHeight = dp(48)
                background = pressable(if (on) color.soft else color.card, 16)
                tappable(label(item)) { pick(item) }
                isSelected = on
            }
        }.toTypedArray(), gap = 6)
    }
}
