// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phones that restart when somebody adds a USB device to them, see [Room]. */
class RoomTest {
    private val dir: File = Files.createTempDirectory("plugas").toFile()

    private fun symbols(vararg names: String) = File(dir, "symbols").apply { writeText(names.joinToString("\n") { "0000000000000000 t $it" } + "\n") }

    @Test fun onlyProofOpensTheWay() {
        val phone = File(dir, "class").apply { File(this, "udc").mkdirs(); File(this, "android_usb").mkdirs() }
        val plain = File(dir, "plain").apply { File(this, "udc").mkdirs() }
        val missing = File(dir, "missing")
        fun proof(classes: File, release: String, symbols: File) = Kernel.roomForSecond(classes, release, symbols)
        // The phone that restarted, and whatever else can't be told
        for (list in listOf(missing, symbols("android_work", "gadget_subsys"), symbols("schedule"), symbols("my_gadget_index", "gadget_index_x"), File(dir, "odd").apply { writeText("\n \nx\n0 t\n") })) {
            assertEquals("", proof(phone, "4.19.191-g10f0e8e5985e", list))
        }
        for (r in listOf("", "5.4.210-qgki-g1234", "5.10.0-android11-9", "4.19.157-perf")) assertEquals(r, "", proof(phone, r, missing))
        // A folder that can't be listed proves nothing, and neither does one without any USB controller.
        assertEquals("", proof(missing, "6.1", missing)); assertEquals("", proof(dir.resolve("empty").apply { mkdirs() }, "6.1", missing))
        for (n in listOf("gadget_index", "gadget_index.llvm.123", "gadget_index$8a1b")) assertEquals("gadget_index", proof(phone, "4.19.1", symbols("android_work", n)))
        assertEquals("no android_usb", proof(plain, "4.4.1", missing))
        for (r in listOf("5.10.43-android12-9-00005", "5.15.123-android13-8-o-g12", "6.6.30-android15-8-g1")) assertTrue(r, proof(phone, r, missing).startsWith("common kernel android"))
    }

    @Test fun aWantedRestartIsNoCrash() {
        for (r in listOf("reboot,userrequested", "shutdown,battery", "shutdown,userrequested", "reboot,ota_update", "recovery")) assertFalse(r, Kernel.restartedByItself(r))
        for (r in listOf("", "reboot", "kernel_panic", "kernel_panic,oops", "watchdog", "reboot,longkey", "cold")) assertTrue(r, Kernel.restartedByItself(r))
    }

