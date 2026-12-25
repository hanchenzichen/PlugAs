// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.system.exitProcess

/**
 * Entry point of the root helper. The app starts it with app_process from its own APK, so there is
 * no extra program to install and nothing stays behind on the phone.
 */
object HelperMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val helper = RootHelper(
            FileInputStream(FileDescriptor.`in`),
            FileOutputStream(FileDescriptor.out),
            Paths(state = File(args[0]), media = File(args[1]), programs = File(args[2])),
            property = { name -> runCatching { RootHelper.run(listOf("getprop", name)) }.getOrDefault("") },
        )
        helper.serve()
        exitProcess(0)
    }

    /**
     * The only shell line in PlugAs. Its parts are paths that Android gave the app; they are quoted
     * anyway, so that no character in them can end up as a command.
     */
    fun command(apk: String, state: String, media: String, programs: String): String =
        "export CLASSPATH=${quote(apk)}; exec app_process /system/bin --nice-name=plugas_helper " +
            "${HelperMain::class.java.name} ${quote(state)} ${quote(media)} ${quote(programs)}"

    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
