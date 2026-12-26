// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.clean
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.media
import app.plugas.lab.LabTest.picture
import app.plugas.lab.LabTest.udc
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Before any system runs: another virtual computer, in a machine of its own, starts from the phone. What it
 * shows and the switch for its power come over the network, the phone's USB port goes there with usbredir.
 */
object BootLab {
    private val at = File(System.getProperty("lab.boot"))

    /** One line to the other computer, which calls again after each restart of itself. */
    private class Line(port: Int) {
        private val door = ServerSocket(port)
        private var socket: Socket? = null
        private val said = StringBuilder()
        init { thread(isDaemon = true) { while (true) { val s = door.accept(); synchronized(said) { socket = s; said.setLength(0) }
            thread(isDaemon = true) { runCatching { val b = ByteArray(4096); while (true) { val n = s.getInputStream().read(b); if (n < 0) break; synchronized(said) { said.append(String(b, 0, n, Charsets.ISO_8859_1)) } } }; synchronized(said) { if (socket === s) socket = null } } } } }
        fun say(text: String) { val s = LabTest.until("the other computer is there", 60000) { synchronized(said) { socket } }; s.getOutputStream().run { write(text.toByteArray()); flush() } }
        /** Waits for [words], and forgets everything up to them. */
        fun hear(words: String, seconds: Int = 120): String = try { LabTest.until(words, seconds * 1000L) { synchronized(said) { said.indexOf(words).takeIf { it >= 0 }?.let { i -> said.substring(0, i + words.length).also { said.delete(0, i + words.length) } } } } }
            catch (e: AssertionError) { throw AssertionError("$words never came, but: ${synchronized(said) { said.takeLast(700) }.replace(Regex("\u001b\\[[0-9;?]*[A-Za-z]"), "").lines().filter { it.isNotBlank() }.takeLast(12).joinToString(" | ")}") }
        fun forget() = synchronized(said) { said.setLength(0) }
    }

    private lateinit var c: HelperClient
    private val screen = Line(4001)
    private val power = Line(4002)
    private var cable: Process? = null

    private fun plug(request: PlugRequest) {
        c.plug(request); LabTest.ready(); cable?.destroyForcibly()?.waitFor()
        // Too early, and the program finds nothing to open and ends.
        fun lay() = ProcessBuilder("usbredirect", "-v", "4", "--device", "1d6b:0104", "--as", "0.0.0.0:4000").redirectErrorStream(true).redirectOutput(File("/tmp/cable.txt")).start()
        cable = lay()
        // A computer that is off doesn't notice that a cable was pulled out, not even this one.
        power.say("cont\n")
        try { LabTest.until("the cable to the other computer", 60000) { if (!cable!!.isAlive) cable = lay(); if (listOf("tcp", "tcp6").any { f -> File("/proc/net/$f").readText().lines().any { ":0FA0" in it && " 01 " in it } }) true else null } }
        catch (e: AssertionError) { throw AssertionError("no cable to the other computer: ${LabTest.rd("/tmp/cable.txt").takeLast(1500)} ${File("/proc/net/tcp").readText()}") }
        Thread.sleep(2000)
    }
    private fun unplug() { cable?.destroyForcibly()?.waitFor(); cable = null; c.unplug() }
    private fun reset() { screen.forget(); power.say("system_reset\n"); power.say("cont\n") }
    private fun next() { runCatching { unplug() }; power.say("quit\n"); Thread.sleep(3000) }

    /** At the pace of a person: firmware looks at a keyboard now and then. */
    private fun type(text: String) = KeyboardReport.sequence(Layouts.US.layout.type(text).strokes).forEach { c.send(DeviceKind.KEYBOARD, it); Thread.sleep(120) }

    private fun started(who: String, on: String) {
        screen.hear("$who STARTS on $on", 60)
        screen.hear("/big").let { expect(File(at, "sum").readText().trim() in it) { "what the firmware read is not what is in the image: ${it.takeLast(300)}" } }
        screen.hear("SAY SOMETHING")
    }
    private fun typing() { type("Hello, BIOS_7!\n"); screen.hear("HEARD [Hello, BIOS_7!]", 30); screen.hear("SAY SOMETHING") }
    private fun linux(say: (String) -> Unit) {
        say("linux\n"); screen.hear("LINUX RUNS", 300)
        expect(File(at, "sum").readText().trim() in screen.hear("LINUX DONE", 120)) { "what Linux read is not what is in the image" }
    }

    fun run(before: String) {
        c = LabTest.start()
        val iso = File(media, "Download/phone.iso"); iso.parentFile.mkdirs(); File(at, "phone.iso").copyTo(iso)
        val drive = DiskImage(iso.path, false)
        check("an old computer (BIOS): the keyboard types before a system runs") { try { plug(PlugRequest(setOf(DeviceKind.KEYBOARD))); reset(); started("OWN", "pc"); typing() } finally { next() } }
        check("an old computer starts from the phone as a USB drive, and loads Linux from it") { plug(PlugRequest(setOf(DeviceKind.DISK), drive)); reset(); started("PHONE", "pc"); linux { screen.say(it.replace("\n", "\r")) }; unplug() }
        check("an old computer starts from the phone as a CD drive, and loads Linux from it") { try { plug(PlugRequest(setOf(DeviceKind.CDROM), drive)); reset(); started("PHONE", "pc"); linux { screen.say(it.replace("\n", "\r")) } } finally { next() } }
        check("a new computer (UEFI) starts from the phone as a USB drive, with the phone as its keyboard too") { plug(PlugRequest(setOf(DeviceKind.DISK, DeviceKind.KEYBOARD), drive)); reset(); started("PHONE", "efi"); typing(); linux { type(it) }; unplug() }
        check("a new computer starts from the phone as a CD drive, with the phone as its keyboard too") { try { plug(PlugRequest(setOf(DeviceKind.CDROM, DeviceKind.KEYBOARD), drive)); reset(); started("PHONE", "efi"); typing(); linux { type(it) } } finally { next() } }
        check("the phone's own USB is back, and nothing in it has changed") { expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }; c.close() }
    }
}
