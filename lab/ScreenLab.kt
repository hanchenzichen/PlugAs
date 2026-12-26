// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.core.screen.*
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The second screen from the root helper on: the real helper and the real program at one end, a played
 * computer in a network of its own at the other. A small script stands in for Android's Wi-Fi.
 * Started by lab/screen.sh.
 */
object ScreenLab : HelperClient.Listener {
    private const val COMPUTER = "192.168.49.7"
    private val work = File(System.getProperty("lab.work"))
    private val wifi = File(work, "wifi")
    private val lab = System.getProperty("lab.folder")
    private lateinit var helper: Process
    private lateinit var c: HelperClient
    @Volatile private var end: ((ByteArray) -> Unit)? = null
    private var failed = 0

    override fun onState(state: String) {}
    override fun onData(kind: DeviceKind, data: ByteArray) { if (kind == DeviceKind.SCREEN) end?.invoke(data) }
    override fun onStalled(kind: DeviceKind) {}
    override fun onTrialOver(error: PlugException?) {}
    override fun onEnded(why: PlugException) {}
    override fun onLog(line: String) = println("    log: $line")
    override fun onClosed() { end?.invoke(ByteArray(0)) }

    private fun start() {
        helper = ProcessBuilder("java", "-Dlab.gate=$work/gate", "-XX:TieredStopAtLevel=1", "-cp", System.getProperty("java.class.path"),
            "app.plugas.lab.LabMainKt", "$work/state", "$work/media", System.getProperty("lab.programs")).start()
        c = HelperClient(helper, this).also { it.connect(60) }
    }
    private fun expect(ok: Boolean, what: () -> Any?) { if (!ok) throw AssertionError("${what()}") }
    private fun check(name: String, block: () -> Unit) {
        val t = System.currentTimeMillis()
        try { block(); println("PASS $name (${System.currentTimeMillis() - t} ms)") } catch (e: Throwable) { failed++; println("FAIL $name: $e"); e.stackTrace.take(3).forEach { println("    at $it") } }
        end = null; gone(); runCatching { c.closeScreen() }
    }
    private fun until(what: String, ms: Long = 10000, ok: () -> Boolean) { val e = System.currentTimeMillis() + ms; while (!ok()) { expect(System.currentTimeMillis() < e) { "timed out: $what" }; Thread.sleep(30) } }

    private val touched = java.util.concurrent.CopyOnWriteArrayList<String>()
    /** Without a way back nothing of it goes anywhere. */
    private fun sent(d: ByteArray): Boolean { c.send(DeviceKind.TOUCHSCREEN, d); Thread.sleep(200); return touched.isNotEmpty() }
    private var computer: Process? = null
    /** Without a word, as when it is switched off. */
    private fun gone() { computer?.let { p -> p.descendants().forEach { it.destroyForcibly() }; p.destroyForcibly(); p.waitFor() } }
    private fun computer(vararg command: String) {
        val p = ProcessBuilder(listOf("ip", "netns", "exec", "pc", "python3") + command).redirectErrorStream(true).start(); computer = p
        thread(isDaemon = true) { runCatching { p.inputStream.bufferedReader().forEachLine { if (it.startsWith("touch: ")) touched.add(it.removePrefix("touch: ")) else println("    computer: $it") } } }
        until("computer listens") { sh("ip netns exec pc ss -ltn").contains(":7236 ") }
        // As on the phone: only who has spoken to it is known.
        sh("ip netns exec pc python3 -c 'import socket; s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM); s.bind((\"$COMPUTER\",0)); s.sendto(b\"x\",(\"192.168.49.1\",9))'")
    }
    private fun sh(line: String): String = ProcessBuilder("bash", "-c", line).redirectErrorStream(true).start().run { inputStream.bufferedReader().readText().also { waitFor() } }
    private fun program() = sh("pgrep -x libplugscreen.s").lines().filter { it.isNotBlank() }
    private fun listening() = sh("ss -lun").contains(":${ScreenSession.PORT} ")

    /** What the app has behind the helper. */
    private class Shown { @Volatile var touch: TouchWay? = null; var pictures = 0; var bytes = 0L; @Volatile var playing = false; val ends = LinkedBlockingQueue<String>(); lateinit var session: ScreenSession; val file = File(work, "shown.h264").outputStream().buffered() }
    private fun show(address: String = COMPUTER, touch: Boolean = false): Shown {
        val s = Shown()
        s.session = ScreenSession("My phone", ScreenMode.FULL60, emptyList(), touch, { c.send(DeviceKind.SCREEN, it) }, object : ScreenSession.Events {
            override fun onPlaying() { s.playing = true }
            override fun onTouch(way: TouchWay?) { s.touch = way }
            override fun onMode(size: ScreenSize?) {}
            override fun onPicture(data: ByteArray, micros: Long, key: Boolean) { s.pictures++; s.bytes += data.size; s.file.write(data) }
            override fun onSound(data: ByteArray, micros: Long) {}
            override fun onEnd(why: String) { s.file.close(); s.ends.add(why) }
        })
        end = { if (it.isEmpty()) s.session.cut() else s.session.heard(it) }
        c.joinScreen("p2p-t0", address, 7236)
        return s
    }

