// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.rd
import app.plugas.lab.LabTest.sh
import app.plugas.lab.LabTest.udc
import app.plugas.lab.LabTest.until
import java.io.File

/**
 * A phone whose kernel holds only one gadget, see [Room]. The kernel has the same flaw, through
 * one-gadget.patch: a second gadget is refused, and the next cable makes the phone restart.
 */
object RoomLab {
    private fun refusals() = sh("dmesg").lines().count { "duplicate filename" in it }

    /** The cable is pulled and put back, with the phone's own gadget. */
    private fun cable() {
        File(LabTest.config, "g1/UDC").writeText("\n"); Thread.sleep(500)
        File(LabTest.config, "g1/UDC").writeText("dummy_udc.0\n")
        until("phone connected") { if (rd("/sys/class/udc/dummy_udc.0/state") == "configured") true else null }; Thread.sleep(1000)
    }
    private fun code(block: () -> Unit) = (runCatching(block).exceptionOrNull() as? PlugException)?.code

    fun run(before: String) {
        val mouse = PlugRequest(setOf(DeviceKind.MOUSE))
        // As such a phone looks: Android's class is there. What the kernel lists is of no help, or may not be read at all.
        val phone = File("/tmp/class").apply { File(this, "udc").mkdirs(); File(this, "android_usb").mkdirs() }.path
        val flawed = File("/tmp/symbols").apply { writeText("0000000000000000 t android_work\n0000000000000000 d gadget_subsys.llvm.7\n") }.path
        val counting = File("/tmp/counting").apply { writeText("0000000000000000 t android_work\n0000000000000000 b gadget_index$1f2e\n") }.path
        check("no proof of room: nothing is tried, even if the user agrees, and no cable does harm") {
            for (symbols in listOf(flawed, "/tmp/missing")) {
                val c = LabTest.start(symbols = symbols, classes = phone)
                for (agreed in listOf(false, true, true)) {
                    val r = c.scan(agreed); expect(r.room == Room.SINGLE && !r.restartFirst && r.probes.isEmpty()) { r }
                    expect(Compatibility.verdict(DeviceKind.MOUSE, r) == Verdict(Support.NO, Reason.USB_ONE_ONLY)) { r }
                }
                expect(code { c.plug(mouse) } == PlugError.USB_CLOSED) { "plug" }; expect(code { c.recover() } == PlugError.USB_CLOSED) { "recover" }
                c.check(DeviceKind.MOUSE).let { expect(!it.passed) { it } }
                c.close(); LabTest.process.waitFor()
                expect(refusals() == 0 && !File(LabTest.config, "plugas").exists() && LabTest.picture("g1") == before && udc("g1") == "dummy_udc.0") { "touched" }
                cable(); for (n in listOf("room", "controller")) File(LabTest.state, n).delete()
            }
        }
        check("proof of room: still nothing is tried before the user agrees") {
            for ((symbols, classes) in listOf(counting to phone, flawed to "/sys/class")) {
                val c = LabTest.start(symbols = symbols, classes = classes); repeat(2) { val r = c.scan(); expect(r.room == Room.UNTRIED && r.probes.isEmpty()) { r } }
                expect(code { c.plug(mouse) } == PlugError.USB_CLOSED) { "plug" }
                expect(refusals() == 0) { "tried" }; cable(); c.close(); LabTest.process.waitFor()
            }
        }
        check("a kernel that is worse than its proof: refused once, said at once, noted, and never tried again") {
            var c = LabTest.start(); val r = c.scan(agreed = true); println("    ${r.facts}\n    ${r.probeErrors}")
            expect(r.room == Room.REFUSED && r.restartFirst) { r }; expect("Out of memory" in r.probeErrors["gadget"].orEmpty() || "memory" in r.probeErrors["gadget"].orEmpty()) { r.probeErrors }
            expect(refusals() == 1) { refusals() }
            c.close(); LabTest.process.waitFor(); c = LabTest.start()
            for (agreed in listOf(false, true)) c.scan(agreed).let { expect(it.room == Room.REFUSED && it.restartFirst) { it } }
            expect(code { c.plug(mouse) } == PlugError.USB_CLOSED) { "plug" }; expect(code { c.recover() } == PlugError.USB_CLOSED) { "recover" }
            expect(refusals() == 1) { "tried again" }; expect(LabTest.picture("g1") == before && udc("g1") == "dummy_udc.0") { "g1 changed" }
            c.close(); LabTest.process.waitFor()
        }
        LabTest.end()
        println("LAB: now the cable, and this phone has to restart"); System.out.flush(); Thread.sleep(300)
        runCatching { cable() }
        Thread.sleep(3000); println("LAB: it did not restart")
    }
}
