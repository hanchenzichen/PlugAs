// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * A tiny separate process that gives the phone its USB port back if the root helper dies, however
 * that happens. It waits on a pipe that only the helper holds, so the kernel wakes it at once.
 */
class Watchdog private constructor(private val pipe: OutputStream) {

    /** The port is back to normal; the watchdog has nothing left to do. */
    fun finish() {
        try {
            pipe.write("done\n".toByteArray())
            pipe.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        /** $1 our gadget, $2 the phone's gadget (may be empty), $3 the controller. */
        private const val SCRIPT = """
read -r word
[ "${'$'}word" = done ] && exit 0
[ -d "${'$'}1" ] || exit 0
# The camera's program ends together with the helper. Its device must be closed first.
sleep 0.3
echo > "${'$'}1/UDC"
sleep 0.3
for link in "${'$'}1"/configs/*/* "${'$'}1"/functions/uvc.*/*/class/*/h "${'$'}1"/functions/uvc.*/streaming/header/h/m; do [ -L "${'$'}link" ] && rm "${'$'}link"; done
for u in "${'$'}1"/functions/uvc.*; do rmdir "${'$'}u"/streaming/mjpeg/m/*p "${'$'}u"/streaming/mjpeg/m "${'$'}u"/*/header/h; done
rmdir "${'$'}1"/configs/*/strings/* "${'$'}1"/configs/* "${'$'}1"/functions/* "${'$'}1"/strings/*
[ -n "${'$'}2" ] || exit 0
for i in 1 2 3 4 5; do
  [ -n "${'$'}(cat "${'$'}2/UDC")" ] && exit 0
  echo "${'$'}3" > "${'$'}2/UDC" && exit 0
  sleep 0.5
done
svc usb resetUsbGadget
sleep 2
[ -n "${'$'}(cat "${'$'}2/UDC")" ] || svc usb setFunctions mtp
"""

        fun start(ours: File, system: File?, controller: String): Watchdog {
            // A session of its own, so that killing the helper's process group spares it.
            val command = listOf("setsid", "sh", "-c", SCRIPT, "plugas-watchdog", ours.path, system?.path.orEmpty(), controller)
            val process = try {
                launch(command)
            } catch (_: IOException) {
                launch(command.drop(1))
            }
            return Watchdog(process.outputStream)
        }

        private fun launch(command: List<String>): Process {
            val nowhere = File("/dev/null")
            return ProcessBuilder(command).redirectOutput(nowhere).redirectError(nowhere).start()
        }
    }
}