    private fun stamp(ago: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(Date(System.currentTimeMillis() - ago))

    @Test fun usbIsOffAfterARestartThatNobodyWanted() {
        fun after(reason: String, minutes: Long): String {
            dir.listFiles()!!.forEach { it.delete() }
            Journal(dir) { "boot-1" }.run { touch("plugged as MOUSE"); absorbCrash(reason); assertEquals("", restart()) }
            return Journal(dir) { "boot-2" }.run {
                absorbCrash(reason, System.currentTimeMillis() + minutes * 60_000)
                // Said once: starting the app again changes nothing, and neither does the next restart.
                absorbCrash("", System.currentTimeMillis()); assertEquals(1, touches().size); restart()
            }
        }
        assertTrue("plugged as MOUSE" in after("kernel_panic", 1))
        assertEquals("", after("reboot,userrequested", 1))
        assertEquals("", after("kernel_panic", 60))
        // Still plugged in at that moment: hours don't matter
        dir.listFiles()!!.forEach { it.delete() }
        Journal(dir) { "boot-1" }.beginSession("MOUSE")
        val next = Journal(dir) { "boot-2" }; next.absorbCrash("watchdog", System.currentTimeMillis() + 5 * 3_600_000)
        assertTrue(next.restart().isNotEmpty()); assertEquals("MOUSE", next.lastFailure())
        next.trustAgain(); assertEquals("", next.restart()); assertEquals("", next.lastFailure())
        assertTrue(stamp(0).length == 19)
    }

    @Test fun whatWasFoundOutIsKeptForThisKernel() {
        val j = Journal(dir) { "boot-1" }
        assertFalse(j.isOpen("k1") || j.isRefused("k1") || j.isPoisoned())
        j.open("k1"); assertTrue(j.isOpen("k1")); assertFalse(j.isOpen("k2")); assertFalse(j.isPoisoned())
        j.refuse("k1"); assertTrue(j.isRefused("k1") && j.isPoisoned() && !j.isOpen("k1"))
        // After a restart a cable is safe, and it still isn't tried again
        Journal(dir) { "boot-2" }.run { assertTrue(isRefused("k1")); assertFalse(isPoisoned()) }
    }

    @Test fun anEarlierVersionMayHaveTriedAlready() {
        // 0.5.0 noted the controller at every check, and every check tried.
        Journal(dir) { "boot-1" }.rememberController("usb0")
        Journal(dir) { "boot-1" }.run { noteOld(); assertTrue(isPoisoned()) }
        Journal(dir) { "boot-2" }.run { noteOld(); assertFalse(isPoisoned()) }
        dir.listFiles()!!.forEach { it.delete() }
        Journal(dir) { "boot-1" }.run { noteOld(); assertFalse(isPoisoned()); rememberController("usb0"); noteOld(); assertFalse(isPoisoned()) }
    }

    @Test fun verdictsFollowTheRoom() {
        val r = ScanReport("4.19", "enforcing", true, listOf(ControllerInfo("usb0", "configured", "")), emptyList(), emptyMap(), emptyMap(), 0, "", room = Room.SINGLE, restartFirst = true, lastWords = "x\ny")
        assertEquals(r, Wire.decodeScan(Wire.encode(r)))
        for ((room, why) in mapOf(Room.SINGLE to Reason.USB_ONE_ONLY, Room.REFUSED to Reason.USB_ONE_ONLY, Room.UNTRIED to Reason.USB_UNTRIED, Room.RESTARTED to Reason.USB_RESTARTED)) {
            for (k in DeviceKind.pluggable) assertEquals("$k", Verdict(Support.NO, why), Compatibility.verdict(k, r.copy(room = room)))
            assertTrue(Compatibility.check(setOf(DeviceKind.MOUSE), r.copy(room = room)).blocked)
            // Android's own part doesn't need a place of ours
            assertEquals(Support.YES, Compatibility.verdict(DeviceKind.NETWORK, r.copy(room = room)).support)
        }
    }

    @Test fun lastWordsTellWhyAndNothingPrivate() {
        val log = (1..200).map { "[   10.0] line $it" } + listOf(
            "[   66.2] Command line: androidboot.serialno=SECRET123", "[   66.3] sysfs: cannot create duplicate filename '/class/android_usb/android0'",
            "[   66.35] BUG: kernel NULL pointer dereference, address: 000000000000000f", "[   66.36] usb 1-1: SerialNumber: SECRET123", "[   66.36] Workqueue: events android_work",
            "[   66.37] Kernel panic - not syncing: Fatal exception",
        ) + (1..200).map { "after $it" }
        val words = Kernel.lastWords(log.joinToString("\n"))
        assertTrue(words, "duplicate filename" in words && "android_work" in words && "Fatal exception" in words)
        assertFalse(words, "SECRET123" in words); assertTrue(words.lines().size <= 45); assertFalse("line 100" in words)
        assertEquals("", Kernel.lastWords("all is well\n")); assertEquals("", Kernel.keptWords(listOf(File(dir, "missing"))))
        val store = File(dir, "pstore").apply { mkdirs() }; File(store, "pmsg-ramoops-0").writeText("BUG: somebody's app"); assertEquals("", Kernel.keptWords(listOf(store)))
        File(store, "console-ramoops-0").writeText(log.joinToString("\n")); assertTrue("Fatal exception" in Kernel.keptWords(listOf(store)))
    }
}
