// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.rd
import app.plugas.lab.LabTest.sh
import app.plugas.lab.LabTest.until
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The sound card, both ways, from the app's end of the pipe to a program on the computer. Joined like the camera. */
object SoundLab {
    private val heard = ByteArrayOutputStream()
    @Volatile private var speaker = false
    @Volatile private var microphone = false
    @Volatile private var level = 0
    /** Between two reports the level is known by what we sent since, and by the time. */
    @Volatile private var sent = 0
    @Volatile private var counted = 0L
    private fun waiting() = maxOf(0, level + sent - ((System.nanoTime() - counted) * 44100 / 1_000_000_000).toInt())

    fun hear(data: ByteArray) {
        when (val m = SoundCard.Message.parse(data)) {
            is SoundCard.Message.Sound -> synchronized(heard) { heard.write(m.samples) }
            is SoundCard.Message.Speaker -> speaker = m.on
            is SoundCard.Message.Microphone -> { level = 0; sent = 0; counted = System.nanoTime(); microphone = m.on }
            is SoundCard.Message.Level -> { level = m.samples; sent = 0; counted = System.nanoTime() }
            null -> println("    unknown message")
        }
    }

    /** The computer's sound card. The phone's end hangs below a gadget. */
    private fun cards() = File("/sys/class/sound").listFiles().orEmpty()
        .filter { it.name.matches(Regex("card\\d+")) && "vhci_hcd" in it.canonicalPath && File("/dev/snd/pcmC${it.name.drop(4)}D0p").exists() }
    private fun card(): String { CameraLab.cable(); return until("sound card on the computer") { cards().firstOrNull() }.name.drop(4) }
    private fun phoneCards() = File("/sys/class/sound").listFiles().orEmpty().filter { it.name.startsWith("pcm") && "gadget" in it.canonicalPath }

    private fun start(vararg command: String): Process {
        return ProcessBuilder(*command).redirectErrorStream(true).redirectOutput(File("/tmp/sound-${command[0]}.txt")).start()
    }
    private fun play(file: String) = start("aplay", "-q", "-D", "hw:${card()},0", "-t", "raw", "-f", "S16_LE", "-r", "48000", "-c", "2", file)
    private fun record(file: String, seconds: Int) = start("arecord", "-q", "-D", "hw:${card()},0", "-t", "raw", "-f", "S16_LE", "-r", "44100", "-c", "1", "-d", "$seconds", "--buffer-size=$ROOM", file)

    /** How many samples the recording computer keeps. */
    private const val ROOM = 22050

    /** No two places in it look alike, and no sample is silence. */
    private fun pattern(samples: Int) = ShortArray(samples) { ((it * 40503L ushr 3).toInt() or 1).toShort() }

    private fun speakers(seconds: Double) {
        val sound = pattern((48000 * seconds).toInt() * 2).toBytes(); File("/tmp/play.raw").writeBytes(sound)
        synchronized(heard) { heard.reset() }
        val t = System.nanoTime(); val p = play("/tmp/play.raw")
        until("speaker on") { if (speaker) true else null }
        expect(p.waitFor(40, TimeUnit.SECONDS)) { "aplay hangs" }
        val took = (System.nanoTime() - t) / 1e9
        expect(p.exitValue() == 0) { rd("/tmp/sound-aplay.txt") }
        until("speaker off") { if (!speaker) true else null }
        val got = synchronized(heard) { heard.toByteArray() }
        val from = (0 until got.size - 3 step 4).firstOrNull { got[it] == sound[0] && got[it + 1] == sound[1] && got[it + 2] == sound[2] && got[it + 3] == sound[3] } ?: throw AssertionError("the beginning is missing, ${got.size} bytes")
        val same = (0 until minOf(sound.size, got.size - from)).takeWhile { sound[it] == got[from + it] }.size
        if (same != sound.size) println("    aplay said: " + rd("/tmp/sound-aplay.txt") + ", ${got.size - from} bytes in all, then " + (0 until 200000 step 4).firstOrNull { d -> (0 until 64).all { got.getOrNull(from + same + it) == sound.getOrNull(same + d + it) } }?.let { "$it bytes left out" })
        println("    %d of %d bytes arrived unchanged, %.1f s of sound took %.1f s".format(same, sound.size, seconds, took))
        expect(same == sound.size) { "sound changed after ${same / 192000.0} s" }
    }

