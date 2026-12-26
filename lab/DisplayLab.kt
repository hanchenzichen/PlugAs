// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.core.screen.ScreenSize
import app.plugas.core.screen.UsbDisplay
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.clean
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.picture
import app.plugas.lab.LabTest.rd
import app.plugas.lab.LabTest.udc
import app.plugas.lab.LabTest.until
import java.io.File
import java.io.RandomAccessFile
import java.util.Random
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The phone as a screen on the cable, with Linux's own driver for such screens (CONFIG_DRM_GUD) at the other end. */
object DisplayLab {
    @Volatile private var display: UsbDisplay? = null

    /** A phone that does nothing for a while. */
    @Volatile private var asleep = false
    fun hear(data: ByteArray) { while (asleep) Thread.sleep(10); display?.heard(data) }

    private fun card() = File("/sys/class/drm").listFiles().orEmpty().firstOrNull { it.name.matches(Regex("card\\d+-.*")) && File(it, "status").exists() }
    private fun frame() = display?.let { d -> synchronized(d.lock) { d.frame?.let { Triple(it.width, it.height, it.dots.copyOf()) } } }

    /** What programs without a desktop draw on. */
    private class Board : AutoCloseable {
        private val name = until("a board to draw on") { File("/sys/class/graphics").listFiles().orEmpty().firstOrNull { it.name.matches(Regex("fb\\d+")) && File("/dev/${it.name}").exists() }?.name }
        val stride = rd("/sys/class/graphics/$name/stride").toInt()
        val bits = rd("/sys/class/graphics/$name/bits_per_pixel").toInt()
        private val f = RandomAccessFile("/dev/$name", "rw")
        fun draw(line: Int, data: ByteArray) { f.seek(line.toLong() * stride); f.write(data) }
        override fun close() = f.close()
    }

