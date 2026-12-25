// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.clean
import app.plugas.lab.LabTest.config
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.rd
import app.plugas.lab.LabTest.sh
import app.plugas.lab.LabTest.udc
import app.plugas.lab.LabTest.until
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The camera, from the app's end of the pipe to a program on the computer. The usual loop-back
 * controller can't carry video, so phone and computer are joined over the machine's own network
 * (usbip), with the change in vudc-video.patch.
 */
object CameraLab {
    private const val PORT = "usbip-vudc.0"
    private val frames = File(System.getProperty("lab.frames"))
    private fun load(kind: String) = frames.listFiles()!!.filter { it.name.startsWith(kind) }.sortedBy { it.name }.map { it.readBytes() }
    private fun sum(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).toList()
    /** The virtual cable drops the first try after the computer let go, whatever is plugged in. So it looks and tries again. */
    private fun attach() {
        for (attempt in 0 until 4) {
            println(sh("python3", "-I", File(System.getProperty("lab.dir"), "attach.py").path))
            for (i in 0 until 30) { if (joined()) { Thread.sleep(700); if (joined()) return }; Thread.sleep(100) }
        }
        throw AssertionError("the virtual cable does not hold")
    }
    private fun joined() = File("/sys/bus/usb/devices").listFiles().orEmpty().any { "vhci_hcd" in it.canonicalPath && File(it, "bDeviceClass").exists() && !it.name.startsWith("usb") }

    /** The computer's cameras; the phone's end hangs below a gadget. */
    private fun cameras() = File("/sys/class/video4linux").listFiles().orEmpty()
        .filter { "vhci_hcd" in it.canonicalPath && File("/dev/${it.name}").exists() }.sortedBy { it.name }
    private fun camera() = until("camera on the computer") { cameras().firstOrNull() }.name
    private fun phoneNodes() = File("/sys/class/video4linux").listFiles().orEmpty().filter { "vhci_hcd" !in it.canonicalPath }

    /** The virtual cable now and then falls out by itself when a picture is cancelled ("cannot find a urb"): its own fault, so it is put back, but only when it said so. */
    private var fallen = 0
    private fun cable() {
        if (joined()) return
        val said = sh("dmesg").lines().count { "cannot find a urb" in it }
        expect(said > fallen) { "the computer lost the phone, and it was not the virtual cable" }
        fallen = said; println("    the virtual cable fell out by itself, put back"); attach()
    }

    private fun capture(size: String, count: Int, file: String = "/tmp/out.mjpg"): Process {
        cable()
        val (w, h) = size.split("x")
        return ProcessBuilder("v4l2-ctl", "-d", "/dev/${camera()}", "--set-fmt-video=width=$w,height=$h,pixelformat=MJPG",
            "--stream-mmap", "--stream-count=$count", "--stream-to=$file").redirectErrorStream(true).redirectOutput(File("/tmp/v4l2.txt")).start()
    }

    /** Cuts what arrived into pictures and counts those that are exactly one of [sent]. */
    private fun judge(sent: List<ByteArray>, count: Int, file: String = "/tmp/out.mjpg") {
        val data = File(file).readBytes(); val known = sent.map { sum(it) }.toSet()
        val starts = (0..data.size - 3).filter { data[it] == 0xFF.toByte() && data[it + 1] == 0xD8.toByte() && data[it + 2] == 0xFF.toByte() }
        val got = starts.mapIndexed { i, s -> data.copyOfRange(s, starts.getOrElse(i + 1) { data.size }) }
        val good = got.count { sum(it) in known }
        println("    $good of ${got.size} pictures arrived unchanged")
        expect(got.size >= count && good >= count - 1) { "$good of ${got.size}" }
    }

    private fun stream(c: HelperClient, size: String, kind: String, count: Int, startLate: Long = 0) {
        val sent = load(kind); val p = capture(size, count); var on = true
        val feeder = thread { until("wish") { LabTest.asked }; Thread.sleep(startLate); var i = 0; while (on) { c.send(DeviceKind.WEBCAM, sent[i++ % sent.size]); Thread.sleep(33) } }
        val t = System.nanoTime()
        try { expect(p.waitFor(25, TimeUnit.SECONDS)) { "no pictures: ${stats()}" } } finally { on = false; p.destroyForcibly(); feeder.join() }
        println("    %.1f a second".format(count * 1e9 / (System.nanoTime() - t)))
        expect(p.exitValue() == 0) { rd("/tmp/v4l2.txt") }
        judge(sent, count)
    }
    private fun stats() = File("/sys/kernel/debug/usb/uvcvideo").listFiles().orEmpty().joinToString { rd("$it/stats").replace("\n", " ") }
    private fun next(what: String) { val got = LabTest.wanted.poll(10, TimeUnit.SECONDS); expect(got == what) { "wanted $what, got $got" } }
    private fun home(before: String) { until("back") { if (udc("g1") == PORT && clean()) true else null }; expect(LabTest.picture("g1") == before) { "g1 changed" }
        expect(phoneNodes().isEmpty()) { "node left: ${phoneNodes()}" }
        expect(File("/proc").listFiles()!!.none { rd("$it/comm") == "libplugcam.so" }) { "camera program left" } }

    /** Slow, because the machine has no real USB. So there are two halves that can run side by side. */
    fun run(part: String) {
        c = LabTest.start()
        if (part != "cameratwo") pictures()
        if (part != "cameraone") trouble()
        check("kernel log is clean") {
            val bad = sh("dmesg").lines().filter { Regex("BUG|Oops|WARNING|use-after-free|Call Trace|hung").containsMatchIn(it) }
            expect(bad.isEmpty()) { bad }
        }
    }