    /** Sends [pattern] at the pace of the computer until it stops recording. */
    private fun speak(c: HelperClient, sound: ShortArray, block: Int = 441, seconds: Int = 60) {
        var at = 0; val end = System.currentTimeMillis() + seconds * 1000L
        while (microphone && System.currentTimeMillis() < end) {
            if (waiting() > 3500) { Thread.sleep(2); continue }
            c.send(DeviceKind.SOUND_CARD, sound.copyOfRange(at, at + block).toBytes()); sent += block; at += block
            if (at + block > sound.size) at = 0
        }
    }

    private fun microphone(c: HelperClient, seconds: Int, block: Int = 441) {
        val sound = pattern(441 * 140)
        val p = record("/tmp/record.raw", seconds)
        until("microphone on") { if (microphone) true else null }
        val talk = thread { speak(c, sound, block) }
        expect(p.waitFor(60, TimeUnit.SECONDS)) { "arecord hangs" }
        until("microphone off") { if (!microphone) true else null }; talk.join()
        expect(p.exitValue() == 0) { rd("/tmp/sound-arecord.txt") }
        val got = File("/tmp/record.raw").readBytes().toSamples()
        expect(got.size == 44100 * seconds) { "${got.size} samples" }
        // The kernel has some packets of the last time in hand, 8 ms of them.
        val stale = got.take(400).indexOfLast { it != 0.toShort() } + 1
        val from = got.indexOfFirst { it != 0.toShort() }.let { if (it in 0 until 400 && stale < 400) (stale until got.size).firstOrNull { i -> got[i] != 0.toShort() } ?: -1 else it }; expect(from >= 0) { "silence" }
        // The computer may start a moment into the first block.
        val end = sound.size / block * block
        val first = (0 until end - 8).firstOrNull { p -> (0 until 8).all { got[from + it] == sound[p + it] } } ?: throw AssertionError("other sound: ${got.drop(from).take(8)}")
        // On a busy machine a hiccup may leave a gap, which is silence, or a jump. Whatever does arrive has to be right.
        var at = from; var place = first; var breaks = 0
        while (at < got.size) {
            if (got[at] == sound[place]) { at++; place = (place + 1) % end; continue }
            breaks++
            while (at < got.size && got[at] == 0.toShort()) at++
            if (at + 8 > got.size) break
            place = (0 until end - 8).firstOrNull { p -> (0 until 8).all { got[at + it] == sound[p + it] } } ?: throw AssertionError("wrong sound at $at: ${got.drop(at).take(8)}")
        }
        println("    silent for ${from * 1000 / 44100} ms, begins at sample $first, then ${got.size - from} samples with $breaks breaks")
        expect(from < 44100 && breaks <= 2) { "broken $breaks times. " + rd("/tmp/sound-arecord.txt") }
    }

