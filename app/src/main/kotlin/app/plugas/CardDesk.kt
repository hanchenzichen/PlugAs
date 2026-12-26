// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareUltralight
import android.nfc.tech.NfcB
import android.nfc.tech.TagTechnology
import app.plugas.core.nfc.Card
import app.plugas.core.nfc.CardReader
import app.plugas.core.nfc.SimpleCard
import java.io.IOException
import kotlin.concurrent.thread

/**
 * The phone's NFC reader, lent to the computer while the phone is a card reader. Looks for cards only
 * while the screen is in front, reads nothing by itself and keeps nothing.
 */
class CardDesk(private val app: Context, private val log: (String) -> Unit, private val changed: () -> Unit) {
    private val adapter: NfcAdapter? = if (app.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)) NfcAdapter.getDefaultAdapter(app) else null
    val isPossible: Boolean get() = adapter != null
    val isOn: Boolean get() = adapter?.isEnabled == true

    private val lock = Any()
    private var reader: CardReader? = null
    private var card: Lying? = null

    /** What the panel shows. */
    val hasCard: Boolean get() = synchronized(lock) { card != null }
    val isRefused: Boolean get() = synchronized(lock) { reader?.refused == true }
    val isRead: Boolean get() = synchronized(lock) { card != null && (reader?.answered ?: 0) > 0 }

    fun start(send: (ByteArray) -> Unit): CardReader = CardReader(log, changed, send).also { synchronized(lock) { reader = it } }

    fun stop() {
        synchronized(lock) {
            reader?.close()
            reader = null
        }
        put(null)
    }

    /** While [screen] is in front, cards that touch the phone are for the computer. */
    fun front(screen: Activity, on: Boolean) {
        val nfc = adapter ?: return
        try {
            if (on) {
                nfc.enableReaderMode(screen, { found(it) }, NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                    NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null)
            } else {
                nfc.disableReaderMode(screen)
                put(null)
            }
        } catch (e: RuntimeException) {
            log("nfc: reader: ${e.javaClass.simpleName}")
        }
    }

    /** From a thread of Android's. */
    private fun found(tag: Tag) {
        val lying = try {
            Lying(tag)
        } catch (e: IOException) {
            // Gone before it could be asked anything.
            return log("card: ${e.message}")
        } catch (e: SecurityException) {
            // Another card has already taken its place.
            return log("card: out of date")
        }
        if (!put(lying)) return
        // Android tells nobody when a card leaves.
        thread(name = "card", isDaemon = true) {
            try {
                while (lying.isThere) Thread.sleep(LOOK_MS)
            } catch (_: InterruptedException) {
            }
            leave(lying)
        }
    }

    private fun put(next: Lying?): Boolean {
        val to: CardReader?
        val old: Lying?
        synchronized(lock) {
            to = reader
            old = card
            card = if (to == null) null else next
            // Still inside, so that the news of a card that left never comes after that of the next one.
            to?.put(next)
        }
        if (old !== next) old?.close()
        if (to == null) next?.close()
        changed()
        return to != null && next != null
    }

    private fun leave(gone: Lying) {
        synchronized(lock) {
            if (card !== gone) return
            card = null
            reader?.put(null)
        }
        gone.close()
        changed()
    }

    /** A card on the back of the phone. */
    private inner class Lying(tag: Tag) : Card {
        private val chip: IsoDep? = IsoDep.get(tag)
        private val pages: MifareUltralight? = if (chip == null) MifareUltralight.get(tag) else null
        private val link: TagTechnology = chip ?: pages ?: tag.techList.firstNotNullOfOrNull { plain(tag, it) } ?: throw IOException("unknown kind")
        private val simple: SimpleCard

        init {
            link.connect()
            chip?.timeout = ANSWER_MS
            val about = chip?.historicalBytes ?: chip?.hiLayerResponse
            simple = SimpleCard(
                if (chip != null) CardReader.atr(NfcB.get(tag)?.let { b -> (b.applicationData + b.protocolInfo + 0).copyOf(8) } ?: about ?: ByteArray(0))
                else SimpleCard.atr(if (android.nfc.tech.NfcF.get(tag) != null) 0x11 else if (android.nfc.tech.NfcV.get(tag) != null) 0x0B else 3, if (pages != null) 3 else 0),
                tag.id, about, pages?.let { p -> { page -> p.readPages(page) } },
            )
        }

        override val atr: ByteArray get() = simple.atr

        val isThere: Boolean
            get() = try {
                link.isConnected
            } catch (_: SecurityException) {
                false
            }

        override fun exchange(command: ByteArray): ByteArray = try {
            when {
                chip == null || command.isNotEmpty() && command[0] == FOR_THE_READER -> simple.exchange(command)
                command.size > chip.maxTransceiveLength -> TOO_LONG
                else -> chip.transceive(command)
            }
        } catch (_: SecurityException) {
            throw IOException("out of date")
        }

        fun close() {
            try {
                link.close()
            } catch (_: IOException) {
            } catch (_: SecurityException) {
            }
        }
    }

    private companion object {
        const val LOOK_MS = 250L
        const val ANSWER_MS = 5000
        const val FOR_THE_READER: Byte = -1
        val TOO_LONG = byteArrayOf(0x67, 0)

        /** Cards of which no more than the number is known here. */
        fun plain(tag: Tag, kind: String): TagTechnology? = when (kind) {
            "android.nfc.tech.NfcA" -> android.nfc.tech.NfcA.get(tag)
            "android.nfc.tech.NfcB" -> NfcB.get(tag)
            "android.nfc.tech.NfcF" -> android.nfc.tech.NfcF.get(tag)
            "android.nfc.tech.NfcV" -> android.nfc.tech.NfcV.get(tag)
            else -> null
        }
    }
}
