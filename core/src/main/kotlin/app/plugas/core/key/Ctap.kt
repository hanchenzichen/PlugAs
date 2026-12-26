// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.key

import java.io.ByteArrayOutputStream
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

/** One way to sign in somewhere. The private key is not here: only the phone's own key store has it. */
class Passkey(
    val id: ByteArray,
    /** The address of the website, as the browser names it. */
    val site: String,
    val userId: ByteArray,
    val userName: String,
    val userTitle: String,
    /** Whether the website may find it without knowing its [id]. */
    val open: Boolean,
    val created: Long = 0,
)

/** The user's part, and the phone's. All of it may wait, and ends with [Said.Gone] soon after stop is set. */
interface KeyOwner {
    /** False without a screen lock, because then nothing could be confirmed. */
    val ready: Boolean

    fun find(site: String): List<Passkey>

    /** Shows [why] and waits for a yes. No finger needed, and nothing can come of it. */
    fun nod(site: String, why: Nod, stop: KeyHid.Stop): Said<Unit>

    /**
     * Shows the site and the account. Makes a key, asks [sign] what to put it under, and signs that only
     * after the finger. Without it there is no key afterwards.
     */
    fun make(key: Passkey, stop: KeyHid.Stop, sign: (ECPublicKey) -> ByteArray): Said<ByteArray>

    /** Shows the site, lets the user pick one of [keys] if there are more, and signs after the finger. */
    fun use(site: String, keys: List<Passkey>, data: ByteArray, stop: KeyHid.Stop): Said<Pair<Passkey, ByteArray>>
}

enum class Nod { SELECT, ALREADY, NOTHING }

sealed class Said<out T> {
    class Yes<T>(val it: T) : Said<T>()
    object No : Said<Nothing>()
    object Late : Said<Nothing>()
    object Gone : Said<Nothing>()
    object Full : Said<Nothing>()
    object Broken : Said<Nothing>()

    inline fun <R> map(change: (T) -> R): Said<R> = when (this) {
        is Yes -> Yes(change(it))
        No -> No
        Late -> Late
        Gone -> Gone
        Full -> Full
        Broken -> Broken
    }
}

/**
 * What a security key does, without how it is connected. Three rules hold here, whatever is asked:
 * nothing is signed for a sign-in without the owner's finger, the owner sees the address the browser
 * named and not the name a website gave itself, and no computer can delete or list anything.
 */
class Ctap(private val owner: KeyOwner) : KeyHid.Brain {
    private class No(val code: Int) : Exception()

    @Volatile override var waiting = false
        private set

    private var stop = KeyHid.Stop()
    private val random = SecureRandom()

    override fun answer(request: ByteArray, stop: KeyHid.Stop): ByteArray {
        this.stop = stop
        return try {
            if (request.isEmpty()) throw No(BAD_LENGTH)
            when (request[0].toInt() and 0xFF) {
                MAKE -> make(fields(request))
                GET -> get(fields(request))
                INFO -> info()
                SELECT -> {
                    nod("", Nod.SELECT)
                    byteArrayOf(OK.toByte())
                }
                // Everything the phone knows would be gone, at the word of a computer. That is done in the app.
                RESET -> throw No(DENIED)
                NEXT -> throw No(NOT_ALLOWED)
                else -> throw No(BAD_COMMAND)
            }
        } catch (e: No) {
            byteArrayOf(e.code.toByte())
        } catch (e: Cbor.Bad) {
            byteArrayOf(BAD_CBOR.toByte())
        } catch (e: Exception) {
            byteArrayOf(OTHER.toByte())
        } finally {
            waiting = false
        }
    }

    private fun info() = good(
        mapOf(
            1 to listOf("FIDO_2_0"),
            // All zero: a maker's number would be a lie.
            3 to ByteArray(16),
            4 to mapOf("rk" to true, "up" to true, "uv" to owner.ready, "plat" to false),
            5 to MESSAGE,
            7 to LIST,
            8 to ID,
        ),
    )

