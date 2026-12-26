// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.clean
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.input
import app.plugas.lab.LabTest.picture
import app.plugas.lab.LabTest.until
import java.io.File

/** The drawing tablet, the steering wheel, the knob and the receiver for satellite navigation. */
object InputLab {
    private const val KEY = 1
    private const val REL = 2
    private const val ABS = 3

    private fun ranges(node: File, axis: Int): List<Int> = KeyLab.tool("python3", "-I", "-c", """
import fcntl, struct, sys
with open(sys.argv[1], 'rb') as f: print(*struct.unpack('6i', fcntl.ioctl(f, 0x80184540 + int(sys.argv[2]), bytes(24))))
""", node.path, "$axis").second.trim().split(' ').map { it.toInt() }

    /** Everything the computer noticed until it calls it one moment. */
    private fun moment(ev: LabTest.Events): Map<Pair<Int, Int>, Int> {
        val seen = LinkedHashMap<Pair<Int, Int>, Int>()
        while (true) {
            val (type, code, v) = ev.q.poll(5, java.util.concurrent.TimeUnit.SECONDS) ?: throw AssertionError("nothing came, only $seen")
            if (type == 0 && code == 0) return seen
            seen[type to code] = v
        }
    }

    /** What a game makes of the gamepad that [send] speaks for. */
    fun game(send: (ByteArray) -> Unit) {
        val p = ProcessBuilder("python3", "-I", File(System.getProperty("lab.dir"), "pad-client.py").path).redirectErrorStream(true).start()
        val said = java.util.concurrent.LinkedBlockingQueue<String>(); kotlin.concurrent.thread(isDaemon = true) { runCatching { p.inputStream.bufferedReader().forEachLine { said.add(it) } } }
        fun hear(want: String): String { val seen = ArrayList<String>(); while (true) { val l = said.poll(20, java.util.concurrent.TimeUnit.SECONDS) ?: throw AssertionError("no $want, but $seen"); seen.add(l); if (l.startsWith(want)) return l } }
        try {
            println("    " + hear("MAPPING")); println("    " + hear("READY")); Thread.sleep(300)
            val names = mapOf(0 to "a", 1 to "b", 3 to "x", 4 to "y", 6 to "leftshoulder", 7 to "rightshoulder", 8 to "lefttrigger", 9 to "righttrigger", 10 to "back", 11 to "start", 13 to "leftstick", 14 to "rightstick")
            val wrong = ArrayList<String>()
            fun one(what: String, state: GamepadState, name: String, value: (Int) -> Boolean) {
                said.clear(); send(state.report()); Thread.sleep(250)
                // An axis that moves for the first time says first that it was in the middle.
                val all = ArrayList<String>().also { said.drainTo(it) }.map { it.split(' ') }.filter { it[2] != "0" }
                if (all.size != 1 || all[0][1] != name || !value(all[0][2].toInt())) wrong.add("$what is $all and not $name")
                send(GamepadState().report()); Thread.sleep(150)
            }
            for ((bit, name) in names) one("button $bit", GamepadState(buttons = 1 shl bit), name) { it > 0 }
            for ((hat, name) in mapOf(1 to "dpup", 3 to "dpright", 5 to "dpdown", 7 to "dpleft")) one("hat $hat", GamepadState(hat = hat), name) { it == 1 }
            one("left stick right", GamepadState(x = 127), "leftx") { it > 30000 }; one("left stick down", GamepadState(y = 127), "lefty") { it > 30000 }
            one("right stick right", GamepadState(z = 127), "rightx") { it > 30000 }; one("right stick up", GamepadState(rz = -127), "righty") { it < -30000 }
            expect(wrong.isEmpty()) { wrong }
        } finally { p.destroyForcibly() }
    }

