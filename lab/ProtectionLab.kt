// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.clean
import app.plugas.lab.LabTest.config
import app.plugas.lab.LabTest.ends
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.last
import app.plugas.lab.LabTest.media
import app.plugas.lab.LabTest.picture
import app.plugas.lab.LabTest.process
import app.plugas.lab.LabTest.rd
import app.plugas.lab.LabTest.ready
import app.plugas.lab.LabTest.sh
import app.plugas.lab.LabTest.start
import app.plugas.lab.LabTest.trials
import app.plugas.lab.LabTest.udc
import app.plugas.lab.LabTest.until
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Breaks one thing after another on purpose. What each check stands for is in docs/PROTECTION.md. */
object ProtectionLab {
    /** Puts words into the mouth of a file of the kernel, for everyone in this machine. */
    private fun pretend(file: String, text: String) {
        val fake = File("/tmp/pretend" + file.replace('/', '-')).apply { writeText(text) }
        sh("mount", "--bind", fake.path, file)
    }
    /** Somebody may be reading it just now. */
    private fun theTruth(file: String) { until("truth about $file") { runCatching { sh("umount", file) }.getOrNull() } }

    fun run(before: String) {
        lateinit var c: HelperClient
        lateinit var image: File
        check("helper and watchdog are both killed: the next helper gives the port back") {
            c = start(); c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD))); ready()
            // Nothing of ours is left to notice, as when Android ends everything at once.
            sh("pkill", "-9", "-f", "plugas-watchdog"); process.destroyForcibly(); process.waitFor(); Thread.sleep(1000)
            expect(udc("g1") == "" && !clean()) { "somebody else did it" }
            c = start(); c.recover(); expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }; c.close()
        }
        check("started again while the last helper still tidies up: the new one waits") {
            val first = start(); val old = process; first.plug(PlugRequest(setOf(DeviceKind.KEYBOARD, DeviceKind.MIDI))); ready()
            // Its end of the pipe closes a little later than the new one starts.
            thread { Thread.sleep(3000); first.close() }
            c = start(); expect(!old.isAlive) { "both at work" }
            expect(udc("g1") == "dummy_udc.0" && clean()) { "not restored" }
        }
        check("something else takes the port away: PlugAs notices and tidies up") {
            image = File(c.createImage("protection", 64L shl 20).path)
            ends.clear(); c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD, DeviceKind.DISK), DiskImage(image.path, false))); ready()
            File(config, "plugas/UDC").writeText("\n"); File(config, "g1/UDC").writeText("dummy_udc.0\n")
            expect(ends.poll(10, TimeUnit.SECONDS)?.code == PlugError.TAKEN_OVER) { "not noticed" }
            expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }
        }
        check("the phone's USB can't come back at first: it is said once and tried again until it works") {
            val file = File(config, "g1/UDC").path; ends.clear(); c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD))); ready()
            pretend(file, ""); sh("mount", "-o", "remount,ro,bind", file)
            try { c.unplug(); expect(false) { "nothing went wrong" } } catch (e: PlugException) { expect(e.code == PlugError.RESTORE_INCOMPLETE) { e } }
            expect(ends.poll(12, TimeUnit.SECONDS) == null) { "said more than once" }; theTruth(file)
            expect(ends.poll(25, TimeUnit.SECONDS)?.code == PlugError.RESTORED_LATE) { "gave up" }
            expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }
        }
        check("the cable stays out: the phone gets its USB back after a while") {
            c.close(); process.waitFor(); c = start(away = 4); ends.clear()
            c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD))); ready()
            // This virtual controller never says that the cable is out, as a phone's does. So the test says it.
            fun cable(out: Boolean) = if (out) pretend("/sys/class/udc/dummy_udc.0/state", "not attached\n") else theTruth("/sys/class/udc/dummy_udc.0/state")
            // Out and in again soon is nothing special.
            cable(out = true); until("out, now $last") { if (last == "not attached") true else null }; Thread.sleep(1500)
            cable(out = false); ready(); expect(ends.poll(4, TimeUnit.SECONDS) == null) { "too soon" }
            cable(out = true); val why = ends.poll(12, TimeUnit.SECONDS); cable(out = false); expect(why?.code == PlugError.LEFT_ALONE) { "still waiting, $last" }
            expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }
            c.close(); process.waitFor(); c = start()
        }
        check("the phone sleeps during a trial: it ends right after waking up") {
            c.plug(PlugRequest(setOf(DeviceKind.MOUSE), trialSeconds = 30)); ready(); trials.clear()
            // The machine can't really sleep. After waking, a phone's clock is far ahead of Java's, so the test moves it.
            pretend("/proc/uptime", "%.2f 0.00\n".format(rd("/proc/uptime").substringBefore(' ').toDouble() + 60))
            val end = trials.poll(3, TimeUnit.SECONDS); theTruth("/proc/uptime"); expect(end == "restored") { "the clock stood still" }
            expect(udc("g1") == "dummy_udc.0" && clean()) { "not restored" }
        }
        check("the computer is still writing when the app goes away: the drive waits for it") {
            c.plug(PlugRequest(setOf(DeviceKind.DISK), DiskImage(image.path, true))); ready()
            val disk = until("disk") { File("/sys/block").listFiles()!!.firstOrNull { "dummy_hcd" in it.canonicalPath && File(it, "size").readText().trim().toLong() > 0 } }
            val end = File(disk, "size").readText().trim().toLong() * 512 - 65536; var on = true; var wrote = 0L; val block = ByteArray(65536) { 0x5a }
            val t = thread { RandomAccessFile("/dev/${disk.name}", "rwd").use { f -> var at = 8L shl 20; while (on) { f.seek(at); f.write(block); wrote = System.currentTimeMillis(); at += block.size; if (at > end) at = 8L shl 20 } } }
            Thread.sleep(1500); c.close(); Thread.sleep(3000); expect(udc("plugas") == "dummy_udc.0") { "pulled while the computer was writing" }
            on = false; t.join(); val quiet = wrote; until("restored") { if (udc("g1") == "dummy_udc.0" && clean()) true else null }
            println("    unplugged ${System.currentTimeMillis() - quiet} ms after the last write"); process.waitFor(); c = start()
        }
        check("an image that could grow until the phone is full is refused") {
            val thin = File(media, "thin.img"); RandomAccessFile(thin, "rw").use { it.setLength(thin.usableSpace + (1L shl 30)) }
            try { c.plug(PlugRequest(setOf(DeviceKind.DISK), DiskImage(thin.path, true))); expect(false) { "was accepted" } } catch (e: PlugException) { println("    ${e.message}"); expect(e.code == PlugError.NO_SPACE) { e } }
            // Read only it can do no harm.
            c.plug(PlugRequest(setOf(DeviceKind.DISK), DiskImage(thin.path, false))); c.unplug(); thin.delete(); expect(udc("g1") == "dummy_udc.0" && clean()) { "not restored" }
            c.close(); process.waitFor()
        }
    }
}
