// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import app.plugas.core.key.KeyHid
import app.plugas.core.key.KeyOwner
import app.plugas.core.key.Nod
import app.plugas.core.key.Passkey
import app.plugas.core.key.Said
import app.plugas.ui.SinceApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The sign-ins this phone keeps, and the questions about them. The private keys are made in the phone's
 * secure hardware and never leave it; each use of one takes a finger or the screen lock, which Android
 * itself checks. Kept here is only what they are for. No site and no name goes into the log.
 */
class KeySafe(private val app: Context, private val log: (String) -> Unit, private val changed: () -> Unit) : KeyOwner {
    enum class Why { MAKE, USE, SELECT, ALREADY, NOTHING }

    /** What the panel tells. */
    internal sealed class Tap {
        class Go(val key: Passkey?) : Tap()
        object No : Tap()

        /** Android has checked the finger, so the signature may be made now. */
        object Proved : Tap()

        /** The finger didn't work out, but the question stands. */
        object Back : Tap()

        /** Nobody tapped, and nobody has to any more. */
        class Ended(val how: Said<Nothing>) : Tap()
    }

    /** One question of the computer's. */
    class Ask(val why: Why, val site: String, val keys: List<Passkey>) {
        internal val taps = LinkedBlockingQueue<Tap>()
        internal val ends = SystemClock.elapsedRealtime() + PATIENCE

        /** Set while it is Android's turn to ask for the finger. */
        @Volatile var signer: Signature? = null
            internal set

        fun go(key: Passkey? = null) = taps.offer(Tap.Go(key))
        fun no() = taps.offer(Tap.No)
        fun proved() = taps.offer(Tap.Proved)
        fun back() = taps.offer(Tap.Back)
    }

    /** What the computer wants to know right now. */
    @Volatile var ask: Ask? = null
        private set

    /** Keys that Android has thrown away, because the screen lock was taken off in the meantime. */
    private val dead = HashSet<String>()
    private val file = AtomicFile(File(app.filesDir, "keys.json"))
    private var known: List<Passkey>? = null
    @Volatile private var unreadable = false

    /** The time until which nothing is asked, after a no. A computer that asks again and again gets nowhere. */
    private var quiet = 0L

    override val ready: Boolean get() = Build.VERSION.SDK_INT >= 30 && app.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    fun all(): List<Passkey> = synchronized(this) { known ?: read().also { known = it } }

    fun isDead(key: Passkey) = synchronized(this) { name(key) in dead }

    override fun find(site: String) = all().filter { it.site == site && !isDead(it) }

    fun delete(key: Passkey) {
        synchronized(this) {
            write(all().filter { it !== key })
            drop(name(key))
        }
        changed()
    }

    override fun nod(site: String, why: Nod, stop: KeyHid.Stop): Said<Unit> = asking(Ask(Why.valueOf(why.name), site, emptyList()), stop) { a ->
        when (val t = wait(a, stop)) {
            is Tap.Go -> Said.Yes(Unit)
            is Tap.Ended -> t.how
            else -> Said.No
        }
    }

    override fun make(key: Passkey, stop: KeyHid.Stop, sign: (ECPublicKey) -> ByteArray): Said<ByteArray> {
        if (Build.VERSION.SDK_INT < 30) return Said.Broken
        if (all().size >= MOST) return Said.Full
        if (unreadable) return Said.Broken
        return make30(key, stop, sign)
    }

    @SinceApi(30)
    private fun make30(key: Passkey, stop: KeyHid.Stop, sign: (ECPublicKey) -> ByteArray): Said<ByteArray> {
        var kept = false
        try {
            return asking(Ask(Why.MAKE, key.site, listOf(key)), stop) { a ->
                var public: PublicKey? = null
                finger(a, stop, {
                    val p = public ?: generate(name(key)).also { public = it }
                    sign(p as ECPublicKey)
                }) { name(key) }
            }.also { said ->
                if (said !is Said.Yes) return@also
                val now = Passkey(key.id, key.site, key.userId, key.userName, key.userTitle, key.open, System.currentTimeMillis())
                synchronized(this) {
                    // A website that makes a second one for the same account means it in place of the first.
                    val old = if (key.open) all().filter { it.open && it.site == key.site && it.userId.contentEquals(key.userId) } else emptyList()
                    write(all() - old.toSet() + now)
                    kept = true
                    for (o in old) drop(name(o))
                }
            }
        } finally {
            if (!kept) drop(name(key))
            changed()
        }
    }

    override fun use(site: String, keys: List<Passkey>, data: ByteArray, stop: KeyHid.Stop): Said<Pair<Passkey, ByteArray>> =
        asking(Ask(Why.USE, site, keys), stop) { a ->
            var picked = keys.first()
            finger(a, stop, { data }) { k ->
                picked = k ?: picked
                name(picked)
            }.map { picked to it }
        }

    private fun <T> asking(a: Ask, stop: KeyHid.Stop, block: (Ask) -> Said<T>): Said<T> {
        if (SystemClock.elapsedRealtime() < quiet) return Said.No
        ask = a
        changed()
        return try {
            block(a).also { if (it === Said.No) quiet = SystemClock.elapsedRealtime() + QUIET }
        } catch (e: Exception) {
            // The name of the mistake only: its words may hold more.
            log(e.javaClass.simpleName)
            Said.Broken
        } finally {
            a.signer = null
            ask = null
            changed()
        }
    }