    private fun make(m: Map<*, *>): ByteArray {
        val hash = m.need<ByteArray>(1).also { if (it.size != 32) throw No(BAD_LENGTH) }
        val site = site(m.need<Map<*, *>>(2).need("id"))
        val user = m.need<Map<*, *>>(3)
        val userId = user.need<ByteArray>("id").also { if (it.size > 64) throw No(BAD_LENGTH) }
        val algorithms = m.need<List<*>>(4).map { a ->
            if (a !is Map<*, *>) throw No(BAD_TYPE)
            a.need<String>("type") to a.need<Long>("alg")
        }
        if (("public-key" to ES256) !in algorithms) throw No(BAD_ALGORITHM)
        val options = options(m[7L])
        if (options["up"] == false) throw No(BAD_OPTION)
        pin(m[8L], site)
        if (!owner.ready) throw No(DENIED)
        val refused = ids(m[5L])
        // A browser asks this only to have the key blink. Nothing is kept of it.
        if (site == BLINK) {
            nod("", Nod.SELECT)
            return blink(site, hash)
        }
        val known = owner.find(site)
        if (known.any { k -> refused.any { it.contentEquals(k.id) } }) {
            nod(site, Nod.ALREADY)
            throw No(EXCLUDED)
        }
        val id = ByteArray(ID).also { random.nextBytes(it) }
        val key = Passkey(id, site, userId, user.name("name"), user.name("displayName"), options["rk"] == true)
        var data = ByteArray(0)
        val signature = said {
            owner.make(key, stop) { public ->
                data = authData(site, UP or UV or NEW) + ByteArray(16) + byteArrayOf((ID shr 8).toByte(), ID.toByte()) + id + cose(public)
                data + hash
            }
        }
        return good(mapOf(1 to "packed", 2 to data, 3 to mapOf("alg" to ES256, "sig" to signature)))
    }

    /** A key that is forgotten at once. */
    private fun blink(site: String, hash: ByteArray): ByteArray {
        val pair = throwaway()
        val data = authData(site, UP or NEW) + ByteArray(16) + byteArrayOf(0, ID.toByte()) + ByteArray(ID).also { random.nextBytes(it) } + cose(pair.public as ECPublicKey)
        return good(mapOf(1 to "packed", 2 to data, 3 to mapOf("alg" to ES256, "sig" to sign(pair.private, data + hash))))
    }

    private fun get(m: Map<*, *>): ByteArray {
        val site = site(m.need(1))
        val hash = m.need<ByteArray>(2).also { if (it.size != 32) throw No(BAD_LENGTH) }
        val allowed = m[3L]?.let { ids(it) }.orEmpty()
        val options = options(m[5L])
        if ("rk" in options) throw No(STRANGE_OPTION)
        pin(m[6L], site)
        if (!owner.ready) throw No(DENIED)
        val known = owner.find(site)
        val keys = if (allowed.isEmpty()) known.filter { it.open } else known.filter { k -> allowed.any { it.contentEquals(k.id) } }
        if (options["up"] == false) {
            // Browsers look this way whether the right key is there, before anyone has to touch it. The
            // signature is from a throwaway key: what comes without a finger can never sign anyone in.
            if (options["uv"] == true) throw No(DENIED)
            val key = keys.firstOrNull() ?: throw No(NOTHING)
            if (allowed.isEmpty()) throw No(DENIED)
            val data = authData(site, 0)
            return assertion(key, data, sign(throwaway().private, data + hash), named = false)
        }
        if (keys.isEmpty()) {
            nod(site, Nod.NOTHING)
            throw No(NOTHING)
        }
        val data = authData(site, UP or UV)
        val (key, signature) = said { owner.use(site, keys.sortedByDescending { it.created }, data + hash, stop) }
        return assertion(key, data, signature, named = key.open)
    }

    private fun assertion(key: Passkey, data: ByteArray, signature: ByteArray, named: Boolean): ByteArray {
        val all = linkedMapOf<Any, Any>(1 to mapOf("id" to key.id, "type" to "public-key"), 2 to data, 3 to signature)
        if (named) all[4] = mapOf("id" to key.userId)
        return good(all)
    }

    /** We have no PIN of our own: the finger is asked for on the phone. An empty one only means "blink". */
    private fun pin(auth: Any?, site: String) {
        if (auth == null) return
        if (auth !is ByteArray) throw No(BAD_TYPE)
        if (auth.isNotEmpty()) throw No(BAD_PIN)
        nod(site, Nod.SELECT)
        throw No(NO_PIN)
    }

    private fun nod(site: String, why: Nod) = said { owner.nod(site, why, stop) }

    private fun <T> said(ask: () -> Said<T>): T {
        if (stop.now) throw No(CANCELLED)
        waiting = true
        return when (val a = ask()) {
            is Said.Yes -> a.it
            Said.No -> throw No(DENIED)
            Said.Late -> throw No(TIMEOUT)
            Said.Gone -> throw No(CANCELLED)
            Said.Full -> throw No(FULL)
            Said.Broken -> throw No(OTHER)
        }.also { waiting = false }
    }