    /** An hour of talking: nothing stops, nothing drifts away, and what arrives is what was said. */
    fun hour(minutes: Int = Integer.getInteger("lab.minutes", 60)) {
        val c = LabTest.start(); val before = LabTest.picture("g1")
        check("the microphone for $minutes minutes on end") {
            c.plug(PlugRequest(setOf(DeviceKind.SOUND_CARD, DeviceKind.KEYBOARD))); CameraLab.attach(); card()
            val sound = pattern(441 * 140); val seconds = minutes * 60
            val p = record("/tmp/hour.raw", seconds); until("microphone on") { if (microphone) true else null }
            val talk = thread { speak(c, sound, seconds = seconds + 120) }
            expect(p.waitFor(seconds + 120L, TimeUnit.SECONDS)) { "arecord hangs" }
            until("microphone off") { if (!microphone) true else null }; talk.join()
            expect(p.exitValue() == 0) { rd("/tmp/sound-arecord.txt") }
            // Too much for the memory of a program, so it is looked at where it lies.
            val got = java.io.RandomAccessFile("/tmp/hour.raw", "r").use { f -> f.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, f.length()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer() }
            val size = got.limit(); expect(size == 44100 * seconds) { "$size samples" }
            var at = 44100; var place = -1; var gaps = 0; var early = 0; var quiet = 0L; var odd = 0L
            fun at(q: Int) = sound[Math.floorMod(q, sound.size)]
            while (at < size) {
                if (place >= 0 && got[at] == sound[place]) { at++; place = (place + 1) % sound.size; continue }
                // The sound driver of the computer says "arrived" a moment before it has put a packet down. Who reads just then
                // finds what lay there one round before, for a millisecond or so. That is not ours to mend, and it is counted apart.
                if (place >= 0) {
                    var old = 0
                    while (old < 441 && at + old + 16 < size && got[at + old] == at(place + old - ROOM)) old++
                    if (old > 0 && (0 until 16).all { got[at + old + it] == at(place + old + it) }) { early++; at += old; place = (place + old) % sound.size; continue }
                }
                // Not what should come next: silence, a splinter shorter than what can be recognised, or sound from another place.
                val from = at; val due = place; var splinter = 0; place = -1
                while (at + 16 <= size && place < 0) {
                    if (got[at] == 0.toShort()) { at++; quiet++; continue }
                    // Sixteen in a row stand in one place of the sound only, eight do not.
                    place = sound.indices.firstOrNull { q -> (0 until 16).all { got[at + it] == sound[(q + it) % sound.size] } } ?: -1
                    if (place < 0) { at++; splinter++ }
                }
                if (at + 16 > size) break
                odd += splinter
                if (due < 0) continue
                gaps++
                val jump = (place - due + sound.size + sound.size / 2) % sound.size - sound.size / 2
                if (gaps <= 40) println("    gap at %.3f s: %d samples, %d of them no silence; goes on %d samples from where it stopped".format(from / 44100.0, at - from, splinter, jump))
            }
            println("    ${size / 44100} s recorded, $gaps gaps, silent for ${quiet * 1000 / 44100} ms in all, $odd samples in splinters; read too early by the computer itself $early times")
            // A splinter is where a gap cuts the sound. More of them would be sound that was changed on its way.
            expect(odd <= gaps * 60L) { "$odd samples are neither silence nor our sound" }
            expect(gaps <= minutes) { "$gaps gaps" }
            c.unplug()
        }
        check("the phone's own USB is back") { CameraLab.home(before); expect(phoneCards().isEmpty()) { "sound card left" }; c.close() }
    }

