// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.File
import java.io.IOException

/**
 * Whether this phone has room for a USB device of ours next to its own.
 *
 * Kernels of older phones (4.19 was the first we met) can hold only
 * one: Android's addition to them always calls the device "android0". A second one is refused, but
 * the refusal overwrites the kernel's pointer to the first with an error number, and the phone
 * restarts as soon as a cable comes or goes. So nothing is tried before it is known to be safe or the
 * user has agreed, and never again after it was refused once.
 */
enum class Room {
    /** There is proof of room, and nobody has agreed to a try yet. */
    UNTRIED,

    /** It worked with the kernel that runs now. */
    OPEN,

    /** Nothing proves that there is room. Trying could make the phone restart, so it is not offered. */
    SINGLE,

    /** It was refused once. */
    REFUSED,

    /** The phone restarted by itself after PlugAs had used USB. */
    RESTARTED,
}

object Kernel {
    /**
     * What proves that this kernel has room for a second gadget; empty if nothing does, and then none is
     * ever tried, whatever the user says. The flaw came with Android's own addition to the kernel, which
     * shows as the class "android_usb", and went when that began to count, with "gadget_index".
     */
    fun roomForSecond(classes: File, release: String, symbols: File): String {
        // Listed and not looked up: a folder that may not be opened would seem to be missing.
        val names = classes.list().orEmpty()
        if ("udc" in names && "android_usb" !in names) return "no android_usb"
        COMMON.find(release)?.let { return "common kernel ${it.value.trim('-')}" }
        try {
            symbols.bufferedReader().useLines { lines ->
                // "0000000000000000 b gadget_index", sometimes with more behind a dot or a dollar sign.
                if (lines.any { it.split(' ', '\t').getOrNull(2)?.split('.', '$')?.first() == "gadget_index" }) return "gadget_index"
            }
        } catch (_: IOException) {
        }
        return ""
    }

    /** Google's common kernels from Android 12 on. That they count was looked up in their source. */
    private val COMMON = Regex("-android(1[2-9]|[2-9][0-9])-")

    /** Changes with every update of the system, after which everything has to be found out anew. */
    fun id(version: File = File("/proc/version")): String = Integer.toHexString(GadgetFs.read(version).hashCode())

    /** False only for a restart that somebody wanted. Many phones call a crash plainly "reboot". */
    fun restartedByItself(reason: String): Boolean = WANTED.none { reason.startsWith(it) }

    private val WANTED = listOf(
        "shutdown", "reboot,userrequested", "reboot,ota", "reboot,shell", "reboot,adb", "reboot,factory_reset", "reboot,quiescent",
        "reboot,recovery", "reboot,bootloader", "reboot,fastboot", "recovery", "bootloader", "fastboot", "factory_reset",
    )

    /**
     * The part of a kernel's last words that says why it stopped, or nothing. Only lines around that
     * place are taken, and none that hold settings of the phone, such as its serial number.
     */
    fun lastWords(text: String): String {
        val lines = text.lines()
        val at = lines.indexOfLast { START.containsMatchIn(it) }
        if (at < 0) return ""
        // A panic follows its cause, so the first sign within reach of the last one is the place to begin.
        val from = (maxOf(0, at - LINES)..at).first { START.containsMatchIn(lines[it]) }
        return lines.drop(maxOf(0, from - 3)).take(LINES).filterNot { PRIVATE.containsMatchIn(it) }.joinToString("\n") { it.take(160) }.take(5000)
    }

    private const val LINES = 45
    private val START = Regex("Unable to handle|Kernel panic|Internal error|BUG:|Oops|cannot create duplicate filename")
    private val PRIVATE = Regex("androidboot|Command line|serial|imei|meid|cid=|ssid|bssid|@", RegexOption.IGNORE_CASE)

    /** What phones keep of the kernel's last words. Some empty it soon after the start. */
    fun keptWords(places: List<File> = listOf(File("/sys/fs/pstore"), File("/proc/last_kmsg"))): String {
        for (place in places) for (file in if (place.isDirectory) GadgetFs.list(place) else listOf(place)) {
            if (place.isDirectory && !file.name.startsWith("dmesg") && !file.name.startsWith("console")) continue
            val words = lastWords(GadgetFs.read(file))
            if (words.isNotEmpty()) return words
        }
        return ""
    }
}