    private lateinit var c: HelperClient
    private const val hd = "1280x720"
    private const val full = "1920x1080"

    private fun pictures() {
        check("the camera is plugged in and the computer finds it") {
            expect(c.scan().probes["uvc"] == ProbeResult.PRESENT) { "scan" }
            c.plug(PlugRequest(setOf(DeviceKind.WEBCAM))); attach()
            val out = sh("v4l2-ctl", "-d", "/dev/${camera()}", "--list-formats-ext")
            println("    " + Regex("\\d+x\\d+|[\\d.]+ fps").findAll(out).joinToString { it.value })
            for (s in Webcam.SIZES) expect("${s.width}x${s.height}" in out) { out }
            expect("MJPG" in out && "30.000 fps" in out) { out }
        }
        check("720p pictures arrive") { stream(c, hd, "a", 30); next("1280 720 30"); next("") }
        check("1080p pictures arrive") { stream(c, full, "b", 20); next("1920 1080 30"); next("") }
        check("a camera that starts late") { stream(c, hd, "a", 10, startLate = 2000); next("1280 720 30"); next("") }
        check("one picture is enough to keep a program going") {
            val p = capture(hd, 5); next("1280 720 30"); val one = load("a").take(1); c.send(DeviceKind.WEBCAM, one[0])
            expect(p.waitFor(20, TimeUnit.SECONDS)) { stats() }; judge(one, 5); next("")
        }
        check("ten starts and stops") { repeat(10) { stream(c, if (it % 2 == 0) hd else full, if (it % 2 == 0) "a" else "b", 3) }; LabTest.wanted.clear() }
        check("the program is killed: the camera comes back") {
            File("/proc").listFiles()!!.first { rd("$it/comm") == "libplugcam.so" }.let { sh("kill", "-9", it.name) }
            until("camera gone") { if (cameras().isEmpty()) true else null }; attach(); camera(); stream(c, hd, "a", 5); LabTest.wanted.clear()
        }
        c.unplug()
    }

    private fun trouble() {
        val before = LabTest.picture("g1")
        c.plug(PlugRequest(setOf(DeviceKind.WEBCAM))); attach(); camera()
        check("unplugged while a program is watching") {
            val p = capture(hd, 1000); next("1280 720 30"); c.send(DeviceKind.WEBCAM, load("a")[0]); Thread.sleep(500)
            c.unplug(); home(before); p.destroyForcibly(); p.waitFor(); LabTest.wanted.clear()
        }
        check("camera, keyboard and serial port at once") {
            c.plug(PlugRequest(setOf(DeviceKind.WEBCAM, DeviceKind.KEYBOARD, DeviceKind.SERIAL))); attach(); println("    streaming ${rd("$config/plugas/functions/uvc.camera/streaming/bInterfaceNumber")}, " + sh("pgrep", "-af", "plugcam")); camera()
            LabTest.ready(); val ev = LabTest.Events(LabTest.input("PlugAs PlugAs Keyboard+Serial+Camera"))
            thread { repeat(40) { KeyboardReport.sequence(listOf(KeyStroke(4))).forEach { c.send(DeviceKind.KEYBOARD, it) }; Thread.sleep(25) } }
            stream(c, hd, "a", 20)
            repeat(40) { expect(ev.next(1).let { it.second == 30 && it.third == 1 }) { ev.seen }; expect(ev.next(1).third == 0) { ev.seen } }
            ev.close(); LabTest.wanted.clear()
        }
        check("the helper is killed while a program is watching: the watchdog gives the port back") {
            val p = capture(hd, 1000); next("1280 720 30"); c.send(DeviceKind.WEBCAM, load("a")[0]); Thread.sleep(500)
            LabTest.process.destroyForcibly(); home(before); p.destroyForcibly(); p.waitFor(); LabTest.wanted.clear()
        }
        check("the computer lets go while watching, and comes back") {
            c = LabTest.start(); c.plug(PlugRequest(setOf(DeviceKind.WEBCAM))); attach()
            val p = capture(hd, 1000); next("1280 720 30"); c.send(DeviceKind.WEBCAM, load("a")[0]); Thread.sleep(500)
            for (port in 0 until 8) runCatching { File("/sys/devices/platform/vhci_hcd.0/detach").writeText("$port") }
            next(""); p.destroyForcibly(); p.waitFor(); until("camera gone") { if (cameras().isEmpty()) true else null }
            // The phone's end leaves the bus for a moment and comes back.
            Thread.sleep(2000); attach(); camera(); stream(c, hd, "a", 5); c.unplug(); home(before); c.close()
        }
        check("the program never works: said once, and the port comes back") {
            // One that is there and does nothing, as when a phone does not let it run
            val folder = File("/tmp/broken").apply { mkdirs() }
            File("/bin/false").copyTo(File(folder, "libplugcam.so"), true).setExecutable(true)
            LabTest.ends.clear(); c = LabTest.start(programs = folder.path); c.plug(PlugRequest(setOf(DeviceKind.WEBCAM)))
            val why = LabTest.ends.poll(20, java.util.concurrent.TimeUnit.SECONDS)
            expect(why?.code == PlugError.CAMERA_ENDED) { why }
            home(before); Thread.sleep(1000); expect(LabTest.ends.isEmpty()) { LabTest.ends }
            c.close()
        }
    }
}
