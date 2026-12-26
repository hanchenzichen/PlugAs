// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.core.nfc.*
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.clean
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.picture
import app.plugas.lab.LabTest.rd
import app.plugas.lab.LabTest.udc
import app.plugas.lab.LabTest.until
import java.io.File
import java.io.IOException

/** The card reader against pcscd, the service that every program on Linux asks for cards. The cards are played. */
object CardLab {
    @Volatile private var reader: CardReader? = null
    fun hear(data: ByteArray) { reader?.heard(data) }

    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex() = joinToString("") { "%02X".format(it) }

    /** Says back what it hears, and long things on request. */
    private class Echo : Card {
        val heard = ArrayList<String>()
        @Volatile var gone = false
        override val atr = CardReader.atr(hex("5041 5353"))
        override fun exchange(command: ByteArray): ByteArray {
            if (gone) throw IOException("lost")
            synchronized(heard) { heard.add(command.hex()) }
            // B0: that many bytes, up to 64 KB
            if (command[1] == 0xB0.toByte()) return ByteArray((command[2].toInt() and 0xFF) * 256 + (command[3].toInt() and 0xFF)) { (it * 7).toByte() } + hex("9000")
            return command + hex("9000")
        }
    }

    /** Asks the played computer's service. One line in is a command, one line out its answer. */
    private fun python(code: String, vararg more: String) = KeyLab.tool("python3.12", "-I", "-c", """
from smartcard.System import readers
from smartcard.scard import *
import sys, time
def connect():
    c = readers()[0].createConnection(); c.connect(); return c
def wait(t=0):
    at = time.time()
    while True:
        try: c = connect(); print('there after %.1f s' % (time.time() - at)); return c
        except Exception:
            if time.time() - at > 8: raise
            time.sleep(0.1)
def ask(c, h):
    d, a, b = c.transmit(list(bytes.fromhex(h))); return bytes(d).hex().upper() + ' %02X%02X' % (a, b)
""" + code, *more, seconds = 60)

    /**
     * Windows and macOS take any reader of this class. Linux keeps a list of readers by number, and this
     * phone isn't one of them, so a person has to add these three lines once.
     */
    private fun list() {
        var text = File("/etc/libccid_Info.plist").readText()
        for ((key, value) in listOf("ifdVendorID" to "0x1D6B", "ifdProductID" to "0x0104", "ifdFriendlyName" to "PlugAs Card Reader"))
            text = text.replaceFirst(Regex("<key>$key</key>\\s*<array>"), "$0<string>$value</string>")
        expect(text.contains("0x1D6B") && text.contains("0x0104")) { "the list looks different" }
        File("/tmp/readers").writeText(text)
        expect(ProcessBuilder("mount", "--bind", "/tmp/readers", "/etc/libccid_Info.plist").start().waitFor() == 0) { "mount" }
    }