    /** First the user looks at the question and taps, then comes the finger. Until then nothing can be signed. */
    private fun finger(a: Ask, stop: KeyHid.Stop, data: () -> ByteArray, alias: (Passkey?) -> String): Said<ByteArray> {
        while (true) {
            val t = when (val w = wait(a, stop)) {
                is Tap.Go -> w
                is Tap.Ended -> return w.how
                Tap.No -> return Said.No
                Tap.Proved, Tap.Back -> continue
            }
            val named = alias(t.key)
            val bytes = data()
            val signer = Signature.getInstance("SHA256withECDSA")
            try {
                val key = store().getKey(named, null) as PrivateKey? ?: throw KeyPermanentlyInvalidatedException()
                signer.initSign(key)
            } catch (e: KeyPermanentlyInvalidatedException) {
                log("a key is no longer there")
                synchronized(this) { dead.add(named) }
                return Said.Broken
            }
            a.signer = signer
            changed()
            val w = wait(a, stop)
            a.signer = null
            changed()
            when (w) {
                Tap.Proved -> {
                    signer.update(bytes)
                    return Said.Yes(signer.sign())
                }
                is Tap.Ended -> return w.how
                Tap.No -> return Said.No
                is Tap.Go, Tap.Back -> continue
            }
        }
    }

    private fun wait(a: Ask, stop: KeyHid.Stop): Tap {
        while (true) {
            a.taps.poll(100, TimeUnit.MILLISECONDS)?.let { return it }
            if (stop.now) return Tap.Ended(Said.Gone)
            if (SystemClock.elapsedRealtime() > a.ends) return Tap.Ended(Said.Late)
        }
    }

    // Android's key store

    private fun store() = KeyStore.getInstance(ANDROID).apply { load(null) }

    @SinceApi(30)
    private fun generate(alias: String): PublicKey = try {
        // A chip of its own, where the phone has one.
        generate(alias, true)
    } catch (e: Exception) {
        log("no chip of its own: ${e.javaClass.simpleName}")
        generate(alias, false)
    }

    @SinceApi(30)
    @SuppressLint("NewApi")
    private fun generate(alias: String, own: Boolean): PublicKey {
        val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID).run {
            initialize(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                    .setIsStrongBoxBacked(own)
                    .build(),
            )
            generateKeyPair()
        }
        // One that lies in the phone's ordinary memory could be copied by any app with root.
        @Suppress("DEPRECATION")
        val safe = KeyFactory.getInstance(pair.private.algorithm, ANDROID).getKeySpec(pair.private, KeyInfo::class.java).isInsideSecureHardware
        if (!safe) throw IllegalStateException("no secure hardware")
        return pair.public
    }

    private fun drop(alias: String) {
        try {
            store().deleteEntry(alias)
        } catch (e: Exception) {
            log("delete: ${e.javaClass.simpleName}")
        }
    }

    private fun name(key: Passkey) = PREFIX + Base64.encodeToString(key.id, FLAGS)

    // What they are for

    private fun read(): List<Passkey> {
        val list = try {
            val all = JSONArray(String(file.readFully(), Charsets.UTF_8))
            List(all.length()) { i ->
                val o = all.getJSONObject(i)
                fun bytes(n: String) = Base64.decode(o.getString(n), FLAGS)
                Passkey(bytes("id"), o.getString("site"), bytes("user"), o.optString("name"), o.optString("title"), o.optBoolean("open"), o.optLong("created"))
            }
        } catch (_: FileNotFoundException) {
            emptyList()
        } catch (e: Exception) {
            // Better none than wrong ones. Nothing new is noted either, so that nothing is made worse.
            log("list: ${e.javaClass.simpleName}")
            unreadable = true
            return emptyList()
        }
        // The app may have been ended between making a key and noting what it is for, or the lock was removed.
        try {
            val names = list.map { name(it) }.toSet()
            val there = store().aliases().toList().filter { it.startsWith(PREFIX) }
            for (a in there) if (a !in names) drop(a)
            dead.addAll(names - there.toSet())
        } catch (e: Exception) {
            log("key store: ${e.javaClass.simpleName}")
        }
        return list
    }

    private fun write(list: List<Passkey>) {
        val all = JSONArray()
        for (k in list) all.put(
            JSONObject().put("id", Base64.encodeToString(k.id, FLAGS)).put("site", k.site).put("user", Base64.encodeToString(k.userId, FLAGS))
                .put("name", k.userName).put("title", k.userTitle).put("open", k.open).put("created", k.created),
        )
        val out = file.startWrite()
        try {
            out.write(all.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: java.io.IOException) {
            file.failWrite(out)
            throw e
        }
        known = list
    }

    companion object {
        private const val ANDROID = "AndroidKeyStore"
        private const val PREFIX = "key-"
        private const val FLAGS = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING

        /** Programs on computers give up earlier. */
        private const val PATIENCE = 120_000L
        private const val QUIET = 2_000L
        private const val MOST = 200
    }
}
