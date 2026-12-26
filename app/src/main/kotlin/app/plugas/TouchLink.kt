// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import app.plugas.core.Delay
import app.plugas.core.DeviceKind
import app.plugas.core.PlugError
import app.plugas.core.PlugException
import app.plugas.core.PlugRequest
import app.plugas.core.key.Ctap
import app.plugas.core.key.KeyNfc
import app.plugas.core.key.KeyOwner
import app.plugas.core.nfc.Apdu
import app.plugas.core.nfc.Gift
import app.plugas.core.nfc.Tag

/**
 * NFC: the phone answers whoever touches it, as a tag or as a security key. No root needed. Android
 * hands us only what is meant for these two names, and only while one of them is in use: otherwise both
 * services are switched off, so that other apps and the wallet see nothing of us.
 */
class TouchLink(private val app: Context, private val events: Link.Events, private val keys: () -> KeyOwner, private val given: () -> Unit) : Link {
    private val adapter: NfcAdapter? =
        if (app.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)) NfcAdapter.getDefaultAdapter(app) else null
    val isPossible: Boolean get() = adapter != null
    val isOn: Boolean get() = adapter?.isEnabled == true

    /** What a touch gets, as set by the user. */
    @Volatile var gift: Gift? = null
    private var kind: DeviceKind? = null

    init {
        // Whatever happened to the app last time, nothing of ours answers before the user wants it.
        if (isPossible) for (s in SERVICES.values) turn(s, false)
    }

    override fun plug(request: PlugRequest) {
        if (!isOn) throw PlugException(PlugError.NFC_OFF, "")
        val what = request.kinds.singleOrNull()
        val service = SERVICES[what] ?: throw PlugException(PlugError.BAD_REQUEST, "${request.kinds}")
        live = if (what == DeviceKind.SECURITY_KEY) KeyCard() else TagCard((gift ?: throw PlugException(PlugError.BAD_REQUEST, "nothing to give")).message())
        kind = what
        turn(service, true)
        events.onState(Way.NFC, LinkState.WAITING)
    }

    override fun unplug() {
        live?.close()
        live = null
        kind = null
        for (s in SERVICES.values) turn(s, false)
    }

    override fun send(kind: DeviceKind, data: ByteArray) = Unit
    override fun measure(presses: Int): Delay = throw PlugException(PlugError.BAD_REQUEST, "no keyboard")

    /** While [screen] is in front, a touch is ours, even if another app wants the same. */
    fun front(screen: Activity, on: Boolean) {
        val service = SERVICES[kind]
        val cards = CardEmulation.getInstance(adapter ?: return)
        try {
            if (on && service != null) cards.setPreferredService(screen, ComponentName(app, service)) else cards.unsetPreferredService(screen)
        } catch (e: RuntimeException) {
            // Only allowed while the screen really is in front, and some makers left it out.
            events.onLog("nfc: preferred: ${e.javaClass.simpleName}")
        }
    }

    private fun turn(service: Class<*>, on: Boolean) {
        val name = ComponentName(app, service)
        val now = app.packageManager.getComponentEnabledSetting(name)
        val want = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        if (now != want) app.packageManager.setComponentEnabledSetting(name, want, PackageManager.DONT_KILL_APP)
    }

    /** One of the two things a touch can find. */
    abstract class Card(val kind: DeviceKind) {
        /** Never waits. [reply] may be called later, and from any thread. */
        abstract fun heard(command: ByteArray, reply: (ByteArray) -> Unit)
        abstract fun gone()
        open fun close() = gone()
    }

    private inner class TagCard(private val message: ByteArray) : Card(DeviceKind.NFC_TAG) {
        private var tag: Tag? = null
        override fun heard(command: ByteArray, reply: (ByteArray) -> Unit) {
            val t = tag ?: Tag(message).also {
                tag = it
                events.onState(Way.NFC, LinkState.CONNECTED)
            }
            val before = t.read
            reply(t.answer(command))
            if (t.read && !before) given()
        }

        override fun gone() {
            if (tag != null) events.onState(Way.NFC, LinkState.WAITING)
            tag = null
        }
    }

    private inner class KeyCard : Card(DeviceKind.SECURITY_KEY) {
        @Volatile private var reply: ((ByteArray) -> Unit)? = null
        private val wire = KeyNfc(Ctap(keys())) { reply?.invoke(it) }
        override fun heard(command: ByteArray, reply: (ByteArray) -> Unit) {
            if (this.reply == null) events.onState(Way.NFC, LinkState.CONNECTED)
            this.reply = reply
            wire.heard(command)
        }

        override fun gone() {
            wire.gone()
            if (reply != null) events.onState(Way.NFC, LinkState.WAITING)
            reply = null
        }

        override fun close() {
            gone()
            wire.close()
        }
    }

    companion object {
        private val SERVICES = mapOf(DeviceKind.NFC_TAG to TagService::class.java, DeviceKind.SECURITY_KEY to KeyService::class.java)

        /** What answers now. Null as long as nothing is in use. */
        @Volatile var live: Card? = null
            private set

        /** The app is in sight. What nobody sees gives nothing away. */
        @Volatile var seen = false
            set(v) {
                field = v
                if (!v) live?.gone()
            }
    }
}

/** Android starts these when somebody touches the phone. They only pass on. */
abstract class TouchService(private val kind: DeviceKind) : HostApduService() {
    private var served: TouchLink.Card? = null

    override fun processCommandApdu(command: ByteArray, extras: Bundle?): ByteArray? {
        val card = TouchLink.live?.takeIf { TouchLink.seen && it.kind == kind } ?: return Apdu.NOT_FOUND
        served = card
        card.heard(command) { sendResponseApdu(it) }
        return null
    }

    override fun onDeactivated(reason: Int) {
        served?.gone()
        served = null
    }
}

class TagService : TouchService(DeviceKind.NFC_TAG)

class KeyService : TouchService(DeviceKind.SECURITY_KEY)