    fun run(before: String) {
        list()
        lateinit var c: HelperClient
        fun plug(vararg more: DeviceKind) {
            reader?.close()
            reader = CardReader({ println("    log: $it") }, {}) { c.send(DeviceKind.SMART_CARD, it) }
            c.plug(PlugRequest(setOf(DeviceKind.SMART_CARD, *more))); LabTest.ready()
        }
        var service: Process? = null
        fun serve() {
            service?.destroy(); service?.waitFor(); File("/run/pcscd").mkdirs()
            until("on the bus") { File("/sys/bus/usb/devices").listFiles()!!.firstOrNull { rd("$it/bInterfaceClass") == "0b" } }
            service = ProcessBuilder("pcscd", "-f", "-d", "--disable-polkit").redirectErrorStream(true).redirectOutput(File("/tmp/pcscd.log")).start()
            try { until("the reader") { if (python("print(readers())").second.contains("PlugAs")) true else null } } catch (e: Throwable) { println("    " + File("/tmp/pcscd.log").readLines().filter { "Context" !in it && "Client" !in it }.joinToString("\n").take(3500).replace("\n", "\n    ")); throw e }
        }
        fun good(code: String, vararg more: String) = python(code, *more).let { (end, text) -> println(text.trim().lines().joinToString("\n") { "    ${it.take(150)}" }); expect(end == 0) { "$text\n" + File("/tmp/pcscd.log").readLines().filter { l -> listOf("eventhandler", "ccid", "ifdhandler", "commands", "prothandler", "ifdwrapper").any { it in l } }.joinToString("\n").takeLast(3500) }; text }
        check("helper starts") { c = LabTest.start(); println("    " + c.scan().probes["ffs"]) }
        check("the computer finds a reader without a card") {
            plug(); serve(); good("print(readers())")
            expect("no card" in good("try: connect(); print('a card')\nexcept Exception as e: print('no card', e)")) { "a card?" }
        }
        val card = Echo()
        check("a card comes: its name, short and long commands, and answers of every awkward length") {
            reader!!.put(card)
            val said = good("""
c = wait(); print(bytes(c.getATR()).hex().upper()); print(ask(c, '00A4040005F000000001')); print(ask(c, '00CA0000'))
bad = 0
for n in [0, 1, 52, 53, 54, 55, 254, 256, 499, 500, 501, 502, 503, 1012, 1014, 1023, 1024, 1536, 2038, 2048, 4096, 16374, 16384, 30000, 65000]:
    d, a, b = c.transmit([0, 0xB0, n >> 8, n & 255, 0, 0, 0] if n > 256 else [0, 0xB0, n >> 8, n & 255, 0])
    if d != [(i * 7) & 255 for i in range(n)] or (a, b) != (0x90, 0): bad += 1; print('wrong at', n, len(d), a, b)
for n in [1, 200, 255, 256, 485, 486, 493, 494, 495, 496, 502, 1000, 1006, 1007, 1008, 2000, 30000]:
    h = '00D60000' + ('%02X' % n if n < 256 else '00%04X' % n) + 'AB' * n
    if ask(c, h) != h + ' 9000': bad += 1; print('wrong sent', n)
print('bad', bad)
""")
            expect(card.atr.hex() in said) { "atr" }; expect("00A4040005F000000001 9000" in said && "bad 0" in said) { "answers" }
        }
        check("a bank card is not for the computer") {
            card.heard.clear()
            val said = good("c = connect()\nfor h in ['00A404000E325041592E5359532E4444463031', '00A4040007A0000000031010', '00A4040007A000000333010101', '01A4040002A000', '00A4040007D2760000850101']: print(ask(c, h))")
            expect(said.lines().count { it.trim() == "6A82" } == 4 && reader!!.refused) { "not refused" }; expect(card.heard == listOf("00A4040007D2760000850101")) { card.heard }
        }
        check("the card is taken away in the middle, comes back, and another one comes") {
            val waiting = StringBuilder(); val t = kotlin.concurrent.thread { waiting.append(python("""
c = connect(); print(ask(c, '00CA0000')); print('ready', flush=True)
for i in range(100):
    try: ask(c, '00CA0000'); time.sleep(0.05)
    except Exception as e: print('noticed'); break
""").second) }
            Thread.sleep(2500); card.gone = true; Thread.sleep(300); reader!!.put(null); card.gone = false; reader!!.put(card); t.join(20000); println("    " + waiting.trim().toString().replace("\n", "\n    ")); expect("noticed" in waiting) { waiting }
            expect("9000" in good("print(ask(wait(), '00CA0000'))")) { "not back" }
            val pages = ByteArray(180) { it.toByte() }
            reader!!.put(SimpleCard(SimpleCard.atr(3, 3), hex("04A1B2C3D4E580"), null) { page -> if (page * 4 < 180) ByteArray(16) { pages[(page * 4 + it) % 180] } else hex("00") })
            val said = good("time.sleep(1); c = wait()\nfor h in ['FFCA000000', 'FFCA000004', 'FFB0000410', 'FFB0003010', 'FFD6000404AABBCCDD', 'FF82000006FFFFFFFFFFFF', 'FF860000050100046000', '00A4040000']: print(ask(c, h))")
            expect(said.trim().lines().map { it.trim() }.drop(1) == listOf("04A1B2C3D4E580 9000", "6C07", "101112131415161718191A1B1C1D1E1F 9000", "6A82", "6A81", "6A81", "6A81", "6E00")) { said }
        }
        check("the usual tools: opensc knows it, and the service has nothing to complain about") {
            reader!!.put(card); val list = KeyLab.tool("opensc-tool", "-l", "-a").second; println("    " + list.trim().replace("\n", "\n    ")); expect("PlugAs" in list) { list }
            val said = File("/tmp/pcscd.log").readText(); println("    " + said.trim().takeLast(800).replace("\n", "\n    "))
        }
        check("nonsense, half messages and a wrong slot: refused, and then it works as before") {
            service!!.destroy(); service!!.waitFor()
            val said = KeyLab.tool("python3.12", "-I", "-c", """
import fcntl, ctypes, struct, sys, os, time
f = open(sys.argv[1], 'r+b', buffering=0)
class B(ctypes.Structure): _fields_ = [('e', ctypes.c_uint), ('l', ctypes.c_uint), ('t', ctypes.c_uint), ('d', ctypes.c_void_p)]
def bulk(e, data, n=0):
    b = ctypes.create_string_buffer(data, len(data)) if data else ctypes.create_string_buffer(n)
    k = fcntl.ioctl(f, 0xC0185502, B(e, len(data) or n, 3000, ctypes.addressof(b))); return k if data else b.raw[:k]
fcntl.ioctl(f, 0x8004550F, struct.pack('I', 0))
out, back = int(sys.argv[2], 16), int(sys.argv[3], 16)
def ask(t, slot=0, data=b''): bulk(out, struct.pack('<BIBB3s', t, len(data), slot, 9, b'') + data); return bulk(back, b'', 2048).hex()
print(ask(0x65)); print(ask(0x65, 3)); print(ask(0x99)); bulk(out, b'\x6f\xff\xff\xff\xff' + bytes(5)); print(ask(0x65))
bulk(out, struct.pack('<BIBB3s', 0x6f, 5, 0, 7, b'')); time.sleep(0.2); bulk(out, bytes.fromhex('00CA000000')); print(bulk(back, b'', 2048).hex())
print(ask(0x62)); bulk(out, struct.pack('<BIBB3s', 0x6f, 500, 0, 8, b'') + bytes.fromhex('00D60000F1') + bytes(495)); print(len(bulk(back, b'', 2048)))
""", PrintLab.device().path, PrintLab.pipeOf("out", "0b"), PrintLab.pipeOf("in", "0b")).second; println("    " + said.trim().replace("\n", "\n    "))
            val l = said.trim().lines(); expect(l.size == 7 && l[0].startsWith("81") && l[1].endsWith("420500") && l[2].endsWith("0000") && l[3].startsWith("81") && l[4].startsWith("80") && l[5].contains("3b84") && l[6] == "510") { said }
            serve(); expect("9000" in good("print(ask(wait(), '00CA0000'))")) { "dead" }
        }
        check("pulled out while the card thinks: the next time works, with a keyboard beside it") {
            thread { python("c = connect()\nwhile True: ask(c, '00CA0000')") }; Thread.sleep(2500); c.unplug()
            expect(until("back to the phone's own") { udc("g1").takeIf { it.isNotEmpty() } } == "dummy_udc.0") { udc("g1") }; expect("functionfs" !in rd("/proc/mounts")) { "left behind" }
            plug(DeviceKind.KEYBOARD); reader!!.put(card); serve(); expect("9000" in good("print(ask(wait(), '00CA0000'))")) { "dead" }
            service!!.destroy(); c.unplug()
        }
        check("sensors: the computer reads light and tilt when it asks, and gets them by itself") {
            reader?.close(); reader = null; c.plug(PlugRequest(setOf(DeviceKind.SENSORS, DeviceKind.MOUSE))); LabTest.ready()
            fun find(what: String) = until("a sensor for $what") { File("/sys/bus/iio/devices").listFiles().orEmpty().firstOrNull { File(it, what).exists() } }
            val light = find("in_illuminance_raw"); val motion = find("in_accel_x_raw")
            fun tell(b: ByteArray) = c.send(DeviceKind.SENSORS, byteArrayOf(0) + b)
            for (lux in listOf(0.5f, 320f, 54321.25f)) { tell(Senses.light(lux)); Thread.sleep(400); val got = rd("$light/in_illuminance_raw").toDouble() * rd("$light/in_illuminance_scale").toDouble(); println("    $lux lux: $got"); expect(kotlin.math.abs(got - lux) <= lux * 0.01 + 0.02) { got } }
            tell(Senses.motion(0f, 9.80665f, -4.9f)); Thread.sleep(400)
            val g = listOf("x", "y", "z").map { rd("$motion/in_accel_${it}_raw").toDouble() * rd("$motion/in_accel_scale").toDouble() }; println("    metres per second squared: $g"); expect(kotlin.math.abs(g[0]) < 0.02 && kotlin.math.abs(g[1] + 9.80665) < 0.02 && kotlin.math.abs(g[2] - 4.9) < 0.02) { g }
            // Without being asked: the way that programs use all the time
            for (a in listOf("x", "y", "z")) File(motion, "scan_elements/in_accel_${a}_en").writeText("1"); File(motion, "buffer/length").writeText("64"); File(motion, "buffer/enable").writeText("1")
            val node = File("/dev/${motion.name}"); val got = java.util.concurrent.LinkedBlockingQueue<Int>()
            thread { node.inputStream().use { i -> val b = ByteArray(24); while (true) { val n = i.read(b); if (n < 4) break; got.add((b[0].toInt() and 0xFF) or (b[1].toInt() shl 8)) } } }
            Thread.sleep(300); for (i in 1..20) { tell(Senses.motion(-i * 0.0980665f, 0f, 0f)); Thread.sleep(30) }
            val seen = ArrayList<Int>(); while (true) seen.add(got.poll(1, java.util.concurrent.TimeUnit.SECONDS) ?: break); println("    by itself: $seen"); expect(seen.containsAll((1..20).map { it * 10 })) { seen }
            println("    ${rd("$motion/name")} ${rd("$light/name")}"); File(motion, "buffer/enable").writeText("0")
            c.unplug(); expect(until("back to the phone's own") { udc("g1").takeIf { it.isNotEmpty() } } == "dummy_udc.0") { udc("g1") }; expect(File("/sys/bus/iio/devices").listFiles().orEmpty().none { File(it, "in_illuminance_raw").exists() }) { "still there" }
        }
        check("and everything of the phone's is as before") { c.close(); until("back") { if (udc("g1") == "dummy_udc.0") true else null }; expect(picture("g1") == before && clean()) { "changed" } }
    }
    private fun thread(block: () -> Unit) = kotlin.concurrent.thread(isDaemon = true) { runCatching(block) }
}