    fun run(before: String) {
        lateinit var c: HelperClient
        fun plug(vararg k: DeviceKind) { c.plug(PlugRequest(k.toSet())); LabTest.ready() }
        check("helper starts") { c = LabTest.start(); c.scan() }
        check("pen: place, force, lean, button, the other end, and away") {
            plug(DeviceKind.PEN)
            val node = input("PlugAs PlugAs Pen"); val ev = LabTest.Events(node); Thread.sleep(300)
            // 0 and 1 are the places, 24 the force, 26 and 27 the lean
            println("    x ${ranges(node, 0)} y ${ranges(node, 1)} force ${ranges(node, 24)} lean ${ranges(node, 26)}")
            expect(ranges(node, 0)[2] == 32767 && ranges(node, 0)[5] in 220..250) { "x" }; expect(ranges(node, 24)[2] == 4095) { "force" }; expect(ranges(node, 26).subList(1, 3) == listOf(-90, 90)) { "lean" }
            fun send(r: ByteArray) = c.send(DeviceKind.PEN, r).let { moment(ev) }
            var m = send(PenReport.of(1000, 2000, 0f, false)); println("    near $m"); expect(m[KEY to 0x140] == 1 && m[ABS to 0] == 1000 && m[ABS to 1] == 2000 && KEY to 0x14a !in m) { m }
            m = send(PenReport.of(1100, 2000, 0.5f, true, leanX = -30, leanY = 45)); println("    down $m"); expect(m[KEY to 0x14a] == 1 && m[ABS to 24] == 2047 && m[ABS to 26] == -30 && m[ABS to 27] == 45) { m }
            m = send(PenReport.of(1100, 2000, 1f, true, button = true, leanX = -30, leanY = 45)); expect(m[KEY to 0x14b] == 1 && m[ABS to 24] == 4095) { m }
            m = send(PenReport.of(1100, 2000, 0f, false)); println("    up $m"); expect(m[KEY to 0x14a] == 0 && m[KEY to 0x14b] == 0 && m[ABS to 24] == 0) { m }
            m = send(PenReport.AWAY); println("    away $m"); expect(m[KEY to 0x140] == 0) { m }
            m = send(PenReport.of(5, 5, 0.3f, true, eraser = true)); while (KEY to 0x141 !in m) m = m + moment(ev); println("    eraser $m"); expect(m[KEY to 0x141] == 1) { m }
            send(PenReport.AWAY); ev.close()
            val keys = LabTest.Events(input("PlugAs PlugAs Pen Keyboard")); Thread.sleep(300)
            c.send(DeviceKind.PEN, PenReport.key(Mod.CTRL, Key.letter('z'))); val k = moment(keys); expect(k[KEY to 29] == 1 && k[KEY to 44] == 1) { k }
            LetGo.of(DeviceKind.PEN).forEach { c.send(DeviceKind.PEN, it) }; val up = moment(keys); expect(up[KEY to 29] == 0 && up[KEY to 44] == 0) { up }
            keys.close(); c.unplug()
        }
        check("steering wheel: turn, pedals, buttons and hat") {
            plug(DeviceKind.WHEEL)
            val node = input("PlugAs PlugAs Wheel"); val ev = LabTest.Events(node); Thread.sleep(300)
            val names = File("/sys/class/input/${node.name}/device/capabilities/abs").readText().trim(); println("    axes $names")
            c.send(DeviceKind.WHEEL, WheelState(turn = -1f, gas = 1f, brake = 0.5f, buttons = 0x801, hat = 3).report())
            val m = moment(ev); println("    $m")
            // 8 is the wheel, 9 the accelerator, 10 the brake, 16 and 17 the hat
            expect(m[ABS to 8] == -32767 && m[ABS to 9] == 255 && m[ABS to 10] == 127 && m[ABS to 16] == 1) { m }
            expect(m.count { it.key.first == KEY && it.value == 1 } == 2) { m }
            LetGo.of(DeviceKind.WHEEL).forEach { c.send(DeviceKind.WHEEL, it) }
            val end = moment(ev); expect(end[ABS to 8] == 0 && end[ABS to 9] == 0 && end[ABS to 16] == 0 && end.none { it.key.first == KEY && it.value != 0 }) { end }
            ev.close(); c.unplug()
        }
        check("gamepad: a game finds each button and stick under its own name") {
            plug(DeviceKind.GAMEPAD); input("PlugAs PlugAs Gamepad")
            game { c.send(DeviceKind.GAMEPAD, it) }
            c.unplug()
        }
        check("knob: turned and pressed in its own language, and as a wheel and volume keys") {
            plug(DeviceKind.DIAL)
            val raw = java.io.RandomAccessFile(until("raw") { File("/dev").listFiles()!!.firstOrNull { it.name.startsWith("hidraw") } }, "r")
            until("its three parts") { File("/sys/class/input").listFiles()!!.filter { it.name.startsWith("event") }.map { File(it, "device/name").readText().trim() }.filter { "Dial" in it }.also { println("    $it") }.takeIf { it.size >= 2 } }
            val wheel = LabTest.Events(input("PlugAs PlugAs Dial Mouse")); val keys = LabTest.Events(input("PlugAs PlugAs Dial Consumer Control")); Thread.sleep(300)
            fun hears(r: ByteArray) { c.send(DeviceKind.DIAL, r); val b = ByteArray(64); val n = raw.read(b); expect(b.copyOf(n).contentEquals(r)) { b.copyOf(n).toList() } }
            val dial = LabTest.Events(input("PlugAs PlugAs Dial System Multi Axis")); Thread.sleep(300)
            hears(DialReport.of(false, 100)); var d = moment(dial); println("    $d"); expect(d[REL to 7] == 100) { d }
            hears(DialReport.of(true, -3600)); d = moment(dial); println("    $d"); expect(d[REL to 7] == -3600 && d.any { it.key.first == KEY && it.value == 1 }) { d }
            hears(DialReport.RELEASE); d = moment(dial); expect(d.any { it.key.first == KEY && it.value == 0 }) { d }; dial.close()
            hears(MouseReport.of(0, wheel = 1)); val m = moment(wheel); println("    $m"); expect(m[REL to 8] == 1) { m }
            hears(ConsumerKey.report(ConsumerKey.VOLUME_UP)); hears(ConsumerKey.RELEASE); val k = moment(keys); println("    $k"); expect(k[KEY to 115] == 1) { k }
            wheel.close(); keys.close(); raw.close(); c.unplug()
        }
        check("a desktop puts each device in the right drawer") {
            val drawers = mapOf(DeviceKind.KEYBOARD to "KEYBOARD", DeviceKind.MOUSE to "MOUSE", DeviceKind.TOUCHSCREEN to "TOUCHSCREEN", DeviceKind.GAMEPAD to "JOYSTICK", DeviceKind.PEN to "TABLET", DeviceKind.WHEEL to "JOYSTICK", DeviceKind.SCANNER to "KEYBOARD")
            val wrong = ArrayList<String>()
            for ((kind, want) in drawers) {
                plug(kind); val name = until("$kind") { LabTest.rd("/proc/bus/input/devices").split("\n\n").firstOrNull { "PlugAs" in it }?.let { Regex("event\\d+").find(it)?.value } }
                Thread.sleep(500); val said = KeyLab.tool("udevadm", "test-builtin", "input_id", "/sys/class/input/$name").second.lines().filter { it.startsWith("ID_INPUT_") && it.endsWith("=1") }.map { it.removePrefix("ID_INPUT_").removeSuffix("=1") }
                println("    $kind: $said"); if (want !in said) wrong.add("$kind is $said"); c.unplug()
            }
            expect(wrong.isEmpty()) { wrong }
        }
        check("receiver for satellites: the computer reads the place, and what it writes stops nothing") {
            plug(DeviceKind.GPS, DeviceKind.SERIAL)
            val ports = until("ports") { File("/dev").listFiles()!!.filter { it.name.startsWith("ttyACM") }.sorted().takeIf { it.size == 2 } }
            val fix = Fix(3.1390, 101.6869, 1_798_257_600_000, altitude = 66.4, speed = 1.5, course = 270.0, accuracy = 4.0, satellites = 9)
            // For minutes nobody opens the port. That is no reason to complain, and what comes then has to be new.
            LabTest.stalls.clear(); val old = Nmea.of(Fix(-10.0, 101.6869, 1_798_257_000_000), 0); repeat(400) { c.send(DeviceKind.GPS, old); Thread.sleep(2) }; Thread.sleep(4000); expect(LabTest.stalls.isEmpty()) { "complained: ${LabTest.stalls}" }
            val reader = kotlin.concurrent.thread(isDaemon = true) { while (!Thread.interrupted()) { c.send(DeviceKind.GPS, Nmea.of(fix, 0)); try { Thread.sleep(200) } catch (_: InterruptedException) { break } } }
            val (end, text) = KeyLab.tool("python3", "-I", "-c", """
import sys, termios, time, tty, os
import pynmea2
for name in sys.argv[1:]:
    fd = os.open(name, os.O_RDWR | os.O_NOCTTY | os.O_NONBLOCK); tty.setraw(fd)
    got = b''; end = time.time() + 8; wrote = 0
    while time.time() < end and got.count(b',0308.') < 4:
        # Programs for real receivers write their settings to it.
        try: wrote += os.write(fd, bytes(range(256)) * 8)
        except BlockingIOError: pass
        try: got += os.read(fd, 4096)
        except BlockingIOError: time.sleep(0.05)
    os.close(fd)
    if b'RMC' not in got: continue
    print(len(got), got.count(b'RMC')); lines = got.decode('ascii').split('\r\n')[1:-1]; seen = [pynmea2.parse(l, check=True) for l in lines]
    rmc = [m for m in seen if m.sentence_type == 'RMC'][-1]; gga = [m for m in seen if m.sentence_type == 'GGA'][-1]
    print(round(rmc.latitude, 4), round(rmc.longitude, 4), rmc.datetime, rmc.status, rmc.spd_over_grnd, rmc.true_course, gga.altitude, gga.num_sats, 'wrote', wrote)
    assert round(rmc.latitude, 4) == 3.139 and round(rmc.longitude, 4) == 101.6869 and rmc.status == 'A' and gga.altitude == 66.4
    sys.exit(0)
sys.exit(1)
""", ports[0].path, ports[1].path, seconds = 40)
            reader.interrupt(); println("    " + text.trim()); expect(end == 0) { "see above" }; c.unplug()
        }
        check("all of them beside each other, and everything is as before") {
            plug(DeviceKind.PEN, DeviceKind.WHEEL, DeviceKind.DIAL, DeviceKind.GPS)
            until("all of them") { File("/sys/class/input").listFiles()!!.filter { it.name.startsWith("event") }.map { File(it, "device/name").readText().trim() }.filter { "Pen+Wheel+Dial+GPS" in it }.takeIf { it.size >= 5 && File("/dev/ttyACM0").exists() } }
            c.unplug(); expect(clean()) { "leftovers" }; expect(picture("g1") == before) { "changed" }; c.close()
        }
    }
}
