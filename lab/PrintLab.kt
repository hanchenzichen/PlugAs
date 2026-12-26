// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.core.print.*
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.clean
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.picture
import app.plugas.lab.LabTest.rd
import app.plugas.lab.LabTest.udc
import app.plugas.lab.LabTest.until
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The printer against what Linux computers print with: ipp-usb, CUPS and its own test program. */
object PrintLab : IppServer.Listener {
    private var printer: UsbPrinter? = null
    fun hear(data: ByteArray) { printer?.heard(data) }

    private val folder = File("/tmp/prints")
    private val told = LinkedBlockingQueue<String>()
    @Volatile private var last: File? = null
    @Volatile private var pages: Int? = null
    override fun onPrinting(name: String) { println("    printing $name"); told.add("printing") }
    override fun onPrinted(name: String, file: File, pages: Int?) { println("    printed $name, ${file.length()} bytes, $pages"); last = file; this.pages = pages; told.add("printed") }
    override fun onFailed(name: String, why: IppServer.Failure) { println("    failed $name $why"); told.add("failed $why") }
    override fun onIdle() {}
    private fun next(seconds: Long = 60) = told.poll(seconds, TimeUnit.SECONDS) ?: throw AssertionError("nothing was printed")
    private fun printed(seconds: Long = 60): File { while (true) { val t = next(seconds); if (t == "printed") return last!!; expect(t == "printing") { t } } }

    private fun tool(vararg command: String, seconds: Long = 60) = KeyLab.tool(*command, seconds = seconds)
    private fun good(vararg command: String, seconds: Long = 60) = tool(*command, seconds = seconds).let { (end, text) -> expect(end == 0) { "${command.toList()} ended with $end: ${text.takeLast(1500)}" }; text }

    /** The computer's programs want to write in places that the test machine shows read-only. */
    private fun prepare() {
        LabTest.sh("mount", "-t", "tmpfs", "var", "/var")
        for (d in listOf("/var/log/cups", "/var/spool/cups/tmp", "/var/cache/cups", "/var/lib/cups", "/run/cups", "/tmp/cups", "/tmp/usbconf", "/var/ipp-usb", "/var/lock", "/tmp/prints")) File(d).mkdirs()
        File("/tmp/cups/cupsd.conf").writeText("LogLevel debug\nListen localhost:631\nListen /run/cups/cups.sock\nWebInterface No\n<Location />\nOrder allow,deny\nAllow all\n</Location>\n<Policy default>\n<Limit All>\nOrder deny,allow\n</Limit>\n</Policy>\n")
        File("/tmp/cups/cups-files.conf").writeText("SystemGroup root\nServerRoot /tmp/cups\nAccessLog stderr\nErrorLog /tmp/cups/error\nPageLog /tmp/cups/page\nSandboxing relaxed\n")
        File("/tmp/usbconf/ipp-usb.conf").writeText(File("/etc/ipp-usb/ipp-usb.conf").readText().replace("dns-sd = enable ", "dns-sd = disable ").replace(Regex("ipv6 = enable "), "ipv6 = disable ").replace(Regex("(?m)^  all = \\*.*$"), ""))
        LabTest.sh("mount", "--bind", "/tmp/usbconf", "/etc/ipp-usb")
    }