    @JvmStatic fun main(args: Array<String>) {
        start()
        check("open: the Wi-Fi offers a screen, and nothing listens yet") {
            c.openScreen("DIRECT-PA-PlugAs"); expect(wifi.readText().trim() == "root DIRECT-PA-PlugAs 0 0") { wifi.readText() }
            expect(!listening() && program().isEmpty()) { "somebody listens" }
            c.closeScreen(); expect(wifi.readText().trim() == "before") { wifi.readText() }
        }
        check("the computer's picture comes through, 60 a second, and no packet is lost") {
            c.openScreen("DIRECT-PA-PlugAs"); computer("$lab/screen-source.py", COMPUTER, "7236", "6", "0"); val s = show()
            until("playing") { s.playing }
            val p = program(); expect(p.size == 1) { p }
            val status = File("/proc/${p[0]}/status").readText()
            for (line in listOf("Uid:\t9999\t9999\t9999\t9999", "Gid:\t9999\t9999\t9999\t9999", "CapPrm:\t0000000000000000", "CapEff:\t0000000000000000", "NoNewPrivs:\t1", "Seccomp:\t2")) expect(line in status) { status }
            expect(s.ends.poll(20, TimeUnit.SECONDS) == "closed") { "no end" }
            expect(s.pictures > 300 && s.session.lost == 0) { "${s.pictures} pictures, ${s.session.lost} lost" }
            until("the program ends") { program().isEmpty() }; expect(!listening()) { "still listens" }
            println("    ${s.pictures} pictures, ${s.bytes / 1024} KB")
        }
        check("a stranger in the same network is not heard, and an unknown address is found by itself") {
            c.openScreen("DIRECT-PA-PlugAs"); computer("$lab/screen-source.py", COMPUTER, "7236", "4", "0"); sh("ip neigh flush dev p2p-t0")
            sh("ip netns exec pc python3 -c 'import socket; s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM); s.bind((\"$COMPUTER\",0)); s.sendto(b\"x\",(\"192.168.49.1\",9))'")
            val s = show(""); until("playing") { s.playing }
            ProcessBuilder("ip", "netns", "exec", "pc", "python3", "$lab/screen-stranger.py", "192.168.49.8", "192.168.49.1", "${ScreenSession.PORT}", "3").start()
            expect(s.ends.poll(20, TimeUnit.SECONDS) == "closed") { "no end" }
            expect(s.pictures > 150 && s.session.lost == 0) { "${s.pictures} pictures, ${s.session.lost} lost" }
            expect(!File(work, "shown.h264").readBytes().toString(Charsets.ISO_8859_1).contains("STRANGER")) { "heard the stranger" }
        }
        check("the computer disappears in the middle: it is said at once, and the next one can come") {
            for (round in 1..3) {
                c.openScreen("DIRECT-PA-PlugAs"); computer("$lab/screen-source.py", COMPUTER, "7236", "30", "0"); val s = show()
                until("pictures") { s.pictures > 30 }
                gone(); expect(s.ends.poll(5, TimeUnit.SECONDS) != null) { "not noticed" }
                c.leaveScreen(); expect(program().isEmpty()) { program() }
            }
        }
        check("the user leaves in the middle: a goodbye, then nothing listens any more") {
            c.openScreen("DIRECT-PA-PlugAs"); computer("$lab/screen-source.py", COMPUTER, "7236", "30", "0"); val s = show()
            until("pictures") { s.pictures > 30 }
            val t = System.nanoTime(); s.session.leave(); c.leaveScreen(); c.closeScreen()
            expect(program().isEmpty() && !listening() && wifi.readText().trim() == "before") { "left over" }
            println("    after ${(System.nanoTime() - t) / 1_000_000} ms")
            until("the computer has heard the goodbye") { computer?.isAlive == false }
        }
        fun picture(name: String) { c.openScreen("DIRECT-PA-PlugAs"); computer("$lab/screen-source.py", COMPUTER, "7236", "30", "0", name) }
        for (kind in TouchWay.Kind.values()) check("fingers reach the computer as $kind, the program has no rights, and its end lifts them") {
            touched.clear(); picture(kind.name); val s = show(touch = true); until("asked for") { s.touch != null }; expect(s.touch!!.kind == kind) { s.touch }
            expect(!sent(byteArrayOf(1))) { "before" }; c.touchScreen(s.touch!!.port, TouchBack.farewell(kind)); val t = TouchBack(kind, ScreenMode.FULL60.size) { c.send(DeviceKind.TOUCHSCREEN, it) }
            val p = program(); expect(p.size == 2) { p }; for (one in p) File("/proc/$one/status").readText().let { for (line in listOf("Uid:\t9999\t9999\t9999\t9999", "CapEff:\t0000000000000000", "NoNewPrivs:\t1", "Seccomp:\t2")) expect(line in it) { it } }
            t.begin(1); t.down(1, 0, 32767, 2); repeat(500) { t.move(1, it * 60, 32767); t.moved(3L + it); Thread.sleep(1) }; t.up(1, 600); t.down(1, 5, 5, 700)
            until("all of it") { touched.count { "finger" in it } == 502 }; expect(s.session.lost == 0) { "${s.session.lost} lost" }
            // Without a word from the app
            if (kind == TouchWay.Kind.HID) c.leaveScreen() else { helper.destroyForcibly() }
            until("lifted") { touched.lastOrNull() == "all up" }; until("gone") { program().isEmpty() }; if (kind != TouchWay.Kind.HID) start()
        }
        check("the way back is refused, breaks, or takes nothing: the picture goes on") {
            touched.clear(); picture("HID"); val s = show(touch = true); until("asked for") { s.touch != null }; until("pictures") { s.pictures > 10 }
            for (port in listOf(1, 7236)) try { c.touchScreen(port, ByteArray(0)); expect(port == 7236) { "allowed $port" } } catch (e: PlugException) { expect(port == 1) { e } }
            try { c.touchScreen(0, ByteArray(0)); throw AssertionError("allowed") } catch (_: PlugException) {}; try { c.touchScreen(9, ByteArray(1000)); throw AssertionError("allowed") } catch (_: PlugException) {}
            // Its other port takes a connection and reads nothing
            c.touchScreen(s.touch!!.port + 1, ByteArray(200)); repeat(3000) { c.send(DeviceKind.TOUCHSCREEN, ByteArray(30000)) }
            until("only the picture is left") { program().size == 1 }; val before = s.pictures; until("pictures go on") { s.pictures > before + 60 }
            val t = System.nanoTime(); c.leaveScreen(); expect(System.nanoTime() - t < 3_000_000_000L) { "slow" }
        }
        check("only Wi-Fi Direct, only real addresses, only after opening") {
            fun refused(what: String, block: () -> Unit) { try { block() } catch (e: PlugException) { return }; throw AssertionError("allowed: $what") }
            refused("not open") { c.joinScreen("p2p-t0", COMPUTER, 7236) }
            c.openScreen("DIRECT-PA-PlugAs")
            for (n in listOf("eth0", "wlan0", "lo", "p2p-t0; reboot", "p2p/../x", "", "p2p-gone")) refused(n) { c.joinScreen(n, COMPUTER, 7236) }
            for (a in listOf("example.com", "-x", "1.2.3", "::1")) refused(a) { c.joinScreen("p2p-t0", a, 7236) }
            for (p in listOf(0, -1, 70000)) refused("$p") { c.joinScreen("p2p-t0", COMPUTER, p) }
            refused("name") { c.openScreen("DIRECT-x; reboot") }
            expect(program().isEmpty()) { program() }
        }
        check("a computer that takes nothing more can't hold up the helper") {
            c.openScreen("DIRECT-PA-PlugAs"); computer("$lab/screen-stranger.py", "deaf", COMPUTER)
            val gone = LinkedBlockingQueue<Int>(); end = { if (it.isEmpty()) gone.add(1) }
            c.joinScreen("p2p-t0", COMPUTER, 7236); Thread.sleep(500)
            repeat(3000) { c.send(DeviceKind.SCREEN, ByteArray(60000)) }
            expect(gone.poll(10, TimeUnit.SECONDS) != null) { "still there" }
            val t = System.nanoTime(); c.closeScreen(); expect(System.nanoTime() - t < 3_000_000_000L) { "slow" }
        }
        check("the first way in is refused: the second one is tried, and a phone that refuses both is unchanged") {
            File(work, "refuse").writeText("root"); c.openScreen("DIRECT-PA-PlugAs"); expect(wifi.readText().trim() == "shell DIRECT-PA-PlugAs 2000 2000") { wifi.readText() }; c.closeScreen()
            File(work, "refuse").writeText("root shell")
            try { c.openScreen("DIRECT-PA-PlugAs"); throw AssertionError("allowed") } catch (e: PlugException) { expect(e.code == PlugError.SCREEN_REFUSED) { e } }
            File(work, "refuse").delete(); expect(wifi.readText().trim() == "before") { wifi.readText() }
        }
        check("the helper is killed while showing: the Wi-Fi is put back and the program ends") {
            c.openScreen("DIRECT-PA-PlugAs"); computer("$lab/screen-source.py", COMPUTER, "7236", "30", "0"); val s = show()
            until("pictures") { s.pictures > 30 }
            helper.destroyForcibly(); until("put back") { wifi.readText().trim() == "before" && program().isEmpty() && !listening() }
            expect(s.ends.poll(5, TimeUnit.SECONDS) != null) { "not noticed" }; start()
        }
        check("the app is gone while showing: the same") {
            c.openScreen("DIRECT-PA-PlugAs"); computer("$lab/screen-source.py", COMPUTER, "7236", "30", "0"); val s = show()
            until("pictures") { s.pictures > 30 }
            c.close(); until("put back") { wifi.readText().trim() == "before" && program().isEmpty() && !listening() }
            expect(helper.waitFor(10, TimeUnit.SECONDS)) { "helper stays" }
        }
        println(if (failed == 0) "SCREEN: ALL PASSED" else "SCREEN: $failed FAILED"); System.exit(minOf(failed, 1))
    }
}
