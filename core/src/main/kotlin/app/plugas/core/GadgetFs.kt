// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.NoSuchFileException

/** Where the kernel interfaces live. The defaults are Android's; tests point them elsewhere. */
class Paths(
    val gadgets: File = File("/config/usb_gadget"),
    val controllers: File = File("/sys/class/udc"),
    val dev: File = File("/dev"),
    val asound: File = File("/proc/asound"),
    val video: File = File("/sys/class/video4linux"),
    val sound: File = File("/sys/class/sound"),
    /** Files that must survive a crash of the helper. Private to the app, owned by root. */
    val state: File,
    /** Shared storage as the kernel sees it, not the FUSE view under /sdcard. */
    val media: File = File("/data/media/0"),
    /** The folder of the programs in the APK. */
    val programs: File = File("/nowhere"),
    val symbols: File = File("/proc/kallsyms"),
    val classes: File = File("/sys/class"),
    val release: File = File("/proc/sys/kernel/osrelease"),
    val kernelVersion: File = File("/proc/version"),
    val lastWords: List<File> = listOf(File("/sys/fs/pstore"), File("/proc/last_kmsg")),
    val networks: File = File("/sys/class/net"),
    /** Starts the part of the second screen that speaks with Android's Wi-Fi. It finds the APK as this process did. */
    val screenGate: List<String> = listOf("/system/bin/app_process", "/system/bin", "--nice-name=plugas_screen", "app.plugas.WfdGate"),
) {
    val plugcam get() = File(programs, "libplugcam.so")
    val plugsnd get() = File(programs, "libplugsnd.so")
    val plugwait get() = File(programs, "libplugwait.so")
    val plughid get() = File(programs, "libplughid.so")
    val plugscreen get() = File(programs, "libplugscreen.so")
    val plugshell get() = File(programs, "libplugshell.so")
}

/**
 * ConfigFS access without a shell: every name goes to the kernel as a plain path or value, so there
 * is nothing to escape. Each write is one system call, which ConfigFS needs.
 */
object GadgetFs {
    private val NAME = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,60}")

    fun requireName(name: String): String {
        if (!NAME.matches(name) || ".." in name) throw IOException("unexpected name: $name")
        return name
    }

    fun write(file: File, value: String) = write(file, (value + "\n").toByteArray())

    fun write(file: File, value: ByteArray) {
        // Without this check a missing attribute would surface as a confusing "permission denied".
        if (!file.exists()) throw IOException("${file.path}: not offered by this kernel")
        try {
            // Not the stream's own write: that one goes on until all is taken, and some attributes say
            // that they took one byte less, and then none, for ever.
            FileOutputStream(file).use { if (it.channel.write(ByteBuffer.wrap(value)) <= 0) throw IOException("took nothing") }
        } catch (e: IOException) {
            throw IOException("${file.path}: ${e.message}", e)
        }
    }

    /** For attributes that only newer kernels have and that are nice to have. */
    fun writeOptional(file: File, value: String) {
        if (!file.exists()) return
        try {
            write(file, value)
        } catch (_: IOException) {
        }
    }

    fun read(file: File): String = try {
        file.readText().trim { it <= ' ' || it == '\u0000' }
    } catch (_: IOException) {
        ""
    }

    fun list(dir: File): List<File> = (dir.listFiles() ?: emptyArray()).sortedBy { it.name }

    fun mkdir(dir: File) {
        try {
            Files.createDirectory(dir.toPath())
        } catch (e: IOException) {
            throw IOException("mkdir ${dir.path}: ${reason(e)}", e)
        }
    }

    fun link(from: File, to: File) {
        try {
            Files.createSymbolicLink(from.toPath(), to.toPath())
        } catch (e: IOException) {
            throw IOException("link ${from.path}: ${reason(e)}", e)
        }
    }

    /** Removes an empty directory or a link. Attribute files vanish with their directory. */
    fun remove(file: File) {
        try {
            Files.delete(file.toPath())
        } catch (_: NoSuchFileException) {
        } catch (e: IOException) {
            throw IOException("remove ${file.path}: ${reason(e)}", e)
        }
    }

    fun isLink(file: File): Boolean = Files.isSymbolicLink(file.toPath())

    fun reason(e: IOException): String = when (e) {
        is NoSuchFileException -> "No such file or directory"
        is FileSystemException -> e.reason ?: e.javaClass.simpleName
        else -> e.message ?: e.javaClass.simpleName
    }

    /**
     * Empties a gadget in the order that the kernel wants: controller, links, functions. It carries
     * on after a failure and returns the errors, so that it can be run again.
     *
     * The empty directory itself stays until the phone restarts. Android's kernels tie a system-wide
     * "android_usb" device to every gadget, and not all of them take it apart cleanly.
     */
    fun dismantle(gadget: File): List<String> {
        if (!gadget.exists()) return emptyList()
        val errors = ArrayList<String>()
        fun step(block: () -> Unit) {
            try {
                block()
            } catch (e: IOException) {
                errors.add(e.message ?: e.toString())
            }
        }
        val udc = File(gadget, "UDC")
        if (read(udc).isNotEmpty()) step { write(udc, "") }
        for (config in list(File(gadget, "configs"))) {
            for (entry in list(config)) if (isLink(entry)) step { remove(entry) }
            for (lang in list(File(config, "strings"))) step { remove(lang) }
            step { remove(config) }
        }
        for (function in list(File(gadget, "functions"))) {
            if (function.name.startsWith("uvc.")) for (part in Webcam.parts(function)) step { remove(part) }
            step { remove(function) }
        }
        for (lang in list(File(gadget, "strings"))) step { remove(lang) }
        return errors
    }

    /** True if the gadget is connected or has anything in it. */
    fun inUse(gadget: File): Boolean = gadget.exists() &&
        (read(File(gadget, "UDC")).isNotEmpty() || list(File(gadget, "functions")).isNotEmpty() ||
            list(File(gadget, "configs")).isNotEmpty())
}