    private var bridge: Process? = null
    /** Starts the computer's program for such printers and finds out where it offers this one. */
    private fun connect(): String {
        bridge?.destroy(); bridge?.waitFor()
        // Without the service that tells programs about new devices, it has to be there before the program starts.
        until("both interfaces") { File("/sys/bus/usb/devices").listFiles()!!.count { rd("$it/bInterfaceClass") == "07" }.takeIf { it == 2 } }
        bridge = ProcessBuilder("ipp-usb", "standalone").redirectErrorStream(true).redirectOutput(File("/tmp/ipp-usb.log")).start()
        return try { offered() } catch (e: AssertionError) {
            println(File("/var/log/ipp-usb").listFiles().orEmpty().joinToString("\n") { f -> f.path + "\n" + f.readText().takeLast(2500) }.lines().joinToString("\n") { "    $it" }); throw e
        }
    }
    private fun offered(): String = until("ipp-usb offers the printer", 30000) {
        rd("/proc/net/tcp").lines().drop(1).map { it.trim().split(Regex("\\s+")) }.firstOrNull { it[3] == "0A" && it[1].substringAfter(':').toInt(16) in 60000..65535 }?.let { it[1].substringAfter(':').toInt(16) }
    }.let { port ->
        // The door is there a moment before anyone is behind it.
        until("ipp-usb answers", 30000) {
            runCatching {
                java.net.Socket("localhost", port).use { s ->
                    s.soTimeout = 10000
                    s.getOutputStream().write("GET / HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray())
                    String(s.getInputStream().readBytes()).takeIf { "PlugAs PDF Printer" in it }
                }
            }.getOrNull()
        }
        "localhost:$port"
    }

    private val pageText = List(120) { "Line $it of the test, with some words in it" }.joinToString("\n")
    /** Letters and digits only. This computer's fonts lose their names on the way, and then every letter is 29 off. */
    private fun textOf(pdf: File) = good("pdftotext", "-layout", pdf.path, "-").let { t ->
        fun String.plain() = filter { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' }
        t.plain() + " " + t.map { it + 29 }.joinToString("").plain()
    }
    /** How much two pages differ, each made small and grey, from 0 to 255. */
    private fun apart(a: File, b: File): Double = good("python3", "-I", "-c", """
import subprocess, sys
def dots(f):
    d = subprocess.run(['pdftoppm', '-gray', '-r', '40', '-f', '1', '-l', '1', f], capture_output=True, check=True).stdout
    p = d.split(b'\n', 3); w, h = map(int, p[1].split()); return w, h, p[3]
(w, h, x), (v, k, y) = dots(sys.argv[1]), dots(sys.argv[2])
assert abs(w - v) < 3 and abs(h - k) < 3, (w, h, v, k)
# Half a dot to one side changes every single dot of small letters, so squares of 10 by 10 are compared.
def square(d, w, r, c): return sum(sum(d[(r + i) * w + c:(r + i) * w + c + 10]) for i in range(10)) / 100
n = [abs(square(x, w, r, c) - square(y, v, r, c)) for r in range(0, min(h, k) - 10, 10) for c in range(0, min(w, v) - 10, 10)]
print(sum(n) / len(n), min(x), max(x))
""", a.path, b.path).trim().also { println("    difference, darkest, brightest: $it") }.split(' ').let { expect(it[1].toInt() < 160) { "an empty page" }; it[0].toDouble() }

    fun run(before: String) {
        lateinit var c: HelperClient
        lateinit var at: String
        prepare()
        val text = File("/tmp/page.txt").apply { writeText(pageText) }
        fun plug(vararg more: DeviceKind) {
            printer?.close()
            printer = UsbPrinter(IppServer(folder, "6f0e2c1e-0000-4000-8000-1234567890ab", this, room = { Long.MAX_VALUE }), 2, { println("    log: $it") }) { c.send(DeviceKind.PRINTER, it) }
            c.plug(PlugRequest(setOf(DeviceKind.PRINTER, *more))); LabTest.ready()
        }
        /** Each check stands on its own, whatever became of the one before. */
        fun sure() { told.clear(); if (udc("plugas").isEmpty()) { plug(); at = connect() } }
        check("helper starts") { c = LabTest.start(); println("    " + c.scan().probes["ffs"]) }
        check("the computer finds a printer and asks what it can do") {
            plug()
            val parts = until("its interfaces") { File("/sys/bus/usb/devices").listFiles()!!.filter { rd("$it/bInterfaceClass") == "07" }.takeIf { it.size == 2 } }
            for (p in parts) expect(rd("$p/bInterfaceSubClass") == "01" && rd("$p/bInterfaceProtocol") == "04" && rd("$p/interface") == "PlugAs Printer") { p }
            at = connect(); println("    $at")
            val (end, _) = tool("ipptool", "-tv", "ipp://$at/ipp/print", "get-printer-attributes.test"); if (end != 0) println(File("/var/log").walkTopDown().filter { it.isFile && "ipp-usb" in it.path }.joinToString("\n") { f -> f.path + "\n" + f.readText().takeLast(5000) }.lines().joinToString("\n") { "    $it" })
            val told = good("ipptool", "-tv", "ipp://$at/ipp/print", "get-printer-attributes.test"); expect("[PASS]" in told && "[FAIL]" !in told && "PlugAs" in told) { told }
        }
        check("the old questions of a printer over the control pipe") {
            sure(); bridge!!.destroy(); bridge!!.waitFor()
            val id = good("python3", "-I", "-c", """
import fcntl, ctypes, glob, sys, struct
class C(ctypes.Structure): _fields_ = [('t', ctypes.c_uint8), ('r', ctypes.c_uint8), ('v', ctypes.c_uint16), ('i', ctypes.c_uint16), ('l', ctypes.c_uint16), ('o', ctypes.c_uint32), ('d', ctypes.c_void_p)]
f = open(sys.argv[1], 'r+b', buffering=0)
def ask(t, r, l):
    b = ctypes.create_string_buffer(max(l, 1)); n = fcntl.ioctl(f, 0xC0185500, C(t, r, 0, 0, l, 2000, ctypes.addressof(b))); return b.raw[:n]
print(ask(0xA1, 0, 1000)[2:].decode()); print(ask(0xA1, 1, 1)); ask(0x21, 2, 0)
try: ask(0xA1, 77, 10); print('answered')
except OSError as e: print('refused')
print(ask(0xA1, 0, 5)[2:])
""", device().path); println("    " + id.trim().replace("\n", "\n    "))
            expect("MFG:PlugAs" in id && "b'\\x18'" in id && "refused" in id && "b'MFG'" in id) { id }; at = connect()
        }
        check("Linux prints a text without a driver, and it is the same text") {
            sure()
            val log = File("/tmp/cups/out")
            ProcessBuilder("cupsd", "-f", "-c", "/tmp/cups/cupsd.conf", "-s", "/tmp/cups/cups-files.conf").redirectErrorStream(true).redirectOutput(log).start()
            until("cups") { if (tool("lpstat", "-h", "localhost:631", "-r").second.contains("is running")) true else null }
            good("lpadmin", "-h", "localhost:631", "-p", "plugas", "-E", "-v", "ipp://$at/ipp/print", "-m", "everywhere")
            good("lp", "-h", "localhost:631", "-d", "plugas", "-t", "My letter", text.path)
            val got = try { printed(90) } catch (e: AssertionError) { println(File("/tmp/cups/error").readLines().filter { "Job" in it || "E [" in it }.takeLast(60).joinToString("\n") { "    $it" }); throw e }; val words = textOf(got); expect("Line0ofthetest" in words && "Line119ofthetest" in words) { words.take(500) }
        }
        check("the test that printers without a driver have to pass") {
            sure()
            val pdf = File("/tmp/test.pdf").apply { writeBytes(filter("application/pdf", text)) }
            // The tests want examples beside them that this computer doesn't have.
            LabTest.sh("cp", "-r", "/usr/share/cups/ipptool", "/tmp/ipt"); for (n in listOf("a4.pdf", "letter.pdf", "a4.ps", "letter.ps")) pdf.copyTo(File("/tmp/ipt/document-$n"), true)
            for (n in listOf("color", "gray")) File(System.getProperty("lab.frames") + "/a001.jpg").copyTo(File("/tmp/ipt/$n.jpg"), true)
            val (_, all) = tool("ipptool", "-tI", "-f", pdf.path, "ipp://$at/ipp/print", "/tmp/ipt/ipp-2.0.test", seconds = 150)
            val results = all.lines().filter { "[PASS]" in it || "[FAIL]" in it || "[SKIP]" in it }; println(all.lines().filter { it.isNotBlank() && "[PASS]" !in it }.joinToString("\n") { "    $it" })
            told.clear(); expect(results.count { "[PASS]" in it } > 25 && results.none { "[FAIL]" in it }) { "failed: ${results.count { "[FAIL]" in it }}" }
        }
        check("pages that come as dots: colour and grey") {
            sure()
            // A picture, because this computer loses the letters of a text on the way to dots.
            val pdf = File("/tmp/picture.pdf").apply { writeBytes(filter("application/pdf", File(System.getProperty("lab.frames") + "/a001.jpg"))) }
            for ((n, options) in listOf(listOf("ColorModel=RGB"), listOf("ColorModel=Gray")).withIndex()) {
                val raster = File("/tmp/test$n.pwg").apply { writeBytes(filter("image/pwg-raster", pdf, options)) }; println("    ${raster.length()} bytes of dots")
                good("ipptool", "-t", "-f", raster.path, "ipp://$at/ipp/print", "print-job.test")
                val got = printed(); expect(pages == 1) { pages }; expect("Pages:" in good("pdfinfo", got.path)) { "pdfinfo" }; val far = apart(pdf, got); expect(far < 6) { far }
            }
            // Apple's kind of dots goes the same way, and the unit tests know it. A photo:
            good("ipptool", "-t", "-f", System.getProperty("lab.frames") + "/a001.jpg", "ipp://$at/ipp/print", "print-job.test"); val photo = printed(); println("    " + good("pdfimages", "-list", photo.path).lines().take(3).last()); expect(pages == 1) { pages }
        }
        check("a long document while the phone is slow: nothing is lost") {
            sure()
            val r = java.util.Random(4); val body = ByteArray(24 shl 20).also { r.nextBytes(it); "%PDF-1.4\n".toByteArray().copyInto(it) }
            val big = File("/tmp/big.pdf").apply { writeBytes(body) }
            val since = System.nanoTime(); good("ipptool", "-t", "-T", "200", "-f", big.path, "ipp://$at/ipp/print", "print-job.test", seconds = 200)
            val got = printed(200); println("    ${24_000 / ((System.nanoTime() - since) / 1_000_000)} MB/s"); expect(got.readBytes().contentEquals(body)) { "not the same" }
        }
        check("the computer starts over in the middle of a page: the next one is whole") {
            sure()
            // Slowly, so that there is a middle
            val slow = ProcessBuilder("python3", "-I", "-c", """
import socket, sys, time
s = socket.create_connection(('localhost', int(sys.argv[1]))); ipp = bytes.fromhex('0200000200000001014700126174747269627574 65732d636861727365740005 7574662d38 48001b617474726962757465732d6e61747572616c2d6c616e67756167650002656e 45000b7072696e7465722d757269 0019 6970703a2f2f6c6f63616c686f73742f69 70702f7072696e74 03'.replace(' ', ''))
s.sendall(b'POST /ipp/print HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/ipp\r\nContent-Length: 9000000\r\n\r\n' + ipp + b'%PDF-')
while True: s.sendall(bytes(20000)); time.sleep(0.05)
""", at.substringAfter(':')).redirectErrorStream(true).start()
            expect(next() == "printing") { "not begun" }; Thread.sleep(500)
            good("python3", "-I", "-c", "import fcntl, sys; fcntl.ioctl(open(sys.argv[1], 'wb'), 0x5514, 0)", device().path)
            val end = next(20); expect(end.startsWith("failed")) { end }; slow.destroy()
            LabTest.ready(); at = connect(); told.clear()
            good("ipptool", "-t", "-f", "/tmp/test.pdf", "ipp://$at/ipp/print", "print-job.test"); expect("Line0" in textOf(printed())) { "text" }
        }
        check("nonsense instead of a question: refused, and then it works as before") {
            sure()
            bridge!!.destroy(); bridge!!.waitFor()
            val said = good("python3", "-I", "-c", """
import fcntl, ctypes, struct, sys, os, time
f = open(sys.argv[1], 'r+b', buffering=0)
class B(ctypes.Structure): _fields_ = [('e', ctypes.c_uint), ('l', ctypes.c_uint), ('t', ctypes.c_uint), ('d', ctypes.c_void_p)]
def bulk(e, data, n=0):
    b = ctypes.create_string_buffer(data, len(data)) if data else ctypes.create_string_buffer(n)
    k = fcntl.ioctl(f, 0xC0185502, B(e, len(data) or n, 5000, ctypes.addressof(b))); return k if data else b.raw[:k]
fcntl.ioctl(f, 0x8004550F, struct.pack('I', 0))
out, back = int(sys.argv[2], 16), int(sys.argv[3], 16)
for i in range(30): bulk(out, os.urandom(1 + i * 700) + b'\n')
print(bulk(back, b'', 16384)[:12]); time.sleep(1.5)
bulk(out, b'GET / HTTP/1.1\r\nHost: x\r\n\r\n'); print(bulk(back, b'', 16384))
""", device().path, pipeOf("out"), pipeOf("in")); println("    " + said.trim().replace("\n", "\n    ")); expect("400" in said && "PlugAs PDF Printer" in said) { said }
        }
        // More than once: whether anyone waits for the other depends on who comes first.
        check("pulled out in the middle: nothing half is kept, and the next time works, three times") { repeat(3) {
                sure(); at = connect(); told.clear()
                thread(isDaemon = true) { runCatching { tool("ipptool", "-t", "-T", "20", "-f", "/tmp/big.pdf", "ipp://$at/ipp/print", "print-job.test") } }
                expect(next() == "printing") { "not begun" }; c.unplug(); printer?.close()
                expect(until("back to the phone's own") { udc("g1").takeIf { it.isNotEmpty() } } == "dummy_udc.0") { udc("g1") }
                expect("functionfs" !in rd("/proc/mounts") && File("/dev").listFiles()!!.none { it.name.startsWith("plugas") }) { "left behind" }
                expect(next().startsWith("failed")) { "half a page counts as printed" }
                until("gone") { folder.listFiles()!!.filter { it.length() > 5 shl 20 && it.length() < 24 shl 20 }.takeIf { it.isEmpty() } }
                told.clear(); plug(); at = connect(); good("ipptool", "-t", "-f", "/tmp/test.pdf", "ipp://$at/ipp/print", "print-job.test"); printed()
        } }
        check("the helper is killed: the phone gets its USB back, and the next start clears up") {
            LabTest.process.destroyForcibly().waitFor()
            until("back by itself", 30000) { if (udc("g1") == "dummy_udc.0") true else null }
            c = LabTest.start(); c.recover(); expect(clean()) { "not clean" }; expect("functionfs" !in rd("/proc/mounts")) { rd("/proc/mounts") }
            told.clear(); plug(); at = connect(); good("ipptool", "-t", "-f", "/tmp/test.pdf", "ipp://$at/ipp/print", "print-job.test"); printed(); c.unplug()
        }
        check("and everything of the phone's is as before") { bridge?.destroy(); c.close(); until("back") { if (udc("g1") == "dummy_udc.0") true else null }; expect(picture("g1") == before && clean()) { "changed" }
            until("no program left") { File("/proc").listFiles()!!.none { it.name[0].isDigit() && "plugwait" in runCatching { rd("$it/cmdline") }.getOrDefault("") }.takeIf { it } }; Unit }
    }

    /** The number of the first pipe that way, in hex. */
    fun pipeOf(way: String, cls: String = "07") = File("/sys/bus/usb/devices").listFiles()!!.first { rd("$it/bInterfaceClass") == cls && rd("$it/bAlternateSetting").trim() == "0" }
        .listFiles()!!.first { it.name.startsWith("ep_") && rd("$it/direction") == way }.let { rd("$it/bEndpointAddress") }

    fun device() = until("the printer on the bus") { File("/sys/bus/usb/devices").listFiles()!!.firstOrNull { rd("$it/product").startsWith("PlugAs") } }
        .let { File("/dev/bus/usb/%03d/%03d".format(rd("$it/busnum").toInt(), rd("$it/devnum").toInt())) }

    /** What the computer's own programs make of a file before they send it to a printer. */
    private fun filter(type: String, from: File, options: List<String> = emptyList()): ByteArray {
        val p = ProcessBuilder(listOf("cupsfilter", "-c", "/tmp/cups/cups-files.conf", "-p", "/tmp/cups/ppd/plugas.ppd", "-m", type) + options.flatMap { listOf("-o", it) } + from.path).redirectError(File("/tmp/filter.log")).start()
        val out = p.inputStream.readBytes(); expect(p.waitFor() == 0 && out.isNotEmpty()) { File("/tmp/filter.log").readLines().filter { "DEBUG" !in it || "exit" in it || "stopped" in it }.joinToString("\n").takeLast(1500) }; return out
    }
}
