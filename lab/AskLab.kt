// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import app.plugas.lab.LabTest.check
import app.plugas.lab.LabTest.clean
import app.plugas.lab.LabTest.expect
import app.plugas.lab.LabTest.picture
import app.plugas.lab.LabTest.until
import java.io.File

/**
 * A computer that asks for reports, and a cable that goes in the middle of it. Newer kernels make the
 * computer wait for the answer and give memory back too early when they are unplugged then.
 */
object AskLab {
    private fun raw() = File("/sys/class/hidraw").listFiles().orEmpty().map { "/dev/${it.name}" }.filter { File(it).exists() }
    private fun ask(node: String, number: Int, length: Int) = KeyLab.tool("python3", "-I", "-c", """
import fcntl, sys, time
f = open(sys.argv[1], 'r+b', buffering=0); b = bytearray($length); b[0] = $number; t = time.time()
n = fcntl.ioctl(f, 0xC0004807 | $length << 16, b); print(b[:n].hex(), round((time.time() - t) * 1000))
""", node).second.trim()

    fun run(before: String) {
        lateinit var c: HelperClient
        val newer = File("/proc/sys/kernel/osrelease").readText().substringBefore('.').toInt() >= 7
        check("helper starts") { c = LabTest.start(); c.scan() }
        check("a touch screen says how many fingers it takes, at once") {
            c.plug(PlugRequest(setOf(DeviceKind.TOUCHSCREEN)))
            val node = until("touch screen") { raw().firstOrNull() }; Thread.sleep(300)
            val (hex, millis) = ask(node, HidDescriptors.TOUCH_ID_LIMIT, 2).split(' '); println("    $hex after $millis ms")
            expect(millis.toInt() < 1000) { millis }
            if (newer) expect(hex == "0205") { hex }
            c.unplug()
        }
        check("the cable goes while the computer asks, again and again") {
            for (i in 0 until 20) {
                val kinds = if (i % 2 == 0) setOf(DeviceKind.TOUCHSCREEN) else setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE, DeviceKind.GAMEPAD)
                c.plug(PlugRequest(kinds))
                val asking = kotlin.concurrent.thread(isDaemon = true) {
                    println("    " + KeyLab.tool("python3", "-I", "-c", """
import collections, errno, fcntl, glob, time
end = time.time() + 3; done = collections.Counter()
while time.time() < end:
    for n in glob.glob('/dev/hidraw*'):
        try:
            with open(n, 'r+b', buffering=0) as f:
                for i in range(200):
                    # Reports are asked for and given, as fast as the wire goes.
                    for number in range(3):
                        for request in (0xC0004807 | 8 << 16, 0xC0004806 | 8 << 16):
                            try: fcntl.ioctl(f, request, bytearray([number] + [0] * 7)); done['ok'] += 1
                            except OSError as e:
                                done[errno.errorcode[e.errno]] += 1
                                if e.errno in (errno.EIO, errno.ENODEV): raise
        except OSError: pass
print(dict(done))
""", seconds = 60).second.trim())
                }
                Thread.sleep(200L + 137 * i); c.unplug(); asking.join()
            }
        }
        check("and everything of the phone's is as before") {
            expect(clean()) { "leftovers" }; expect(picture("g1") == before) { "changed" }; c.close()
        }
    }
}
