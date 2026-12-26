// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Runs inside a virtual machine whose kernel has a loop-back USB controller (dummy_hcd). The machine
 * is phone and computer at once: PlugAs plugs a device in, and the same kernel sees it arrive.
 */
object LabTest : HelperClient.Listener {
    val work = File("/tmp/lab")
    val media = File(work, "media").apply { mkdirs() }
    val state = File(work, "state")
    val config = File("/config/usb_gadget")
    val states = LinkedBlockingQueue<String>()
    val serial = LinkedBlockingQueue<Byte>()
    val wanted = LinkedBlockingQueue<String>()
    /** What the computer wants to see right now. */
    @Volatile var asked: String? = null
    val stalls = LinkedBlockingQueue<DeviceKind>()
    val trials = LinkedBlockingQueue<String>()
    @Volatile var last = ""
    var failed = 0
    var client: HelperClient? = null

    override fun onState(state: String) { last = state; states.add(state) }
    override fun onData(kind: DeviceKind, data: ByteArray) { if (kind == DeviceKind.PRINTER) PrintLab.hear(data) else if (kind == DeviceKind.SMART_CARD) CardLab.hear(data) else if (kind == DeviceKind.DISPLAY) DisplayLab.hear(data) else if (kind == DeviceKind.SOUND_CARD) SoundLab.hear(data) else if (kind == DeviceKind.SECURITY_KEY) KeyLab.hear(data) else if (kind == DeviceKind.WEBCAM) Wire.decodeText(data).let { wanted.add(it); asked = it.ifEmpty { null } } else data.forEach { serial.add(it) } }
    override fun onStalled(kind: DeviceKind) { stalls.add(kind) }
    override fun onTrialOver(error: PlugException?) { trials.add(error?.toString() ?: "restored") }
    val ends = LinkedBlockingQueue<PlugException>()
    override fun onEnded(why: PlugException) { ends.add(why) }
    override fun onLog(line: String) = println("    log: $line")
    override fun onClosed() {}

    lateinit var process: Process
    fun start(away: Int = 600, programs: String = System.getProperty("lab.programs"), symbols: String = "/proc/kallsyms", classes: String = "/sys/class"): HelperClient {
        process = ProcessBuilder("java", "-Dlab.away=$away", "-Dlab.symbols=$symbols", "-Dlab.classes=$classes", "-Xshare:auto", "-XX:-TieredCompilation", "-cp", System.getProperty("java.class.path"),
            "app.plugas.lab.LabMainKt", state.path, media.path, programs).start()
        return HelperClient(process, this).also {
            it.connect(90); client = it
            // Once is enough: what it found is noted. This is the user saying yes.
            if (System.getProperty("lab.part") != "room" && !File(state, "room").exists()) it.scan(agreed = true)
        }
    }

    fun check(name: String, block: () -> Unit) {
        val t = System.currentTimeMillis()
        try { block(); println("PASS $name (${System.currentTimeMillis() - t} ms)") }
        catch (e: Throwable) { failed++; println("FAIL $name: $e"); e.stackTrace.take(3).forEach { println("    at $it") }; println("    " + sh("dmesg").lines().takeLast(5).joinToString("\n    ")); runCatching { client?.unplug() } }
    }
    fun expect(ok: Boolean, what: () -> Any?) { if (!ok) throw AssertionError(what().toString()) }
    fun <T> until(what: String, ms: Long = 15000, get: () -> T?): T {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { get()?.let { return it }; Thread.sleep(50) }
        throw AssertionError("timed out: $what")
    }
    fun ready() { until("configured, now $last") { if (last == "configured") true else null } }
    fun rd(f: String) = File(f).let { if (it.exists()) it.readText().trim() else "" }
    fun clean() = !GadgetFs.inUse(File(config, "plugas"))
    fun udc(g: String) = rd("$config/$g/UDC")
    /** Every name and value in the phone's own gadget, to prove that nothing in it was changed. */
    fun picture(g: String): String = File(config, g).walkTopDown().sortedBy { it.path }
        .joinToString("\n") { f -> f.path + if (f.isFile) "=" + runCatching { f.readText() }.getOrDefault("?") else "" }

