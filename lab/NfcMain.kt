// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.lab

import app.plugas.core.key.*
import app.plugas.core.nfc.*

/** The phone's end of a touch, for lab/nfc-client.py: a line with a command in, a line with the answer out. */
fun main(args: Array<String>) {
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun say(b: ByteArray) = synchronized(System.out) { println(hex(b)) }
    fun bytes(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    val answer: (ByteArray) -> Unit = when (args[0]) {
        "link" -> Tag(Gift.Link(args[1]).message()).let { t -> { say(t.answer(it)) } }
        "card" -> Tag(Gift.Card(args[1], args[2], args[3], args[4], args[5]).message()).let { t -> { say(t.answer(it)) } }
        "key" -> KeyNfc(Ctap(KeyLab)) { say(it) }.let { k -> { if (it.size == 1) KeyLab.mood = KeyLab.Mood.values()[it[0].toInt()] else k.heard(it) } }
        else -> throw IllegalArgumentException(args[0])
    }
    generateSequence { readLine() }.forEach { answer(bytes(it)) }
    System.exit(0)
}
