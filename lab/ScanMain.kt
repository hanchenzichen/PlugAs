// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.scan.CodeReader
import java.io.File
import kotlin.system.exitProcess

/** Reads every picture that scan-pictures.py drew and counts how many come out right. */
fun main(args: Array<String>) {
    class Tally { var all = 0; var right = 0; var wrong = 0; var nanos = 0L; val missed = ArrayList<String>() }
    val tallies = LinkedHashMap<String, Tally>()
    for (line in File(args[0], "list.tsv").readLines()) {
        val f = line.split("\t")
        val t = tallies.getOrPut(f[0]) { Tally() }
        val picture = File(args[0], f[1]).readBytes()
        val began = System.nanoTime()
        val got = CodeReader.read(picture, f[2].toInt(), f[3].toInt())
        t.nanos += System.nanoTime() - began
        val text = String(ByteArray(f[5].length / 2) { f[5].substring(it * 2, it * 2 + 2).toInt(16).toByte() })
        t.all++
        when {
            got == null && f[4] == "-" -> t.right++
            got == null -> t.missed.add(f[1])
            got.type.name == f[4] && got.text == text -> t.right++
            else -> { t.wrong++; println("WRONG ${f[1]} ${f[4]} ${text.take(60)} read as $got") }
        }
    }
    for ((name, t) in tallies) {
        println("%-16s %4d of %4d right, %d wrong, %.1f ms each  missed %s".format(name, t.right, t.all, t.wrong, t.nanos / 1e6 / t.all, t.missed.take(8)))
    }
    // A misread is worse than a miss: the camera simply looks again.
    exitProcess(if (tallies.values.any { it.wrong > 0 || it.right < it.all * 0.9 }) 1 else 0)
}