    fun run(before: String) {
        lateinit var c: HelperClient
        val changes = LinkedBlockingQueue<Int>()
        /** Newer kernels leave it out. Its cursor would blink into every picture. */
        fun noConsole() { File("/sys/class/vtconsole").listFiles().orEmpty().filter { "frame buffer" in rd("$it/name") }.forEach { File(it, "bind").writeText("0") } }
        fun plug(vararg more: DeviceKind) {
            display?.close()
            display = UsbDisplay({ println("    log: $it") }, { c.send(DeviceKind.DISPLAY, it) }) { changes.add(1) }
            c.plug(PlugRequest(setOf(DeviceKind.DISPLAY, *more), panel = ScreenSize(2400, 1080, 60))); LabTest.ready()
            until("the screen") { card() }; until("its board") { File("/dev/fb0").takeIf { it.exists() } }; noConsole()
        }
        fun sure() { asleep = false; if (udc("plugas").isEmpty()) plug() }
        /** Draws noise, which can't be packed, on some lines, and waits until the phone shows the same. */
        fun same(b: Board, r: Random, from: Int = 0, lines: Int? = null) {
            val (w, h, _) = until("a picture") { frame() }; val n = lines ?: h
            // Some kernels give programs without a desktop full colours. The phone gets the upper bits of them.
            val wide = b.bits == 32; expect((wide || b.bits == 16) && b.stride == w * b.bits / 8) { "${b.bits} ${b.stride}" }
            val drawn = ByteArray(b.stride * n).also { r.nextBytes(it) }; b.draw(from, drawn)
            val data = if (!wide) drawn else ByteArray(w * 2 * n) { i -> val (blue, green, red) = (0..2).map { drawn[i / 2 * 4 + it].toInt() and 0xFF }; val v = (red shr 3 shl 11) or (green shr 2 shl 5) or (blue shr 3); (if (i % 2 == 0) v else v shr 8).toByte() }
            try { until("the same picture") { val now = frame()!!; if ((0 until n).all { y -> (0 until w * 2).all { now.third[(from + y) * w * 2 + it] == data[y * w * 2 + it] } }) true else null } } catch (e: AssertionError) {
                val now = frame()!!; val wrong = (0 until n).filter { y -> (0 until w * 2).any { now.third.getOrNull((from + y) * w * 2 + it) != data[y * w * 2 + it] } }
                println("    ${now.first}x${now.second}, asked for lines $from to ${from + n}, wrong: ${wrong.size}, ${wrong.take(5)} to ${wrong.lastOrNull()}, ${display!!.drawn} pieces"); throw e
            }
        }
        fun modetest(size: String): Process {
            val id = until("its number") { Regex("(?m)^(\\d+)\\t\\d+\\tconnected").find(KeyLab.tool("modetest", "-M", "gud", "-c").second)?.groupValues?.get(1) }
            return ProcessBuilder("modetest", "-M", "gud", "-s", "$id:$size@RG16", "-F", "smpte").redirectErrorStream(true).redirectOutput(File("/tmp/modetest")).start()
        }
        check("helper starts") { c = LabTest.start(); println("    " + c.scan().probes["ffs"]) }
        check("the computer finds a screen of the phone's own shape") {
            plug(); val s = card()!!; until("connected") { if (rd("$s/status") == "connected") true else null }
            // What a desktop is told. Until someone asks, the kernel only lists what fits its own small console.
            val modes = Regex("(?m)^\\s+#\\d+ (\\d+x\\d+) ").findAll(KeyLab.tool("modetest", "-M", "gud", "-c").second).map { it.groupValues[1] }.toList(); println("    ${s.name}: $modes"); expect(modes[0] == "1920x864" && "864x1920" in modes && "1920x1080" in modes) { modes }
        }
        check("someone else's test picture has the right colours in the right places") {
            sure(); for (size in listOf("1920x864", "1280x720", "864x1920")) {
                val p = modetest(size); val (w, h) = size.split("x").map { it.toInt() }
                val f = until("$size, ${rd("/tmp/modetest")}") { frame()?.takeIf { it.first == w && it.second == h && it.third.any { b -> b.toInt() != 0 } } }; Thread.sleep(500)
                val now = frame()!!; fun dot(x: Int, y: Int) = ((now.third[(y * w + x) * 2].toInt() and 0xFF) or ((now.third[(y * w + x) * 2 + 1].toInt() and 0xFF) shl 8)).let { listOf(it shr 11, it shr 5 and 63, it and 31) }
                // Seven bars: grey, yellow, cyan, green, magenta, red, blue
                val bars = (0..6).map { dot(w * (2 * it + 1) / 14, h / 3) }; println("    $size $bars, ${f.first}")
                expect(bars == listOf(listOf(24, 48, 24), listOf(24, 48, 0), listOf(0, 48, 24), listOf(0, 48, 0), listOf(24, 0, 24), listOf(24, 0, 0), listOf(0, 0, 24))) { bars }
                p.outputStream.write('\n'.code); p.outputStream.flush(); p.outputStream.close(); if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly()
            }
        }
        check("every dot arrives, whole pictures and single lines") {
            // Not a single line: of exactly one, the kernel's own drawing board (/dev/fb0) forgets to tell the driver.
            // The console takes the screen back a moment after the last program has left it.
            sure(); until("the console") { frame()?.takeIf { it.first == 1920 && it.second == 864 } }; Board().use { b -> val r = Random(1); repeat(5) { same(b, r) }; repeat(30) { same(b, r, r.nextInt(800), 2 + r.nextInt(60)) } }
        }
        check("how fast") {
            sure(); Board().use { b ->
                val (w, h, _) = frame()!!; val r = Random(2); val noise = ByteArray(b.stride * h).also { r.nextBytes(it) }; val plain = ByteArray(b.stride * h)
                for ((name, two) in listOf("noise" to noise, "plain" to plain)) {
                    val from = display!!.drawn; val t = System.nanoTime(); var n = 0
                    while (System.nanoTime() - t < 5_000_000_000) { two[(n % 100) * 2] = n.toByte(); b.draw(0, two); n++ }
                    println("    $name: ${(display!!.drawn - from) / 5.0} pieces a second of $w x $h, the computer drew $n")
                }
                same(b, r)
            }
        }
        check("a phone that sleeps for 8 seconds: the computer goes on, and then the picture is right") {
            sure(); Board().use { b -> val r = Random(3); same(b, r); asleep = true; val (_, h, _) = frame()!!; repeat(4) { b.draw(0, ByteArray(b.stride * h).also { r.nextBytes(it) }); Thread.sleep(2000) }; asleep = false; same(b, r); same(b, r, 100, 10) }
        }
        check("nonsense orders and data that nobody announced: refused, and then it works as before") {
            sure(); val part = until("interface") { File("/sys/bus/usb/devices").listFiles()!!.firstOrNull { rd("$it/bInterfaceClass") == "ff" } }
            val end0 = PrintLab.pipeOf("out", "ff"); val driver = File("/sys/bus/usb/drivers/gud"); File(driver, "unbind").writeText(part.name)
            val dev = File(part, "..").canonicalFile.let { "/dev/bus/usb/%03d/%03d".format(rd("$it/busnum").toInt(), rd("$it/devnum").toInt()) }
            val (end, said) = KeyLab.tool("python3", "-I", "-c", """
import fcntl, ctypes, sys, struct, random
class C(ctypes.Structure): _fields_ = [('t', ctypes.c_uint8), ('r', ctypes.c_uint8), ('v', ctypes.c_uint16), ('i', ctypes.c_uint16), ('l', ctypes.c_uint16), ('o', ctypes.c_uint32), ('d', ctypes.c_void_p)]
class B(ctypes.Structure): _fields_ = [('e', ctypes.c_uint), ('l', ctypes.c_uint), ('o', ctypes.c_uint), ('d', ctypes.c_void_p)]
f = open(sys.argv[1], 'r+b', buffering=0); fcntl.ioctl(f, 0x8004550F, struct.pack('I', 0))
def ask(r, n): 
    b = ctypes.create_string_buffer(max(n, 1)); k = fcntl.ioctl(f, 0xC0185500, C(0xC1, r, 0, 0, n, 2000, ctypes.addressof(b))); return b.raw[:k]
def tell(r, d):
    b = ctypes.create_string_buffer(d, len(d) + 1); return fcntl.ioctl(f, 0xC0185500, C(0x41, r, 0, 0, len(d), 2000, ctypes.addressof(b)))
def bulk(d, t=300):
    b = ctypes.create_string_buffer(d, len(d)); return fcntl.ioctl(f, 0xC0185502, B(int(sys.argv[2], 16), len(d), t, ctypes.addressof(b)))
rnd = random.Random(4); refused = 0; no = 0
for i in range(120):
    try:
        r = rnd.choice([0x60, 0x61, 0x62, 0x63, 0x64, 9, 0xFF]); tell(r, bytes(rnd.randrange(256) for _ in range(rnd.choice([0, 1, 24, 25, 26, 60, 700]))))
        if ask(0, 1) != b'\0': refused += 1
    except OSError: no += 1
print('refused', refused, 'stalled', no)
def buffer(x, y, w, h, n, c=0, k=0): return struct.pack('<IIIIIBI', x, y, w, h, n, c, k)
for d in [buffer(0, 0, 8, 8, 129), buffer(0, 0, 60000, 60000, 4), buffer(0, 0, 8, 8, 128, 1, 0)]:
    tell(0x60, d); assert ask(0, 1) == b'\x04', d
# Too little, then the next order; packed bytes that mean nothing
tell(0x60, buffer(0, 0, 640, 480, 614400)); assert ask(0, 1) == b'\0'; bulk(bytes(5120)); 
tell(0x60, buffer(0, 0, 8, 8, 128, 1, 100)); assert ask(0, 1) == b'\0'; bulk(bytes([255] * 100)); print('done')
for i in range(20):
    try: bulk(bytes(rnd.randrange(256) for _ in range(rnd.choice([1, 512, 513, 5000]))))
    except OSError: pass
""", dev, end0); println("    " + said.trim().replace("\n", "\n    ")); expect(end == 0 && "done" in said) { said }
            File(driver, "bind").writeText(part.name); until("the screen again") { card() }; until("its board") { File("/dev/fb0").takeIf { it.exists() } }; noConsole(); Board().use { b -> same(b, Random(5)); same(b, Random(6), 7, 3) }
        }
        check("pulled out in the middle of a flood, three times: the phone is itself again, and the next time works") {
            repeat(3) { n ->
                sure(); val b = Board(); val r = Random(7); same(b, r); var going = true
                val flood = thread(isDaemon = true) { runCatching { val d = ByteArray(b.stride * 800).also { r.nextBytes(it) }; while (going) b.draw(0, d) } }
                Thread.sleep(300L + 100 * n); c.unplug(); expect(until("back") { udc("g1").takeIf { it.isNotEmpty() } } == "dummy_udc.0") { udc("g1") }; going = false; flood.join(20000); runCatching { b.close() }
                expect(!File("/dev/plugas-display").exists() && "plugas" !in rd("/proc/mounts")) { rd("/proc/mounts") }; until("nothing shown") { if (frame() == null) true else null }
                until("the computer has noticed") { if (card() == null) true else null }; Unit
            }
            plug(); Board().use { same(it, Random(8)) }
        }
        check("with a touch screen: both work") {
            c.unplug(); until("gone") { if (card() == null) true else null }; plug(DeviceKind.TOUCHSCREEN); val ev = LabTest.Events(LabTest.input("PlugAs PlugAs Touch+Screen")); Thread.sleep(500); ev.q.clear()
            Board().use { b -> same(b, Random(9)); LabTest.fingers(ev) { c.send(DeviceKind.TOUCHSCREEN, it) }; same(b, Random(10)) }; ev.close()
        }
        check("a real desktop on it, and a finger draws where it points") {
            if (udc("plugas").isNotEmpty()) { c.unplug(); until("gone") { if (card() == null) true else null } }
            File("/run/udev").mkdirs(); File("/tmp/xdg").mkdirs(); LabTest.sh("chmod", "700", "/tmp/xdg")
            val running = ArrayList<Process>()
            fun go(name: String, vararg what: String, env: Map<String, String> = emptyMap()) = ProcessBuilder(*what).redirectErrorStream(true).redirectOutput(File("/tmp/$name.log")).apply { environment().putAll(mapOf("XDG_RUNTIME_DIR" to "/tmp/xdg", "HOME" to "/tmp") + env) }.start().also { running.add(it) }
            try {
                go("udevd", "/usr/lib/systemd/systemd-udevd"); Thread.sleep(1500)
                plug(DeviceKind.TOUCHSCREEN); LabTest.input("PlugAs PlugAs Touch+Screen"); LabTest.sh("udevadm", "trigger"); LabTest.sh("udevadm", "settle", "-t", "10")
                go("seatd", "seatd", "-g", "root"); Thread.sleep(500)
                // One program at a time, in the middle: where the window is has to be known.
                go("weston", "weston", "--backend=drm", "--renderer=pixman", "--shell=kiosk-shell.so", "--no-config", "--idle-time=0", "--socket=lab", "--continue-without-input", env = mapOf("LIBSEAT_BACKEND" to "seatd"))
                until("the desktop", 40000) { File("/tmp/xdg/lab").takeIf { it.exists() } }
                go("touch", "weston-simple-touch", env = mapOf("WAYLAND_DISPLAY" to "lab")); Thread.sleep(6000)
                val before = frame()!!; expect(before.first == 1920 && before.second == 864) { "${before.first}" }
                val t = TouchState(); fun at(v: Int, of: Int) = v * HidDescriptors.TOUCH_MAX / of
                t.down(1, at(800, 1920), at(300, 864)); c.send(DeviceKind.TOUCHSCREEN, t.report(0))
                for (i in 1..30) { t.move(1, at(800 + 10 * i, 1920), at(300 + 5 * i, 864)); c.send(DeviceKind.TOUCHSCREEN, t.report(10L * i)); Thread.sleep(30) }
                c.send(DeviceKind.TOUCHSCREEN, t.up(1, 400)!!); Thread.sleep(2000)
                val after = frame()!!.third; val changed = (0 until 1920 * 864).filter { after[it * 2] != before.third[it * 2] || after[it * 2 + 1] != before.third[it * 2 + 1] }.map { it % 1920 to it / 1920 }
                println("    ${changed.size} dots changed, from ${changed.minByOrNull { it.first }} to ${changed.maxByOrNull { it.first }}")
                // The line that was drawn, and nothing far from it
                expect(changed.size > 300 && changed.all { (x, y) -> kotlin.math.abs(y - (300 + (x - 800) / 2)) <= 12 && x in 790..1112 }) { changed.take(5) }
                expect(changed.minOf { it.first } < 830 && changed.maxOf { it.first } > 1070) { "only a part" }
            } catch (e: Throwable) {
                println(File("/tmp/weston.log").takeIf { it.exists() }?.readLines()?.takeLast(25)?.joinToString("\n") { "    $it" }); throw e
            } finally {
                running.reversed().forEach { it.destroy(); it.waitFor(5, TimeUnit.SECONDS) }
            }
        }
        check("the helper is killed: the phone gets its USB back, and the next start clears up") {
            LabTest.process.destroyForcibly().waitFor(); until("back by itself", 30000) { if (udc("g1") == "dummy_udc.0") true else null }
            c = LabTest.start(); c.recover(); expect(clean() && "functionfs" !in rd("/proc/mounts")) { "not clean" }; plug(); Board().use { same(it, Random(11)) }
        }
        check("and everything of the phone's is as before") { c.close(); until("back") { if (udc("g1") == "dummy_udc.0") true else null }; expect(picture("g1") == before && clean()) { "changed" } }
    }
}