    private fun fields(request: ByteArray) =
        Cbor.decode(request.copyOfRange(1, request.size)) as? Map<*, *> ?: throw No(BAD_TYPE)

    private inline fun <reified T> Map<*, *>.need(key: Any): T {
        val value = this[if (key is Int) key.toLong() else key] ?: throw No(MISSING)
        return value as? T ?: throw No(BAD_TYPE)
    }

    private fun Map<*, *>.name(key: String): String = when (val v = this[key]) {
        null -> ""
        is String -> plain(v)
        else -> throw No(BAD_TYPE)
    }

    private fun options(o: Any?): Map<*, *> {
        if (o == null) return emptyMap<String, Boolean>()
        if (o !is Map<*, *>) throw No(BAD_TYPE)
        for (k in listOf("rk", "up", "uv")) if (o[k] != null && o[k] !is Boolean) throw No(BAD_TYPE)
        return o
    }

    private fun ids(list: Any?): List<ByteArray> {
        if (list == null) return emptyList()
        if (list !is List<*>) throw No(BAD_TYPE)
        return list.map { e ->
            if (e !is Map<*, *>) throw No(BAD_TYPE)
            e.need<String>("type")
            e.need<ByteArray>("id")
        }
    }

    /** Only what can stand in an address. Then two that look alike can't be told apart wrongly on the screen. */
    private fun site(s: String): String {
        if (s.isEmpty() || s.length > 253 || s.any { it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' && it !in ".-_:" }) throw No(BAD_PARAMETER)
        return s
    }

    private fun authData(site: String, flags: Int) =
        MessageDigest.getInstance("SHA-256").digest(site.toByteArray(Charsets.US_ASCII)) + byteArrayOf(flags.toByte()) + ByteArray(4)

    private fun throwaway() = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    private fun sign(key: java.security.PrivateKey, data: ByteArray) = Signature.getInstance("SHA256withECDSA").run {
        initSign(key)
        update(data)
        sign()
    }

    private fun good(body: Map<*, *>): ByteArray = ByteArrayOutputStream().apply {
        write(OK)
        write(Cbor.encode(body))
    }.toByteArray()

    companion object {
        const val MAKE = 0x01
        const val GET = 0x02
        const val INFO = 0x04
        const val RESET = 0x07
        const val NEXT = 0x08
        const val SELECT = 0x0B

        const val OK = 0x00
        const val BAD_COMMAND = 0x01
        const val BAD_PARAMETER = 0x02
        const val BAD_LENGTH = 0x03
        const val BAD_TYPE = 0x11
        const val BAD_CBOR = 0x12
        const val MISSING = 0x14
        const val EXCLUDED = 0x19
        const val BAD_ALGORITHM = 0x26
        const val DENIED = 0x27
        const val FULL = 0x28
        const val STRANGE_OPTION = 0x2B
        const val BAD_OPTION = 0x2C
        const val CANCELLED = 0x2D
        const val NOTHING = 0x2E
        const val TIMEOUT = 0x2F
        const val NOT_ALLOWED = 0x30
        const val BAD_PIN = 0x33
        const val NO_PIN = 0x35
        const val OTHER = 0x7F

        /** The length of a name we give a key. */
        const val ID = 32
        const val MESSAGE = 4096
        private const val LIST = 32
        private const val ES256 = -7L
        private const val UP = 0x01
        private const val UV = 0x04
        private const val NEW = 0x40
        private const val BLINK = "make.me.blink"

        /** The public key the way websites want it. */
        fun cose(key: ECPublicKey): ByteArray =
            Cbor.encode(mapOf(1 to 2, 3 to ES256, -1 to 1, -2 to fixed(key.w.affineX), -3 to fixed(key.w.affineY)))

        private fun fixed(n: java.math.BigInteger): ByteArray {
            val raw = n.toByteArray()
            val out = ByteArray(32)
            val from = maxOf(0, raw.size - 32)
            System.arraycopy(raw, from, out, 32 - (raw.size - from), raw.size - from)
            return out
        }

        /** A name to be shown: nothing that turns the writing round, hides, or fills the screen. */
        fun plain(s: String): String {
            val out = StringBuilder()
            var i = 0
            while (i < s.length && out.length < 64) {
                val c = s.codePointAt(i)
                i += Character.charCount(c)
                when (Character.getType(c)) {
                    Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt(), Character.PRIVATE_USE.toInt(),
                    Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(), Character.UNASSIGNED.toInt(),
                    -> Unit
                    else -> out.appendCodePoint(c)
                }
            }
            return out.toString().trim()
        }
    }
}
