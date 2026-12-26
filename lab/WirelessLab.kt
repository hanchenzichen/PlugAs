// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.lab.LabTest.expect
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * What a Linux computer makes of the reports that go over Bluetooth. The radio itself is left out:
 * they are handed to the kernel where the Bluetooth program of a computer hands them over (uhid).
 */
object WirelessLab {
    private const val DESTROY = 1
    private const val OUTPUT = 6
    private const val GET_REPORT = 9
    private const val GET_REPORT_REPLY = 10
    private const val CREATE2 = 11
    private const val INPUT2 = 12
    private const val BLUETOOTH = 5
    private const val EVENT = 4380

    /** Not a FileChannel: there a waiting read keeps every write out. */
    private val file = RandomAccessFile("/dev/uhid", "rw")
    private val told = LinkedBlockingQueue<Long>()

    private fun event(type: Int) = ByteBuffer.allocate(EVENT).order(ByteOrder.LITTLE_ENDIAN).putInt(type)
    private fun write(b: ByteBuffer) = file.write(b.array())

    private fun open() {
        val b = event(CREATE2)
        b.position(4); b.put("PlugAs".toByteArray())
        b.position(4 + 256); b.putShort(WirelessHid.DESCRIPTOR.size.toShort()).putShort(BLUETOOTH.toShort()).putInt(0x1209).putInt(1).putInt(1).putInt(0).put(WirelessHid.DESCRIPTOR)
        write(b)
        thread(isDaemon = true) {
            val e = ByteBuffer.allocate(EVENT).order(ByteOrder.LITTLE_ENDIAN)
            while (true) {
                e.clear(); if (file.read(e.array()) <= 0) break
                when (e.int) {
                    // The number of the report, then the lights.
                    OUTPUT -> if (e.get() == WirelessHid.KEYBOARD_ID.toByte()) told.add(System.nanoTime())
                    GET_REPORT -> {
                        val id = e.int; val number = e.get().toInt(); val feature = e.get().toInt() == 0
                        val a = if (feature) null else WirelessHid.answer(number)
                        val r = event(GET_REPORT_REPLY).putInt(id).putShort(if (a == null) 5 else 0).putShort(((a?.size ?: -1) + 1).toShort())
                        if (a != null) r.put(number.toByte()).put(a)
                        write(r)
                    }
                }
            }
        }
    }

    private fun send(r: NumberedReport) = write(event(INPUT2).putShort((r.data.size + 1).toShort()).put(r.id.toByte()).put(r.data))
    private fun send(kind: DeviceKind, data: ByteArray) = send(WirelessHid.report(kind, data)!!)

    fun run() {
        val check = LabTest::check
        check("Bluetooth: one device becomes keyboard, mouse, media keys and gamepad") {
            open(); Thread.sleep(2000)
            val found = LabTest.rd("/proc/bus/input/devices").split("\n\n").filter { "Bus=0005" in it }
            // Linux keeps media keys together with the keyboard.
            println("    " + found.joinToString("\n    ") { d -> d.lines().first { "Name" in it } + " " + d.lines().first { "Handlers" in it } })
            expect(found.size == 3) { found.size }
        }
        check("Bluetooth: typed text arrives, joined up or not") {
            val ev = LabTest.Events(LabTest.input("PlugAs Keyboard")); Thread.sleep(300)
            val box = Outbox()
            for (k in KeyboardReport.sequence(Layouts.US.layout.type("aab\n").strokes)) box.add(WirelessHid.report(DeviceKind.KEYBOARD, k)!!)
            while (box.size > 0) { send(box.take(1)!!); Thread.sleep(25) }
            val got = ArrayList<Int>(); while (got.size < 4) { val (_, code, v) = ev.next(1); if (v == 1) got.add(code) }
            expect(got == listOf(30, 30, 48, 28)) { got }; ev.close()
        }
        check("Bluetooth: the lights come back, so that the delay can be measured") {
            Thread.sleep(300); told.clear()
            val d = DelayTest.run(20, told) { send(DeviceKind.KEYBOARD, it) }
            println("    half within ${d.within(50)} µs, most within ${d.within(95)} µs"); expect(d.micros.size == 20) { d }
        }
        check("Bluetooth: joined mouse movements add up, and clicks stay") {
            val ev = LabTest.Events(LabTest.input("PlugAs Mouse")); Thread.sleep(300)
            val box = Outbox()
            repeat(50) { box.add(WirelessHid.report(DeviceKind.MOUSE, MouseReport.of(0, 6, -1))!!) }
            for (b in listOf(1, 0)) box.add(WirelessHid.report(DeviceKind.MOUSE, MouseReport.of(b))!!)
            expect(box.size < 10) { box.size }
            while (box.size > 0) { send(box.take(1)!!); Thread.sleep(20) }
            var x = 0; var y = 0; val clicks = ArrayList<Int>()
            while (clicks.size < 2) { val (type, code, v) = ev.q.poll(10, TimeUnit.SECONDS)!!; if (type == 2 && code == 0) x += v; if (type == 2 && code == 1) y += v; if (type == 1 && code == 0x110) clicks.add(v) }
            expect(x == 300 && y == -50 && clicks == listOf(1, 0)) { "$x $y $clicks" }; ev.close()
        }
        check("Bluetooth: media keys and gamepad") {
            val media = LabTest.Events(LabTest.input("PlugAs Keyboard")); Thread.sleep(300)
            send(DeviceKind.MOUSE, ConsumerKey.report(ConsumerKey.VOLUME_UP)); send(DeviceKind.MOUSE, ConsumerKey.RELEASE)
            expect(media.next(1).let { it.second == 115 && it.third == 1 }) { "volume" }; media.close()
            val js = LabTest.rd("/proc/bus/input/devices").split("\n\n").first { "js" in it && "Bus=0005" in it }
            val ev = LabTest.Events(File("/dev/input/" + Regex("event\\d+").find(js)!!.value)); Thread.sleep(300)
            send(DeviceKind.GAMEPAD, GamepadState(buttons = 1, hat = 3, x = 127).report())
            val seen = HashMap<Int, Int>(); while (seen.size < 2) ev.next(3).let { seen[it.second] = it.third }
            expect(seen[0] == 127 && seen[16] == 1) { seen }; send(DeviceKind.GAMEPAD, GamepadState().report()); ev.close()
        }
        if (KeyLab.tool("python3", "-I", "-c", "import sdl2").first == 0) check("Bluetooth: a game finds each button and stick under its own name") { InputLab.game { send(DeviceKind.GAMEPAD, it) } }
        check("Bluetooth: everything is let go at the end") {
            val ev = LabTest.Events(LabTest.input("PlugAs Keyboard")); Thread.sleep(300)
            send(DeviceKind.KEYBOARD, KeyboardReport.press(Mod.SHIFT, 4)); expect(ev.next(1).third == 1) { "press" }
            for (r in WirelessHid.released(WirelessHid.kinds)) send(r)
            var up = 0; while (up < 2) if (ev.next(1).third == 0) up++
            ev.close()
            // Gone before the cable is tested, so that nothing there is mistaken for it.
            write(event(DESTROY))
            expect(LabTest.until<Boolean>("Bluetooth device gone") { if ("Bus=0005" !in LabTest.rd("/proc/bus/input/devices")) true else null }) { "" }
        }
    }
}