    fun input(name: String): File = until("input device $name") {
        rd("/proc/bus/input/devices").split("\n\n").firstOrNull { it.contains("Name=\"$name\"") }
            ?.let { Regex("event\\d+").find(it)?.value }?.let { File("/dev/input/$it") }?.takeIf { it.exists() }
    }
    class Events(f: File) {
        val q = LinkedBlockingQueue<Triple<Int, Int, Int>>()
        val ch = FileChannel.open(f.toPath(), StandardOpenOption.READ)
        val seen = ArrayList<Any>()
        init { thread(isDaemon = true) { try { val b = ByteBuffer.allocate(24 * 64).order(ByteOrder.LITTLE_ENDIAN)
            while (true) { b.clear(); if (ch.read(b) <= 0) break; b.flip()
                while (b.remaining() >= 24) { b.long; b.long; q.add(Triple(b.short.toInt(), b.short.toInt() and 0xffff, b.int)) } } } catch (_: IOException) {} } }
        fun next(type: Int): Triple<Int, Int, Int> { while (true) { val e = q.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("no event, seen before: $seen"); seen.add(e); if (e.first == type) return e } }
        fun close() = ch.close()
    }
    /** Two fingers land, move and lift, with [send] taking the reports to the computer. */
    fun fingers(ev: Events, send: (ByteArray) -> Unit) {
        val t = TouchState(); val slots = HashMap<Int, IntArray>(); var slot = 0
        fun show(data: ByteArray) {
            send(data)
            while (true) {
                val (type, code, v) = ev.q.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("no event")
                if (type == 0 && code == 0) break
                if (type != 3) continue
                if (code == 0x2f) slot = v
                val s = slots.getOrPut(slot) { intArrayOf(-1, 0, 0) }
                if (code == 0x39) s[0] = v; if (code == 0x35) s[1] = v; if (code == 0x36) s[2] = v
            }
        }
        fun now() = slots.values.filter { it[0] >= 0 }.map { it[1] to it[2] }.sortedBy { it.first }
        t.down(7, 100, 200); show(t.report(0)); expect(now() == listOf(100 to 200)) { now() }
        t.down(9, 30000, 32767); show(t.report(10)); expect(now() == listOf(100 to 200, 30000 to 32767)) { now() }
        t.move(7, 150, 250); show(t.report(20)); expect(now() == listOf(150 to 250, 30000 to 32767)) { now() }
        show(t.up(7, 30)!!); expect(now() == listOf(30000 to 32767)) { now() }
        show(TouchState.RELEASE); expect(now().isEmpty()) { now() }
    }
    fun sh(vararg c: String): String = RootHelper.run(c.toList())

