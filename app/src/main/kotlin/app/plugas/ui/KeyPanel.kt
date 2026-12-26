// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.Gravity
import android.view.View
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.KeySafe
import app.plugas.R
import app.plugas.Way
import app.plugas.core.key.Passkey
import java.security.Signature

/**
 * The phone as a security key: the computer's question when it has one, the kept sign-ins otherwise.
 * The address is the largest thing on the screen, because reading it is what protects the user.
 */
class KeyPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val safe get() = Engine.keys
    private val content = kit.column()
    private var shown: Any? = null
    private var prompt: CancellationSignal? = null
    private var prompted: Signature? = null
    override val view: View = ScrollView(host).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(content)
    }

    init {
        with(kit) { content.pad(Kit.EDGE, 8) }
        // Another app may not lie over the address and have the user tap through it.
        content.filterTouchesWhenObscured = true
        refresh()
    }

    override fun refresh() {
        val ask = safe.ask
        val signer = ask?.signer
        if (signer !== prompted) {
            prompted = signer
            prompt?.cancel()
            prompt = null
            if (signer != null && Build.VERSION.SDK_INT >= 30) finger(ask, signer)
        }
        val now = listOf(ask, safe.all())
        if (now == shown) return
        shown = now
        content.removeAllViews()
        if (ask != null) question(ask) else idle()
        view.scrollTo(0, 0)
    }

    private fun idle() = with(kit) {
        val list = safe.all()
        content.addView(column(
            icon(R.drawable.ic_key, color.text, 48),
            text(if (Engine.way == Way.NFC) Texts.TOUCH_WAITING else Texts.KEY_IDLE, 22f, bold = true).at(wrap()),
            text(if (Engine.way == Way.NFC) Texts.KEY_TOUCH_HOW else Texts.KEY_HOW, 15f, color.faint).apply { gravity = Gravity.CENTER },
            gap = 10,
        ).pad(22, 26).apply {
            gravity = Gravity.CENTER
            background = shape(color.card, 28)
        }, matchWide())
        if (list.isNotEmpty()) content.addView(heading(Texts.KEY_LIST), matchWide().apply { topMargin = dp(20) })
        for (k in list.sortedBy { it.site }) content.addView(kept(k), matchWide().apply { topMargin = dp(8) })
        content.addView(text(Texts.KEY_ONLY_HERE, 13f, color.faint).pad(4, 0), matchWide().apply { topMargin = dp(16) })
    }

    private fun kept(k: Passkey) = with(kit) {
        val dead = safe.isDead(k)
        row(
            column(
                text(k.site, 17f, bold = true),
                text(account(k), 13f, color.faint),
                *(if (dead) arrayOf<View>(text(Texts.KEY_DEAD, 13f, color.danger)) else emptyArray()),
            ).at(weighted()),
            button(Texts.KEY_DELETE, Kit.Look.PLAIN) {
                host.ask(Texts.keyDelete(k.site), Texts.KEY_DELETE_BODY, null, Choice(Texts.KEY_DELETE) { safe.delete(k) }, Choice(Texts.CANCEL))
            }.at(wrap()),
            gap = 10,
        ).pad(18, 8).apply { background = shape(color.card, 24) }
    }

    private fun question(ask: KeySafe.Ask) = with(kit) {
        val signing = ask.why == KeySafe.Why.MAKE || ask.why == KeySafe.Why.USE
        val several = ask.why == KeySafe.Why.USE && ask.keys.size > 1
        val parts = ArrayList<View>()
        parts.add(text(Texts.keyAsk(ask.why), 17f, color.faint).at(wrap()))
        if (ask.site.isNotEmpty()) parts.add(text(ask.site, if (ask.site.length > if (host.resources.configuration.screenWidthDp < 360) 14 else 24) 22f else 30f, bold = true).apply {
            gravity = Gravity.CENTER
            isAccessibilityHeading = true
            // An address reads from left to right in every language.
            textDirection = View.TEXT_DIRECTION_LTR
        })
        if (several) {
            parts.add(text(Texts.KEY_WHICH, 15f, color.faint).at(wrap()))
            for (k in ask.keys) parts.add(button(account(k), Kit.Look.MAIN) { ask.go(k) }.at(matchWide()))
        } else {
            ask.keys.firstOrNull()?.let { parts.add(text(account(it), 17f).apply { gravity = Gravity.CENTER }) }
            parts.add(button(Texts.keyGo(ask.why), Kit.Look.MAIN) { ask.go() }.at(matchWide().apply { topMargin = dp(8) }))
        }
        if (ask.why != KeySafe.Why.ALREADY && ask.why != KeySafe.Why.NOTHING) parts.add(button(Texts.KEY_REFUSE) { ask.no() }.at(matchWide()).apply {
            background = pressable(color.background, 24, color.text)
        })
        if (signing) parts.add(text(if (ask.why == KeySafe.Why.MAKE) Texts.KEY_KEEP_ANOTHER + "\n" + Texts.KEY_NOT_YOU else Texts.KEY_NOT_YOU, 13f, color.faint).apply { gravity = Gravity.CENTER })
        content.addView(column(*parts.toTypedArray(), gap = 12).pad(22, 26).apply {
            gravity = Gravity.CENTER
            background = shape(color.card, 28)
        }, matchWide())
    }

    private fun account(k: Passkey) = when {
        k.userName.isEmpty() -> k.userTitle.ifEmpty { Texts.KEY_NO_NAME }
        k.userTitle.isEmpty() || k.userTitle == k.userName -> k.userName
        else -> "${k.userTitle} · ${k.userName}"
    }

    /** Android's own question. Only its yes makes the key work, whatever this app says. */
    @SinceApi(30)
    private fun finger(ask: KeySafe.Ask, signer: Signature) {
        val cancel = CancellationSignal()
        prompt = cancel
        val done = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (prompt === cancel) ask.proved()
            }

            override fun onAuthenticationError(code: Int, words: CharSequence?) {
                if (prompt === cancel) ask.back()
            }
        }
        try {
            BiometricPrompt.Builder(host).setTitle(Texts.keyAsk(ask.why)).setSubtitle(ask.site)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build().authenticate(BiometricPrompt.CryptoObject(signer), cancel, host.mainExecutor, done)
        } catch (e: RuntimeException) {
            Engine.onLog("key: finger: ${e.javaClass.simpleName}")
            ask.back()
        }
    }
}