    fun run() {
        var c = LabTest.start()
        for (type in listOf("uac2", "uac1")) {
            val gone = type == "uac1"
            // The older kind is taken where the newer one is no good. Here it is said to have crashed the phone.
            if (gone) { c.close(); LabTest.process.waitFor(); File(LabTest.state, "crashed-probes").writeText("uac2\n"); c = LabTest.start() }
            check("$type: the sound card is plugged in and the computer finds it") {
                val r = c.scan(); expect(r.probes["uac2"] == if (gone) ProbeResult.CRASHED else ProbeResult.PRESENT) { r.probes }
                expect(r.probes["uac1"] == ProbeResult.OK) { r.probes }
                c.plug(PlugRequest(setOf(DeviceKind.SOUND_CARD))); CameraLab.attach()
                expect(File(LabTest.config, "plugas/functions/$type.sound").exists()) { "wrong kind" }
                val s = rd("/proc/asound/card${card()}/stream0"); println("    " + s.lines().filter { "Rates" in it || "Channels" in it || "Endpoint" in it }.joinToString { it.trim() })
                expect("48000" in s && "44100" in s && "Playback" in s && "Capture" in s) { s }
                expect(gone || "ADAPTIVE" in s) { s }
            }
            check("$type: what the computer plays arrives unchanged") { speakers(4.0) }
            check("$type: the microphone arrives unchanged") { microphone(c, 4) }
            check("$type: both at once") { val t = thread { runCatching { speakers(3.0) }.onFailure { println("    $it"); LabTest.failed++ } }; microphone(c, 3); t.join() }
            if (gone) check("$type: ten starts and stops") { repeat(10) { if (it % 2 == 0) speakers(0.3) else microphone(c, 1) } }
            c.unplug()
        }
        File(LabTest.state, "crashed-probes").delete()
        c.close(); LabTest.process.waitFor(); c = LabTest.start()
        val before = LabTest.picture("g1")
        fun home() { CameraLab.home(before); expect(phoneCards().isEmpty()) { "sound card left" } }
        File("/tmp/long.raw").writeBytes(pattern(48000 * 2 * 20).toBytes())
        fun plug(vararg more: DeviceKind) { c.plug(PlugRequest(setOf(DeviceKind.SOUND_CARD, *more))); CameraLab.attach(); card() }
        check("ten starts and stops") { plug(); repeat(10) { if (it % 2 == 0) speakers(0.3) else microphone(c, 1) } }
        check("the app sends nonsense as the microphone's sound") {
            val p = record("/tmp/bad.raw", 3); until("microphone on") { if (microphone) true else null }
            c.send(DeviceKind.SOUND_CARD, ByteArray(0)); c.send(DeviceKind.SOUND_CARD, ByteArray(900_000)); c.send(DeviceKind.SOUND_CARD, ByteArray(7) { 1 })
            repeat(2000) { c.send(DeviceKind.SOUND_CARD, ByteArray(1 + it % 5000) { 3 }) }
            expect(p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0) { rd("/tmp/sound-arecord.txt") }
            until("microphone off") { if (!microphone) true else null }; Thread.sleep(300); microphone(c, 1)
        }
        check("the program is killed: the sound card comes back") {
            File("/proc").listFiles()!!.first { rd("$it/comm") == "libplugsnd.so" }.let { sh("kill", "-9", it.name) }
            Thread.sleep(1500); speakers(0.5); microphone(c, 1)
        }
        check("unplugged while the computer plays and records") {
            val p = play("/tmp/long.raw"); val r = record("/tmp/long2.raw", 20); until("both on") { if (speaker && microphone) true else null }
            c.unplug(); home(); until("both off") { if (!speaker && !microphone) true else null }; p.destroyForcibly(); r.destroyForcibly(); p.waitFor(); r.waitFor()
        }
        check("sound card, keyboard, serial port and MIDI at once") {
            plug(DeviceKind.KEYBOARD, DeviceKind.SERIAL, DeviceKind.MIDI)
            LabTest.ready(); val ev = LabTest.Events(LabTest.input("PlugAs PlugAs Keyboard+Serial+Sound+MIDI"))
            thread { repeat(40) { KeyboardReport.sequence(listOf(KeyStroke(4))).forEach { c.send(DeviceKind.KEYBOARD, it) }; Thread.sleep(25) } }
            speakers(2.0); microphone(c, 1)
            repeat(40) { expect(ev.next(1).let { it.second == 30 && it.third == 1 }) { ev.seen }; expect(ev.next(1).third == 0) { ev.seen } }
            ev.close()
        }
        check("the computer lets go while playing, and comes back") {
            val p = play("/tmp/long.raw"); until("speaker on") { if (speaker) true else null }; Thread.sleep(500)
            for (port in 0 until 8) runCatching { File("/sys/devices/platform/vhci_hcd.0/detach").writeText("$port") }
            until("speaker off") { if (!speaker) true else null }; p.destroyForcibly(); p.waitFor(); until("card gone") { if (cards().isEmpty()) true else null }
            Thread.sleep(2000); CameraLab.attach(); speakers(0.5); microphone(c, 1)
        }
        check("the helper is killed while the computer plays: the watchdog gives the port back") {
            val p = play("/tmp/long.raw"); until("speaker on") { if (speaker) true else null }; Thread.sleep(500)
            LabTest.process.destroyForcibly(); home(); p.destroyForcibly(); p.waitFor(); speaker = false
        }
        check("the program never works: said once, and the port comes back") {
            val folder = File("/tmp/broken").apply { mkdirs() }
            File("/bin/false").copyTo(File(folder, "libplugsnd.so"), true).setExecutable(true)
            LabTest.ends.clear(); c = LabTest.start(programs = folder.path); c.plug(PlugRequest(setOf(DeviceKind.SOUND_CARD)))
            val why = LabTest.ends.poll(20, TimeUnit.SECONDS); expect(why?.code == PlugError.SOUND_ENDED) { why }
            home(); Thread.sleep(1000); expect(LabTest.ends.isEmpty()) { LabTest.ends }; c.close()
        }
        check("kernel log is clean") {
            val bad = sh("dmesg").lines().filter { Regex("BUG|Oops|WARNING|use-after-free|Call Trace|hung").containsMatchIn(it) }
            expect(bad.isEmpty()) { bad }
        }
    }
}