    @JvmStatic fun main(args: Array<String>) {
        println("kernel " + rd("/proc/sys/kernel/osrelease"))
        // The phone's own gadget, set up the way Android does it.
        val g1 = File(config, "g1"); g1.mkdir()
        File(g1, "idVendor").writeText("0x22d9"); File(g1, "idProduct").writeText("0x2765")
        File(g1, "strings/0x409").mkdirs(); File(g1, "strings/0x409/serialnumber").writeText("SECRET123")
        File(g1, "configs/b.1/strings/0x409").mkdirs()
        listOf("mass_storage.0", "midi.gs5", "ncm.0", "uac2.0", "uvc.0").forEach { File(g1, "functions/$it").mkdir() }
        java.nio.file.Files.createSymbolicLink(File(g1, "configs/b.1/f1").toPath(), File(g1, "functions/ncm.0").toPath())
        val part = System.getProperty("lab.part")
        if (part.startsWith("camera") || part == "sound" || part == "hour") {
            File(g1, "UDC").writeText("usbip-vudc.0\n")
            if (part == "hour") SoundLab.hour() else if (part == "sound") SoundLab.run() else CameraLab.run(part)
            return end()
        }
        File(g1, "UDC").writeText("dummy_udc.0\n")
        until("phone connected") { if (rd("/sys/class/udc/dummy_udc.0/state") == "configured") true else null }
        val before = picture("g1")

        if (System.getProperty("lab.part") == "room") return RoomLab.run(before)
        if (System.getProperty("lab.part") == "protection") { ProtectionLab.run(before); return end() }
        if (System.getProperty("lab.part") == "key") { KeyLab.run(before); return end() }
        if (System.getProperty("lab.part") == "input") { InputLab.run(before); return end() }
        if (System.getProperty("lab.part") == "card") { CardLab.run(before); return end() }
        if (System.getProperty("lab.part") == "display") { DisplayLab.run(before); return end() }
        if (System.getProperty("lab.part") == "long") { LongLab.run(before); return end() }
        if (System.getProperty("lab.part") == "boot") { BootLab.run(before); return end() }
        if (System.getProperty("lab.part") == "print") { PrintLab.run(before); return end() }
        if (System.getProperty("lab.part") == "ask") { AskLab.run(before); return end() }
        WirelessLab.run()
        if (System.getProperty("lab.part") == "wireless") return end()

        lateinit var c: HelperClient
        check("helper starts and greets") { c = start() }
        check("scan finds the functions and leaves the connection alone") {
            val r = c.scan(); println("    $r")
            expect(r.probes["hid"] == ProbeResult.OK) { r }
            expect(r.probes["midi"] == ProbeResult.PRESENT && r.probes["uvc"] == ProbeResult.PRESENT) { r }
            expect(r.probes["acm"] == ProbeResult.OK && r.probes["midi2"] == ProbeResult.MISSING) { r }
            expect(clean()) { "probe gadget left" }
            expect(udc("g1") == "dummy_udc.0" && picture("g1") == before) { "g1 changed" }
            expect("SECRET123" !in r.toString()) { "serial leaked" }
        }
        check("full HID slots are recognised") {
            for (i in 0..3) File(config, "g1/functions/hid.x$i").mkdir()
            val r = c.scan(); for (i in 0..3) File(config, "g1/functions/hid.x$i").delete()
            expect(r.probes["hid"] == ProbeResult.SLOTS_FULL && r.hidInUse == 4) { r.probes.toString() + r.probeErrors }
        }
        val name = "PlugAs PlugAs Keyboard+Mouse+Gamepad"
        check("keyboard, mouse and gamepad plug in together") {
            c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE, DeviceKind.GAMEPAD))); ready()
            expect(udc("g1") == "" && udc("plugas") == "dummy_udc.0") { "wrong gadget bound" }
        }
        check("typed text arrives key by key") {
            val ev = Events(input(name)); Thread.sleep(300)
            val text = "Hi, usb_7?\n"
            // Paced, because the emulated computer's own event buffer overflows on a slow test machine.
            KeyboardReport.sequence(Layouts.US.layout.type(text).strokes).forEach { c.send(DeviceKind.KEYBOARD, it); Thread.sleep(25) }
            val rows = mapOf(35 to "hH", 23 to "iI", 51 to ",<", 57 to "  ", 22 to "uU", 31 to "sS", 48 to "bB", 12 to "-_", 8 to "7&", 53 to "/?", 28 to "\n\n")
            var shift = false; val got = StringBuilder()
            while (got.length < text.length) { val (_, code, v) = ev.next(1); if (code == 42) shift = v == 1 else if (v == 1) got.append(rows.getValue(code)[if (shift) 1 else 0]) }
            expect(got.toString() == text) { got }; ev.close()
        }
        // The console of Linux has layouts of its own, made by other people than those of the desktop.
        if (File("/usr/bin/loadkeys").exists() && File("/usr/share/keymaps/i386").exists()) check("text in other countries' layouts comes out right on a Linux console") {
            val maps = mapOf(Layouts.US to "us", Layouts.UK to "uk", Layouts.GERMAN to "de-latin1", Layouts.SWISS_GERMAN to "sg-latin1",
                Layouts.FRENCH to "fr-latin9", Layouts.SWISS_FRENCH to "fr_CH-latin1", Layouts.BELGIAN to "be-latin1", Layouts.CANADIAN_FRENCH to "cf",
                Layouts.SPANISH to "es", Layouts.LATIN_AMERICAN to "la-latin1", Layouts.PORTUGUESE to "pt-latin1", Layouts.BRAZILIAN to "br-abnt2",
                Layouts.ITALIAN to "it", Layouts.DANISH to "dk-latin1", Layouts.NORWEGIAN to "no-latin1", Layouts.SWEDISH to "se-latin1",
                Layouts.FINNISH to "fi-latin1", Layouts.ICELANDIC to "is-latin1", Layouts.POLISH to "pl", Layouts.HUNGARIAN to "hu",
                Layouts.CROATIAN to "croat", Layouts.ESTONIAN to "et", Layouts.TURKISH to "trqu", Layouts.JAPANESE to "jp106")
            sh("kbd_mode", "-u", "-f", "-C", "/dev/tty1"); sh("stty", "-F", "/dev/tty1", "raw", "-echo")
            val typed = LinkedBlockingQueue<Int>(); val tty = FileInputStream("/dev/tty1")
            thread(isDaemon = true) { try { while (true) typed.add(tty.read()) } catch (_: IOException) {} }
            fun line(): String { val b = ByteArrayOutputStream(); while (true) { val v = typed.poll(5, TimeUnit.SECONDS) ?: break; if (v == 13 || v == 10) break; b.write(v) }; return b.toString("UTF-8") }
            // The console's tables are older. These signs sit elsewhere there, or its accents don't wait for a letter;
            // Windows and the Linux desktop agree with ours.
            val older = mapOf(Layouts.BELGIAN to "`", Layouts.LATIN_AMERICAN to "^`", Layouts.ITALIAN to "{}", Layouts.NORWEGIAN to "$^~`",
                Layouts.SWEDISH to "^~", Layouts.FINNISH to "$", Layouts.TURKISH to "|")
            for ((layout, map) in maps) {
                sh("loadkeys", "-q", "-C", "/dev/tty1", "-u", map); typed.clear()
                val all = layout.layout.characters().filter { it > ' ' }; val wrong = ArrayList<String>()
                for (ch in all) {
                    KeyboardReport.sequence(layout.layout.type("$ch\n").strokes).forEach { c.send(DeviceKind.KEYBOARD, it) }
                    val got = line(); if (got != ch.toString()) wrong.add("$ch→$got")
                }
                println("    $layout: ${all.size - wrong.size} of ${all.size} right  ${wrong.joinToString(" ")}")
                val surprise = wrong.filter { it[0] < '\u007F' && it[0] !in older[layout].orEmpty() }
                expect(surprise.isEmpty()) { "$layout: $surprise" }
            }
            sh("loadkeys", "-q", "-C", "/dev/tty1", "-u", "us")
        }
        check("the delay of a key press is measured there and back") {
            val lamp = File("/sys/class/leds").listFiles()!!.first { "capslock" in it.name && "PlugAs" in rd("$it/device/name") }
            expect(rd("$lamp/brightness") == "0") { "caps lock was on" }
            fun caps() { c.send(DeviceKind.KEYBOARD, KeyboardReport.press(0, Key.CAPS_LOCK)); c.send(DeviceKind.KEYBOARD, KeyboardReport.RELEASE); Thread.sleep(300) }
            // On before anyone reads the lights, which must neither confuse the count nor get lost.
            caps(); val d = c.measure(60); expect(rd("$lamp/brightness") == "1") { "caps lock changed" }; caps()
            println("    ${d.micros.size} presses, half within ${d.within(50)} µs, 95 % within ${d.within(95)} µs")
            expect(d.micros.size == 60 && d.micros.all { it > 0 }) { d }
            // An odd number is evened out, and typing still works afterwards.
            expect(c.measure(3).micros.size == 3) { "odd" }; Thread.sleep(300)
            expect(rd("$lamp/brightness") == "0") { "caps lock left on" }
            val ev = Events(input(name)); Thread.sleep(200); c.send(DeviceKind.KEYBOARD, KeyboardReport.press(0, Key.letter('a')))
            expect(ev.next(1).second == 30) { "typing" }; c.send(DeviceKind.KEYBOARD, KeyboardReport.RELEASE); ev.close()
        }
        check("mouse moves and media keys arrive") {
            val ev = Events(input("$name Mouse")); Thread.sleep(300)
            MouseReport.move(0, 300, -5).forEach { c.send(DeviceKind.MOUSE, it) }
            var x = 0; var y = 0
            while (x < 300) { val (_, code, v) = ev.next(2); if (code == 0) x += v; if (code == 1) y += v }
            expect(x == 300 && y == -5) { "$x $y" }; ev.close()
            val media = Events(input("$name Consumer Control")); Thread.sleep(300)
            c.send(DeviceKind.MOUSE, ConsumerKey.report(ConsumerKey.VOLUME_UP)); c.send(DeviceKind.MOUSE, ConsumerKey.RELEASE)
            expect(media.next(1).let { it.second == 115 && it.third == 1 }) { "volume" }; media.close()
        }
        check("gamepad buttons, sticks and hat arrive") {
            val js = rd("/proc/bus/input/devices").split("\n\n").first { "js0" in it }
            val ev = Events(File("/dev/input/" + Regex("event\\d+").find(js)!!.value)); Thread.sleep(300)
            c.send(DeviceKind.GAMEPAD, GamepadState(buttons = 1, hat = 3, x = 127, ry()).report())
            val seen = HashMap<Int, Int>(); while (seen.size < 2) ev.next(3).let { seen[it.second] = it.third }
            println("    axes $seen"); expect(seen[0] == 127 && seen[16] == 1) { seen }; ev.close()
        }
        check("touch screen: two fingers land, move and lift") {
            c.unplug(); c.plug(PlugRequest(setOf(DeviceKind.TOUCHSCREEN))); ready()
            val ev = Events(input("PlugAs PlugAs Touch")); Thread.sleep(300)
            fingers(ev) { c.send(DeviceKind.TOUCHSCREEN, it) }
            ev.close(); c.unplug()
            c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE, DeviceKind.GAMEPAD))); ready(); input(name)
        }
        check("scanner: a code arrives as digits and Enter") {
            c.unplug(); c.plug(PlugRequest(setOf(DeviceKind.SCANNER))); ready()
            val ev = Events(input("PlugAs PlugAs Scanner")); Thread.sleep(300)
            KeyboardReport.sequence(Layouts.US.layout.type("4006381333931\n").strokes).forEach { c.send(DeviceKind.SCANNER, it); Thread.sleep(25) }
            val got = StringBuilder()
            while (!got.endsWith("\n")) { val (_, code, v) = ev.next(1); if (v == 1) got.append(if (code == 28) "\n" else (code - 1) % 10) }
            expect(got.toString() == "4006381333931\n") { got }; ev.close(); c.unplug()
            c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE, DeviceKind.GAMEPAD))); ready(); input(name)
        }
        check("a computer that stops listening: no key hangs, unplugging works") {
            // The gamepad comes last. What is sent before the computer has set it up is dropped without a notice.
            until("gamepad") { if ("js0" in rd("/proc/bus/input/devices")) true else null }; Thread.sleep(300)
            // Nothing on the computer has the gamepad open now, so the kernel doesn't ask for its reports.
            fun press(i: Int) = c.send(DeviceKind.GAMEPAD, GamepadState(buttons = 1 shl i % 8).report())
            stalls.clear(); repeat(400) { press(it) }
            until("stall notice") { stalls.poll() }
            repeat(5) { press(it) }; Thread.sleep(300)
            val js = rd("/proc/bus/input/devices").split("\n\n").first { "js0" in it }
            val ev = Events(File("/dev/input/" + Regex("event\\d+").find(js)!!.value)); Thread.sleep(3000); ev.close()
            val keys = HashMap<Int, Int>(); ev.q.filter { it.first == 1 }.forEach { keys[it.second] = it.third }
            println("    after the pause: $keys"); expect(keys.values.none { it != 0 }) { "key stuck: $keys" }
            repeat(3000) { press(it) }
            c.unplug()
            expect(udc("g1") == "dummy_udc.0" && clean()) { "not restored" }
            expect(picture("g1") == before) { "g1 changed" }
        }
        check("blank USB drive: create, plug, computer writes a file, unplug") {
            val image = c.createImage("我的 U盘", 64L shl 20); println("    $image " + sh("ls", "-la", image.path))
            expect(c.images().contains(image)) { c.images() }
            c.plug(PlugRequest(setOf(DeviceKind.DISK), DiskImage(image.path, true))); ready()
            val part = until("partition") { File("/dev").listFiles()!!.firstOrNull { it.name.matches(Regex("sd[a-z]1")) } }
            println("    " + sh("/usr/sbin/fsck.vfat", "-n", part.path).replace("\n", " | "))
            File("/tmp/mnt").mkdirs(); sh("mount", "-t", "vfat", part.path, "/tmp/mnt")
            File("/tmp/mnt/hello.txt").writeText("from the computer"); sh("umount", "/tmp/mnt")
            c.unplug()
            c.plug(PlugRequest(setOf(DeviceKind.DISK), DiskImage(image.path, false))); ready()
            val again = until("partition") { File("/dev").listFiles()!!.firstOrNull { it.name.matches(Regex("sd[a-z]1")) } }
            sh("mount", "-t", "vfat", "-o", "ro", again.path, "/tmp/mnt")
            expect(File("/tmp/mnt/hello.txt").readText() == "from the computer") { "content" }
            expect(rd("/sys/block/${again.name.dropLast(1)}/ro") == "1") { "not read-only" }
            sh("umount", "/tmp/mnt"); c.unplug()
        }
        check("ISO as a CD") {
            val iso = File(media, "Download/test.iso"); iso.parentFile.mkdirs()
            iso.writeBytes(ByteArray(2048 * 400) { (it / 2048).toByte() })
            c.plug(PlugRequest(setOf(DeviceKind.CDROM), DiskImage(iso.path, true))); ready()
            val sr = until("cd drive") { File("/dev/sr1").takeIf { it.exists() && runCatching { it.inputStream().use { i -> i.read() } }.getOrDefault(-1) == 0 } }
            expect(sr.readBytes().contentEquals(iso.readBytes())) { "content differs" }; c.unplug()
        }
        check("a CD at the kernel's limit arrives whole, a bigger one is refused first") {
            val iso = File(media, "Download/big.iso")
            RandomAccessFile(iso, "rw").use { it.setLength(Images.CD_SIZES.last) }
            c.plug(PlugRequest(setOf(DeviceKind.CDROM), DiskImage(iso.path, false))); ready()
            val blocks = until("cd size") { rd("/sys/block/sr1/size").toLongOrNull()?.takeIf { it > 0 && runCatching { File("/dev/sr1").inputStream().use { i -> i.read() } }.isSuccess } }
            println("    computer sees $blocks sectors of ${iso.length() / 512}"); expect(rd("/sys/block/sr1/size").toLong() * 512 == iso.length()) { "cut off" }
            c.unplug()
            for (size in listOf(Images.CD_SIZES.last + 2048, Images.CD_SIZES.first - 1)) {
                RandomAccessFile(iso, "rw").use { it.setLength(size) }
                try { c.plug(PlugRequest(setOf(DeviceKind.CDROM), DiskImage(iso.path, false))); expect(false) { "accepted $size" } }
                catch (e: PlugException) { expect(e.code == PlugError.CD_SIZE) { e } }
                expect(udc("g1") == "dummy_udc.0") { "g1 touched" }
            }
            iso.delete()
        }
        check("paths outside shared storage are refused") {
            for (p in listOf("/dev/sda", "/etc/passwd", "$media/../x.img", "$media/Download")) try {
                c.plug(PlugRequest(setOf(DeviceKind.DISK), DiskImage(p, true))); expect(false) { "accepted $p" }
            } catch (e: PlugException) { expect(e.code == PlugError.BAD_IMAGE) { e } }
            java.nio.file.Files.createSymbolicLink(File(media, "Download/evil.img").toPath(), File("/dev/zero").toPath())
            try { c.plug(PlugRequest(setOf(DeviceKind.DISK), DiskImage("$media/Download/evil.img", true))); expect(false) { "accepted link" } }
            catch (e: PlugException) { expect(e.code == PlugError.BAD_IMAGE) { e } }
            expect(udc("g1") == "dummy_udc.0") { "g1 lost" }
        }
        check("serial port carries text both ways") {
            c.plug(PlugRequest(setOf(DeviceKind.SERIAL))); ready()
            val tty = until("ttyACM0") { File("/dev/ttyACM0").takeIf { it.exists() } }
            sh("stty", "-F", tty.path, "raw", "-echo")
            val port = RandomAccessFile(tty, "rw"); Thread.sleep(500)
            c.send(DeviceKind.SERIAL, "to pc\n".toByteArray()); val b = ByteArray(6); port.readFully(b)
            expect(String(b) == "to pc\n") { String(b) }
            port.write("to phone 你好\n".toByteArray()); val got = ByteArrayOutputStream()
            until("serial data") { while (true) { got.write((serial.poll() ?: break).toInt()) }; if (got.toString().endsWith("\n")) true else null }
            println("    phone got: " + got.toString("UTF-8").trim()); expect("你好" in got.toString("UTF-8")) { got }
            port.close(); c.unplug()
        }
        check("MIDI notes arrive") {
            c.plug(PlugRequest(setOf(DeviceKind.MIDI))); ready()
            val host = until("host midi") { File("/dev/snd").listFiles()!!.filter { it.name.startsWith("midiC") }.firstOrNull { f ->
                val card = Regex("C(\\d+)").find(f.name)!!.groupValues[1]; rd("/proc/asound/card$card/usbid") == "1d6b:0104" } }
            val got = LinkedBlockingQueue<Int>()
            val ch = FileInputStream(host); thread(isDaemon = true) { try { while (true) got.add(ch.read()) } catch (_: IOException) {} }
            Thread.sleep(500); c.send(DeviceKind.MIDI, Midi.noteOn(60)); val note = (0..2).map { got.poll(10, TimeUnit.SECONDS) }
            expect(note == listOf(0x90, 60, 100)) { note }; c.unplug(); ch.close()
        }
        check("a combination the controller can't carry goes back by itself") {
            val all = setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE, DeviceKind.GAMEPAD, DeviceKind.DISK, DeviceKind.SERIAL, DeviceKind.MIDI)
            val img = c.images().first { it.path.endsWith("img") }.path
            try { c.plug(PlugRequest(all, DiskImage(img, false))); ready(); println("    all six fit at once"); c.unplug() }
            catch (e: PlugException) { println("    refused: ${e.message}") }
            expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }
        }
        check("the kernel refuses our gadget: the phone's own one comes straight back") {
            val paths = Paths(state = File(work, "state2"), media = media); val journal = Journal(paths.state)
            val direct = GadgetController(paths, journal, Scanner(paths, journal) { l -> println("    $l") }.apply { scan(agreed = true) }, { "" }, RootHelper.Companion::run,
                // The one moment between building and switching: break the gadget on purpose.
                { ours, system, udc -> File(ours, "configs/c.1/hid.keyboard").delete(); Watchdog.start(ours, system, udc) }, { println("    $it") })
            try { direct.plug(PlugRequest(setOf(DeviceKind.KEYBOARD))); expect(false) { "was accepted" } }
            catch (e: PlugException) { println("    ${e.message}"); expect(e.code == PlugError.BIND_FAILED) { e } }
            expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }
        }
        check("someone else grabs the port: PlugAs steps back and the phone gets it later") {
            val rival = File(config, "rival"); File(rival, "functions/acm.r").mkdirs(); File(rival, "configs/c.1").mkdirs()
            java.nio.file.Files.createSymbolicLink(File(rival, "configs/c.1/f").toPath(), File(rival, "functions/acm.r").toPath())
            var on = true
            val t = thread { while (on) { if (runCatching { File(rival, "UDC").writeText("dummy_udc.0\n") }.isSuccess) { Thread.sleep(900); break } } }
            try { c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD))); on = false; println("    rival lost the race"); t.join(); c.unplug() }
            catch (e: PlugException) { println("    ${e.message}"); t.join(); File(rival, "UDC").writeText("\n")
                expect(e.code == PlugError.BIND_FAILED || e.code == PlugError.RESTORE_INCOMPLETE) { e }
                if (e.code == PlugError.RESTORE_INCOMPLETE) c.recover() }
            GadgetFs.dismantle(rival); rival.delete()
            until("g1 back") { if (udc("g1") == "dummy_udc.0") true else null }
            expect(picture("g1") == before && clean()) { "not restored" }
        }
        check("a read that waits for ever can still be ended (older kernels)") {
            val old = File(config, "old"); val f = File(old, "functions/hid.k"); f.mkdirs(); File(old, "configs/c.1").mkdirs()
            File(f, "report_length").writeText("8\n"); File(f, "protocol").writeText("1\n"); File(f, "report_desc").writeBytes(HidDescriptors.KEYBOARD)
            java.nio.file.Files.createSymbolicLink(File(old, "configs/c.1/k").toPath(), f.toPath())
            File(config, "g1/UDC").writeText("\n"); File(old, "UDC").writeText("dummy_udc.0\n")
            val ch = FileChannel.open(until("node") { File("/dev/hidg" + rd("$f/dev").substringAfter(':')).takeIf { it.exists() } }.toPath(), StandardOpenOption.READ)
            var ended = false; val t = thread { try { while (ch.read(ByteBuffer.allocate(64)) >= 0) Unit } catch (_: IOException) {}; ended = true }
            Thread.sleep(1000); expect(!ended) { "did not wait" }
            File(old, "UDC").writeText("\n"); Thread.sleep(300); println("    ended by disconnecting alone: $ended")
            ch.close(); t.join(2000); expect(ended) { "reader stuck" }
            expect(GadgetFs.dismantle(old).isEmpty()) { "left over" }; old.delete(); File(config, "g1/UDC").writeText("dummy_udc.0\n")
        }
        check("Android emptied its gadget meanwhile: PlugAs asks Android to set it up again") {
            c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD))); ready()
            File(config, "g1/configs/b.1/f1").delete(); c.unplug()
            expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }
            c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD))); ready()
            File(config, "g1/configs/b.1/f1").delete(); process.destroyForcibly(); until("watchdog", 20000) { if (udc("g1") == "dummy_udc.0") true else null }
            c = start()
        }
        check("something nobody thought of goes wrong halfway: the port comes back") {
            fun broken(exec: Exec, dog: (File, File?, String) -> Watchdog) =
                Journal(state).let { GadgetController(Paths(state = state, media = media), it, Scanner(Paths(state = state, media = media), it) {}, { "" }, exec, dog) { l -> println("    log: $l") } }
            for (g in listOf(
                broken({ throw IllegalStateException("surprise") }, Watchdog::start),
                broken({ "" }, { _, _, _ -> throw IOException("no shell") }),
            )) {
                val e = runCatching { g.plug(PlugRequest(setOf(DeviceKind.SERIAL))) }.exceptionOrNull()
                println("    $e"); expect(e is PlugException) { "$e" }
                expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }
                expect(!File(state, "session").exists()) { "looks like a crash" }
            }
        }
        check("ten quick switches in a row") {
            repeat(10) { c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE))); c.send(DeviceKind.KEYBOARD, KeyboardReport.press(0, 4)); c.unplug() }
            expect(udc("g1") == "dummy_udc.0" && picture("g1") == before) { "not restored" }
        }
        check("a trial ends by itself and gives the port back") {
            c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD), trialSeconds = 4)); ready()
            val note = trials.poll(12, TimeUnit.SECONDS); expect(note == "restored") { "$note" }
            expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }
            c.unplug() // The app may still ask, which has to be harmless.
        }
        check("a device that is kept outlives its trial") {
            c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD), trialSeconds = 3)); ready(); c.keep(); Thread.sleep(5000)
            expect(trials.isEmpty() && udc("plugas") == "dummy_udc.0") { "gone: $trials" }; c.unplug()
            expect(udc("g1") == "dummy_udc.0" && clean()) { "not restored" }
        }
        check("trials that end in the same moment as other requests") {
            repeat(4) { i -> c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD), trialSeconds = 1)); Thread.sleep(700L + 150 * i); c.unplug() }
            trials.clear(); expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }
        }
        check("the self-check passes and leaves the phone as it was") {
            val r = c.check(DeviceKind.MOUSE); println("    " + r.text().replace("\n", "\n    "))
            expect(r.passed && r.lines.all { it.result == CheckResult.PASSED } && r.lines.size == 6) { r }
            expect(udc("g1") == "dummy_udc.0" && picture("g1") == before && clean()) { "not restored" }
            expect(c.scan().facts["sys.usb.state"] == "mtp,adb") { "facts" }
        }
        check("the app dies during a trial") {
            c.plug(PlugRequest(setOf(DeviceKind.MOUSE), trialSeconds = 60)); ready(); c.close()
            until("restored") { if (udc("g1") == "dummy_udc.0" && clean()) true else null }; c = start()
        }
        check("the app disappears: the helper gives the port back") {
            c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD))); ready(); c.close()
            until("restored") { if (udc("g1") == "dummy_udc.0" && clean()) true else null }
            expect(process.waitFor(5, TimeUnit.SECONDS)) { "helper still running" }
        }
        check("the helper is killed: the watchdog gives the port back") {
            c = start(); c.plug(PlugRequest(setOf(DeviceKind.KEYBOARD, DeviceKind.SERIAL))); ready(); process.destroyForcibly()
            until("restored") { if (udc("g1") == "dummy_udc.0" && clean()) true else null }
            Thread.sleep(1000); expect(picture("g1") == before) { "g1 changed" }
        }
        ProtectionLab.run(before)
        check("leftovers of a dead session are cleared") {
            File(config, "g1/UDC").writeText("\n"); File(config, "plugas/functions/hid.keyboard").mkdirs(); File(config, "plugas/configs/c.1").mkdirs()
            c = start(); c.scan(); expect(udc("g1") == "dummy_udc.0" && clean()) { "not restored" }
        }
        check("kernel log is clean") {
            val bad = sh("dmesg").lines().filter { Regex("BUG|Oops|WARNING|use-after-free|Call Trace|hung").containsMatchIn(it) }
            expect(bad.isEmpty()) { bad }
        }
        c.close()
        end()
    }
    fun end() = println(if (failed == 0) "LAB: ALL PASSED" else "LAB: $failed FAILED")
    private fun ry() = 0
}
