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
    /** Nobody has agreed to a try yet. */
    UNTRIED,

    /** It worked with the kernel that runs now. */
    OPEN,

    /** The kernel is one of those that hold only one. Trying would make the phone restart. */
    SINGLE,

    /** It was refused once. */
    REFUSED,

    /** The phone restarted by itself after PlugAs had used USB. */
    RESTARTED,
}

object Kernel {
    /**
     * True if this kernel names every USB device "android0", false if it numbers them, null if it
     * can't be told. Kernels list the names of their parts; the ones that number them have a counter.
     */
    fun holdsOne(symbols: File = File("/proc/kallsyms")): Boolean? {
        var android = false
        var data = false
        try {
            symbols.bufferedReader().useLines { lines ->
                for (line in lines) {
                    // "0000000000000000 b gadget_index", or with a module's name behind it.
                    val name = line.split(' ', '\t').getOrNull(2)?.substringBefore('.') ?: continue
                    when (name) {
                        "gadget_index" -> return false
                        "android_work", "android_device_create" -> android = true
                        // Next to the counter. Without it this kernel does not list what isn't a function.
                        "gadget_subsys" -> data = true
                    }
                }
            }
        } catch (_: IOException) {
            return null
        }
        return if (!data) null else if (android) true else null
    }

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
