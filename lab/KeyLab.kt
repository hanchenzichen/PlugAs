// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.core.key.*
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.clean
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.picture
import app.plugas.lab.LabTest.udc
import app.plugas.lab.LabTest.until
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.TimeUnit

/**
 * The security key against the programs that Linux computers really use: libfido2, OpenSSH and python-fido2.
 * Only the finger and the phone's key store are played here.
 */
object KeyLab : KeyOwner {
    @Volatile private var brain: KeyHid? = null
    fun hear(data: ByteArray) { brain?.heard(data) }

    enum class Mood { YES, NO, AWAY }
    @Volatile var mood = Mood.YES
    val asked = java.util.concurrent.LinkedBlockingQueue<String>()
    private val keys = LinkedHashMap<Passkey, KeyPair>()

    override val ready = true
    override fun find(site: String) = synchronized(keys) { keys.keys.filter { it.site == site } }
    private fun <T> finger(what: String, stop: KeyHid.Stop, then: () -> T): Said<T> {
        asked.add(what)
        if (mood == Mood.NO) return Said.No
        while (mood == Mood.AWAY) { if (stop.now) return Said.Gone; Thread.sleep(20) }
        // As long as a quick finger takes.
        Thread.sleep(300)
        return Said.Yes(then())
    }
    override fun nod(site: String, why: Nod, stop: KeyHid.Stop) = finger("$why $site", stop) {}
    override fun make(key: Passkey, stop: KeyHid.Stop, sign: (ECPublicKey) -> ByteArray) = finger("make ${key.site} ${key.userName}", stop) {
        val pair = KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }
        val data = sign(pair.public as ECPublicKey)
        synchronized(keys) { keys[key] = pair }
        sign(pair, data)
    }
    override fun use(site: String, keys: List<Passkey>, data: ByteArray, stop: KeyHid.Stop) = finger("use $site ${keys.size}", stop) {
        keys.first() to sign(synchronized(this.keys) { this.keys.getValue(keys.first()) }, data)
    }
    private fun sign(pair: KeyPair, data: ByteArray) = Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(data); sign() }

    /** Runs a program of the computer and gives back what it wrote and how it ended. */
    fun tool(vararg command: String, input: String = "", seconds: Long = 40): Pair<Int, String> {
        val p = ProcessBuilder(*command).redirectErrorStream(true).start()
        p.outputStream.use { it.write(input.toByteArray()) }
        val text = StringBuilder(); val t = kotlin.concurrent.thread(isDaemon = true) { p.inputStream.bufferedReader().forEachLine { text.append(it).append('\n') } }
        if (!p.waitFor(seconds, TimeUnit.SECONDS)) { p.destroyForcibly(); throw AssertionError("${command[0]} hangs: $text") }
        t.join(2000)
        return p.exitValue() to text.toString()
    }
    private fun good(vararg command: String, input: String = "") = tool(*command, input = input).let { (end, text) -> expect(end == 0) { "${command.toList()} ended with $end: $text" }; text }

    fun node(): String = until("security key on the computer") {
        File("/sys/class/hidraw").listFiles().orEmpty().firstOrNull { h -> File(h, "device/report_descriptor").let { it.exists() && it.readBytes().take(3) == listOf(0x06.toByte(), 0xD0.toByte(), 0xF1.toByte()) } }
            ?.let { "/dev/${it.name}" }?.takeIf { File(it).exists() }
    }
    private val hash = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
    private val user = java.util.Base64.getEncoder().encodeToString("nobody".toByteArray())

    fun run(before: String) {
        lateinit var c: HelperClient
        check("helper starts") { c = LabTest.start(); c.scan() }
        fun plug(vararg more: DeviceKind) {
            brain?.close()
            brain = KeyHid(Ctap(this)) { c.send(DeviceKind.SECURITY_KEY, it) }
            c.plug(PlugRequest(setOf(DeviceKind.SECURITY_KEY, *more))); LabTest.ready()
        }
        check("the computer finds a security key and asks what it can do") {
            plug()
            val text = good("fido2-token", "-I", node()); println(text.lines().joinToString("\n") { "    $it" })
            expect("FIDO_2_0" in text && "es256" in text.lowercase() || "rk, " in text) { text }
            expect(asked.isEmpty()) { asked }
        }
        lateinit var id: String
        check("libfido2 registers and proves it, then signs in and proves that") {
            asked.clear()
            val made = good("fido2-cred", "-M", node(), input = "$hash\nexample.org\nsomebody\n$user\n")
            val key = good("fido2-cred", "-V", input = made); id = key.lines().first()
            File("/tmp/pub").writeText(key.lines().drop(1).joinToString("\n"))
            val signed = good("fido2-assert", "-G", node(), input = "$hash\nexample.org\n$id\n")
            good("fido2-assert", "-V", "/tmp/pub", input = signed)
            // It was not asked to be found without its name.
            expect(tool("fido2-assert", "-G", "-r", node(), input = "$hash\nexample.org\n").first != 0) { "found without its name" }
        }
        // A test that fails pulls the plug, and the next one shall not suffer for it.
        fun check(name: String, block: () -> Unit) = LabTest.check(name) { if (clean()) plug(); block() }
        check("a passkey is found without its name") {
            asked.clear()
            good("fido2-cred", "-M", "-r", node(), input = "$hash\nexample.net\nsomebody\n$user\n")
            good("fido2-assert", "-G", "-r", node(), input = "$hash\nexample.net\n")
            expect(asked.toList() == listOf("make example.net somebody", "use example.net 1")) { asked }
        }
        check("ssh-keygen makes a key, and it signs") {
            File("/tmp/ssh").mkdirs()
            good("ssh-keygen", "-q", "-t", "ecdsa-sk", "-O", "device=${node()}", "-N", "", "-f", "/tmp/ssh/id")
            File("/tmp/ssh/text").writeText("hello"); File("/tmp/ssh/who").writeText("me " + File("/tmp/ssh/id.pub").readText())
            good("ssh-keygen", "-q", "-Y", "sign", "-f", "/tmp/ssh/id", "-n", "file", "/tmp/ssh/text")
            good("ssh-keygen", "-Y", "verify", "-f", "/tmp/ssh/who", "-I", "me", "-n", "file", "-s", "/tmp/ssh/text.sig", input = "hello")
        }
        check("refused on the phone: nothing is made and nothing is signed") {
            mood = Mood.NO; val n = keys.size
            expect(tool("fido2-cred", "-M", node(), input = "$hash\nexample.org\nsomebody\n$user\n").first != 0) { "made" }
            expect(tool("fido2-assert", "-G", node(), input = "$hash\nexample.org\n$id\n").first != 0) { "signed" }
            expect(keys.size == n) { keys.size }
            mood = Mood.YES
        }
        check("a computer cannot wipe or list anything") {
            val n = keys.size; asked.clear()
            println("    " + tool("fido2-token", "-R", node()).second.trim()); println("    " + tool("fido2-token", "-L", "-r", node(), input = "\n").second.trim())
            expect(keys.size == n && asked.isEmpty()) { "${keys.size} $asked" }
        }
        check("python-fido2: the standard's own questions, and wrong ones") { println(good("python3", "-I", System.getProperty("lab.dir") + "/key-client.py", node()).lines().joinToString("\n") { "    $it" }) }
        System.getProperty("lab.browser").orEmpty().let { browser ->
            if (browser.isEmpty()) println("    no browser given, so that part is left out")
            else check("a website in a real browser registers and signs in") {
                asked.clear()
                val (end, text) = tool("python3", "-I", System.getProperty("lab.dir") + "/key-browser.py", browser, seconds = 200)
                println(text.lines().joinToString("\n") { "    $it" }); println("    asked: $asked"); expect(end == 0) { "see above" }
            }
        }
        check("asked the moment the computer knows it, as browsers do: it answers every time") {
            repeat(8) {
                c.unplug(); brain?.close(); brain = KeyHid(Ctap(this)) { d -> c.send(DeviceKind.SECURITY_KEY, d) }
                val early = java.util.concurrent.FutureTask { val end = System.currentTimeMillis() + 15000; var n: File? = null
                    while (n == null && System.currentTimeMillis() < end) n = File("/dev").listFiles().orEmpty().firstOrNull { f -> f.name.startsWith("hidraw") }
                    tool("fido2-token", "-I", n!!.path) }
                kotlin.concurrent.thread { early.run() }
                c.plug(PlugRequest(setOf(DeviceKind.SECURITY_KEY)))
                early.get(20, TimeUnit.SECONDS).let { (end, text) -> expect(end == 0 && "FIDO_2_0" in text) { "round $it: $text" } }
            }
        }
        check("cancelled on the computer: the phone stops asking") {
            mood = Mood.AWAY; asked.clear()
            println("    " + good("python3", "-I", System.getProperty("lab.dir") + "/key-client.py", node(), "cancel").trim())
            mood = Mood.YES
        }
        check("pulled out while waiting for a finger: the next time works") {
            mood = Mood.AWAY; asked.clear()
            val p = ProcessBuilder("fido2-assert", "-G", node()).redirectErrorStream(true).start()
            p.outputStream.use { it.write("$hash\nexample.org\n$id\n".toByteArray()) }
            until("asked") { asked.peek() }
            c.unplug(); expect(p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); "the computer's program hangs" }
            mood = Mood.YES
            plug(DeviceKind.KEYBOARD); good("fido2-assert", "-G", node(), input = "$hash\nexample.org\n$id\n")
        }
        check("and everything of the phone's is as before") {
            c.unplug(); expect(clean() && udc("g1") == "dummy_udc.0" && picture("g1") == before) { picture("g1") }
        }
        brain?.close()
    }
}
