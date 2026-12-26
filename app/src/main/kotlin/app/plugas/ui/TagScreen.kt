// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.LinkState
import app.plugas.R
import app.plugas.core.DeviceKind
import app.plugas.core.nfc.Gift

/** What the tag shall give away: a link, or as much of a card as the user writes. */
class TagScreen(host: MainActivity) : Screen(host) {
    override val kit = Kit(host, Palette.plain(host.night, Tone.STORAGE))
    private val list = kit.column()
    private val warning = kit.text("", 14f, kit.color.danger)
    override val view: View = with(kit) { ScrollView(host).apply { addView(list); isVerticalScrollBarEnabled = false; pad(Kit.EDGE, 12) } }

    private val text = InputType.TYPE_CLASS_TEXT
    private val link = field("link", Texts.TAG_LINK_HINT, text or InputType.TYPE_TEXT_VARIATION_URI)
    private val name = field("name", Texts.TAG_NAME, text or InputType.TYPE_TEXT_VARIATION_PERSON_NAME)
    private val phone = field("phone", Texts.TAG_PHONE, InputType.TYPE_CLASS_PHONE)
    private val mail = field("mail", Texts.TAG_MAIL, text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
    private val work = field("work", Texts.TAG_WORK, text or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
    private val site = field("site", Texts.TAG_SITE, text or InputType.TYPE_TEXT_VARIATION_URI)

    private fun field(key: String, title: String, type: Int) = EditText(host).apply {
        tag = key
        hint = title
        inputType = type
        isSingleLine = true
        textSize = 17f
        setTextColor(kit.color.text)
        setHintTextColor(kit.color.faint)
        background = kit.shape(kit.color.card, 20)
        with(kit) { pad(18, 14) }
        setText(host.store.tag(key))
    }

    init {
        build()
    }

    /** Only when the choice changes, so that nobody loses the place while typing. */
    private fun build(): Unit = with(kit) {
        list.removeAllViews()
        fun add(v: View, top: Int) = list.addView(v, matchWide().apply { topMargin = dp(top) })
        val card = host.store.tagCard
        add(header(Texts.name(DeviceKind.NFC_TAG)) { host.goBack() }, 0)
        add(row(*listOf(false to Texts.TAG_LINK, true to Texts.TAG_CARD).map { (which, label) ->
            button(label, if (which == card) Kit.Look.MAIN else Kit.Look.PLAIN) {
                host.store.tagCard = which
                build()
            }.apply { isSelected = which == card }.at(weighted())
        }.toTypedArray(), gap = 10), 8)
        for (f in if (card) listOf(name, phone, mail, work, site) else listOf(link)) add(f, 12)
        warning.text = ""
        warning.visibility = View.GONE
        add(warning, 8)
        add(button(Texts.TAG_START, Kit.Look.MAIN, R.drawable.ic_contactless) { start() }, 14)
        add(text(if (card) Texts.TAG_ONLY + "\n" + Texts.TAG_IPHONE else Texts.TAG_ONLY, 13f, color.faint).pad(4, 0), 14)
        add(text(Texts.UNTESTED_SHORT, 12f, color.faint).apply { gravity = Gravity.CENTER }, 16)
    }

    override fun refresh() = Unit
    override fun onResize() = Unit

    private fun complain(where: EditText, what: String) {
        warning.text = what
        warning.visibility = View.VISIBLE
        where.requestFocus()
    }

    private fun start() {
        val gift = if (host.store.tagCard) card() else link()
        if (gift == null || Engine.isBusy) return
        for (f in listOf(link, name, phone, mail, work, site)) host.store.setTag(f.tag as String, f.text.toString().trim())
        Engine.touch.gift = gift
        host.goTouch(DeviceKind.NFC_TAG)
    }

    private fun link(): Gift? {
        val typed = link.text.toString()
        val address = Gift.link(typed) ?: Gift.phone(typed)?.let { "tel:$it" } ?: Gift.mail(typed)?.let { "mailto:$it" }
        if (address == null) complain(link, if (typed.isBlank()) Texts.TAG_EMPTY else Texts.TAG_BAD)
        return address?.let { Gift.Link(it) }
    }

    private fun card(): Gift? {
        fun <T : Any> part(f: EditText, read: (String) -> T?, none: T): T? {
            val typed = f.text.toString()
            if (typed.isBlank()) return none
            return read(typed) ?: null.also { complain(f, "${f.hint}: ${Texts.TAG_BAD}") }
        }
        val who = Gift.words(name.text.toString())
        if (who.isEmpty()) return null.also { complain(name, "${name.hint}: ${Texts.TAG_EMPTY}") }
        return Gift.Card(
            who, part(phone, Gift::phone, "") ?: return null, part(mail, Gift::mail, "") ?: return null,
            Gift.words(work.text.toString()), part(site, Gift::link, "") ?: return null,
        )
    }
}

/** While the tag is out: what it gives, and whether somebody took it. */
class TagPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val state = kit.text("", 22f, bold = true)
    override val view: View = ScrollView(host).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(with(kit) {
            column(column(
                icon(R.drawable.ic_contactless, color.text, 72),
                state.at(wrap()).apply { gravity = Gravity.CENTER },
                *what().map { text(it, 17f).apply { gravity = Gravity.CENTER; maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END } }.toTypedArray(),
                gap = 12,
            ).pad(22, 32).apply {
                gravity = Gravity.CENTER
                background = shape(color.card, 28)
            }).pad(Kit.EDGE, 8)
        })
    }

    private fun what(): List<String> = when (val g = Engine.touch.gift) {
        is Gift.Link -> listOf(g.address)
        is Gift.Card -> listOf(g.name, g.phone, g.mail, g.work, g.site).filter { it.isNotEmpty() }
        null -> emptyList()
    }

    override fun refresh() {
        state.text = when {
            Engine.linkState == LinkState.CONNECTED -> Texts.TOUCHED
            Engine.given > 0 -> Texts.tagGiven(Engine.given)
            else -> Texts.TAG_HOLD
        }
    }
}
