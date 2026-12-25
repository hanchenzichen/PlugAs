// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.*
import java.io.File

/** Starts the real root helper inside the test machine, the same way the app starts it on a phone. */
fun main(args: Array<String>) {
    RootHelper(
        System.`in`, System.out,
        Paths(state = File(args[0]), media = File(args[1]), programs = File(args[2]), symbols = File(System.getProperty("lab.symbols", "/proc/kallsyms")), classes = File(System.getProperty("lab.classes", "/sys/class")), screenGate = listOf(System.getProperty("lab.gate", "/nowhere"))),
        property = { if (it == "sys.usb.state") "mtp,adb" else "" },
        awaySeconds = Integer.getInteger("lab.away", 600),
    ).serve()
    System.exit(0)
}
