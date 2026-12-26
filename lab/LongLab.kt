// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.lab.LabTest.Events
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.clean
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.input
import app.plugas.lab.LabTest.picture
import app.plugas.lab.LabTest.rd
import app.plugas.lab.LabTest.ready
import app.plugas.lab.LabTest.sh
import app.plugas.lab.LabTest.udc
import app.plugas.lab.LabTest.until
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

/** What only shows after a long time: a key that sticks once in thousands, a drive that breaks at the hundredth eject. */
object LongLab {
    private const val KEYS = 10_000
    private const val ROUNDS = 100

    private fun keys(c: HelperClient) {
        c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE))); ready()
        val name = until("the keyboard") { rd("/proc/bus/input/devices").split("\n\n").firstOrNull { "PlugAs" in it && "kbd" in it && "Consumer" !in it }?.let { Regex("Name=\"([^\"]+)\"").find(it)!!.groupValues[1] } }
        val ev = Events(input(name))
        Thread.sleep(300)
        // Letters, some with Shift, in an order that nobody chose; each is told from the last by its place in the line.
        val rows = "qwertyuiop".mapIndexed { i, l -> l to 16 + i } + "asdfghjkl".mapIndexed { i, l -> l to 30 + i } + "zxcvbnm".mapIndexed { i, l -> l to 44 + i }
        val dice = Random(7); val sent = List(KEYS) { rows[dice.nextInt(rows.size)] to (dice.nextInt(5) == 0) }
        val far = AtomicInteger(); val wrong = LinkedBlockingQueue<String>()
        val reader = thread {
            try {
                var shift = false
                for ((n, want) in sent.withIndex()) {
                    var (_, code, v) = ev.next(1)
                    while (code == 42) { shift = v == 1; val e = ev.next(1); code = e.second; v = e.third }
                    if (code != want.first.second || v != 1 || shift != want.second) { wrong.add("key $n: wanted ${want.first.first} shift ${want.second}, got $code $v shift $shift"); break }
                    // Both go up in one report, and Shift is told first.
                    var up = ev.next(1); while (up.second == 42) { shift = up.third == 1; up = ev.next(1) }
                    if (up.second != code || up.third != 0) { wrong.add("key $n: $code stays down, then ${up.second}"); break }
                    far.incrementAndGet(); ev.seen.clear()
                }
            } catch (e: Throwable) { wrong.add("after ${far.get()}: ${e.message?.take(200)}") }
        }
        val began = System.nanoTime()
        for ((n, k) in sent.withIndex()) {
            c.send(DeviceKind.KEYBOARD, KeyboardReport.press(if (k.second) 2 else 0, Key.letter(k.first.first))); c.send(DeviceKind.KEYBOARD, KeyboardReport.RELEASE)
            // Quicker than anybody types, but never so far ahead that the computer's own buffer runs over.
            while (n - far.get() > 3 && wrong.isEmpty() && reader.isAlive) Thread.sleep(1)
            if (wrong.isNotEmpty()) break
        }
        reader.join(20000); ev.close()
        println("    ${far.get()} keys, %.0f a second".format(far.get() * 1e9 / (System.nanoTime() - began)))
        expect(wrong.isEmpty() && far.get() == KEYS) { wrong.firstOrNull() ?: "only ${far.get()}" }
        c.unplug()
    }

    private fun drive(c: HelperClient) {
        val image = c.createImage("long", 64L shl 20); val sums = LinkedHashMap<String, String>(); val dice = Random(11)
        fun sum(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
        File("/tmp/long").mkdirs()
        repeat(ROUNDS) { n ->
            c.plug(PlugRequest(setOf(DeviceKind.DISK), DiskImage(image.path, true))); ready()
            val part = until("partition") { File("/dev").listFiles()!!.firstOrNull { it.name.matches(Regex("sd[a-z]1")) } }
            val check = sh("/usr/sbin/fsck.vfat", "-n", part.path); expect("differences" !in check && "Dirty" !in check) { "round $n: $check" }
            sh("mount", "-t", "vfat", part.path, "/tmp/long")
            // The computer has forgotten everything since the last time, so this comes from the phone.
            for ((name, want) in sums) expect(sum(File("/tmp/long/$name").readBytes()) == want) { "round $n: $name is damaged" }
            val name = "f${n % 8}.bin"; val data = dice.nextBytes(dice.nextInt(1, 2 shl 20))
            File("/tmp/long/$name").writeBytes(data); sums[name] = sum(data)
            sh("umount", "/tmp/long"); File("/sys/block/${part.name.dropLast(1)}/device/delete").writeText("1"); c.unplug()
        }
    }

    private fun midi(c: HelperClient) {
        c.plug(PlugRequest(setOf(DeviceKind.MIDI, DeviceKind.KEYBOARD))); ready()
        val host = until("host midi") { File("/dev/snd").listFiles()!!.filter { it.name.startsWith("midiC") }.firstOrNull { f -> rd("/proc/asound/card${Regex("C(\\d+)").find(f.name)!!.groupValues[1]}/usbid") == "1d6b:0104" } }
        val got = LinkedBlockingQueue<Pair<Int, Long>>(); val ch = FileInputStream(host)
        thread(isDaemon = true) { runCatching { while (true) { val b = ch.read(); if (b < 0) break; got.add(b to System.nanoTime()) } } }
        Thread.sleep(500)
        val late = List(1000) { n ->
            val at = System.nanoTime(); c.send(DeviceKind.MIDI, Midi.noteOn(21 + n % 88))
            val note = List(3) { got.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("note $n never came") }
            expect(note[1].first == 21 + n % 88) { "note $n: $note" }; (note[2].second - at) / 1000
        }.sorted()
        println("    1000 notes, half within ${late[500]} µs, 95 % within ${late[950]} µs, the slowest ${late.last()} µs")
        c.unplug(); ch.close()
    }

    fun run(before: String) {
        val c = LabTest.start()
        check("ten thousand keys: each arrives once, in order, and none stays down") { keys(c) }
        check("a thousand notes beside a keyboard: none is lost") { midi(c) }
        check("a hundred times written, ejected and unplugged: not a byte is damaged") { drive(c) }
        check("twenty times plugged and unplugged: the phone's own USB is back each time, unchanged") {
            val sets = listOf(setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE), setOf(DeviceKind.GAMEPAD), setOf(DeviceKind.SERIAL, DeviceKind.MIDI), setOf(DeviceKind.TOUCHSCREEN))
            repeat(20) { n -> c.plug(PlugRequest(sets[n % sets.size])); ready(); c.unplug(); expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "round $n: not restored" } }
        }
        check("what the helper holds does not grow") {
            val pid = LabTest.process.pid(); fun held() = File("/proc/$pid/fd").list()!!.size
            fun threads() = File("/proc/$pid/task").list()!!.size
            fun round() { c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD, DeviceKind.MIDI))); ready(); c.unplug() }
            repeat(3) { round() }; Thread.sleep(3000); val files = held(); val tasks = threads()
            repeat(20) { round() }; Thread.sleep(3000)
            println("    files $files, then ${held()}; threads $tasks, then ${threads()}"); expect(held() <= files + 2 && threads() <= tasks + 2) { "it grows" }
        }
        check("kernel log is clean") { val bad = sh("dmesg").lines().filter { Regex("BUG|Oops|WARNING|use-after-free|Call Trace|hung").containsMatchIn(it) }; expect(bad.isEmpty()) { bad.take(5) }; c.close() }
    }
}
