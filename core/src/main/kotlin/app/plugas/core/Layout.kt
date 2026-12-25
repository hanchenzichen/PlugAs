// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.text.Normalizer

data class KeyStroke(val usage: Int, val modifiers: Int = 0)

/** Result of turning text into keys. [skipped] holds what a USB keyboard can't type directly. */
data class TypedText(val strokes: List<KeyStroke>, val skipped: String)

/** What the computer runs. With [ANY] only characters are typed that come out right on both. */
enum class Target { ANY, WINDOWS, LINUX }

/**
 * A USB keyboard sends key positions, not characters. Which character comes out depends on the layout
 * the computer is set to, so typing text needs the same layout here.
 */
class Layout internal constructor(name: String, rows: List<String>, windows: String, linux: String) {
    private val keys: Map<Target, Map<Char, List<KeyStroke>>> = Target.values().associateWith { target ->
        val table = rows.map { it.toCharArray() }
        val only = when (target) {
            Target.ANY -> ""
            Target.WINDOWS -> windows
            Target.LINUX -> linux
        }
        for (entry in only.split(" ").filter { it.isNotEmpty() }) {
            val (key, row) = entry.dropLast(1).split(".")
            table[row.toInt()][key.toInt()] = entry.last()
        }
        build(table, name)
    }

    /** What is printed on the keys: usage to the character alone and the one with Shift. */
    val faces: Map<Int, String> = KEYS.withIndex().mapNotNull { (i, usage) ->
        val face = rows.take(2).map { it[i] }.filter { it != NONE }.joinToString("") { plain(it).toString() }
        if (face.isEmpty()) null else usage to face
    }.toMap()

    fun strokesFor(c: Char, target: Target = Target.ANY): List<KeyStroke>? = keys.getValue(target)[c]

    /** Everything this layout can type. */
    fun characters(target: Target = Target.ANY): Set<Char> = keys.getValue(target).keys

    fun type(text: String, target: Target = Target.ANY): TypedText {
        val strokes = ArrayList<KeyStroke>(text.length)
        val skipped = StringBuilder()
        for (c in joined(text).replace("\r\n", "\n").replace('\r', '\n')) {
            val found = strokesFor(c, target)
            if (found != null) strokes.addAll(found) else skipped.append(c)
        }
        return TypedText(strokes, skipped.toString())
    }

    /** Keys that turn what the computer already has ([old]) into [new]: backspaces, then new text. */
    fun edit(old: String, new: String, target: Target = Target.ANY): TypedText {
        // Only characters that really reached the computer may be deleted there.
        val typedOld = joined(old).filter { strokesFor(it, target) != null }
        val typedNew = joined(new).filter { strokesFor(it, target) != null }
        val common = typedOld.commonPrefixWith(typedNew).length
        val strokes = ArrayList<KeyStroke>()
        for (i in common until typedOld.length) strokes.add(KeyStroke(Key.BACKSPACE))
        strokes.addAll(type(typedNew.substring(common), target).strokes)
        return TypedText(strokes, joined(new).filter { strokesFor(it, target) == null })
    }

    /** Some apps store é as e and an accent. The keys only know it as one character. */
    private fun joined(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC)

    companion object {
        private const val NONE = '␀'

        /** Rows: alone, with Shift, with AltGr (the right Alt key), with both. */
        private val MODIFIERS = intArrayOf(0, Mod.SHIFT, Mod.ALT_GR, Mod.SHIFT or Mod.ALT_GR)

        /** Key positions, row by row from the top left; the last two exist in Japan and Brazil. */
        internal val KEYS = intArrayOf(0x35) + (0x1E..0x27).toList() + intArrayOf(0x2D, 0x2E) +
            intArrayOf(0x14, 0x1A, 0x08, 0x15, 0x17, 0x1C, 0x18, 0x0C, 0x12, 0x13, 0x2F, 0x30) +
            intArrayOf(0x04, 0x16, 0x07, 0x09, 0x0A, 0x0B, 0x0D, 0x0E, 0x0F, 0x33, 0x34) +
            intArrayOf(0x31, 0x64, 0x1D, 0x1B, 0x06, 0x19, 0x05, 0x11, 0x10, 0x36, 0x37, 0x38, 0x89, 0x87)

        /**
         * What a waiting accent types with the space bar. The others are left out, because Windows
         * and Linux don't agree on them.
         */
        private val SPACED = mapOf('\u0302' to '^', '\u0303' to '~', '\u0300' to '`')
        private val QUOTES = mapOf('\u0301' to '\'', '\u0308' to '"')

        /** A waiting accent needs a letter to sit on, so keys show the sign that stands alone. */
        private fun plain(c: Char) = ACCENTS[c] ?: c
        private val ACCENTS = mapOf(
            '\u0300' to '`', '\u0301' to '´', '\u0302' to '^', '\u0303' to '~', '\u0306' to '˘', '\u0307' to '˙', '\u0308' to '¨',
            '\u030A' to '°', '\u030B' to '˝', '\u030C' to 'ˇ', '\u0327' to '¸', '\u0328' to '˛',
        )

        /** Letters beyond western Europe that a waiting accent makes on these layouts. */
        private val MORE = mapOf(
            "CZECH" to "čďěňřšťžČĎĚŇŘŠŤŽ", "SLOVAK" to "čďěňřšťžĺŕČĎĚŇŘŠŤŽĹŔ", "GREEK" to "άέήίόύώΆΈΉΊΌΎΏ",
        )

        private fun build(table: List<CharArray>, name: String): Map<Char, List<KeyStroke>> {
            val out = LinkedHashMap<Char, List<KeyStroke>>()
            val accents = LinkedHashMap<Char, KeyStroke>()
            for ((row, characters) in table.withIndex()) for ((i, c) in characters.withIndex()) {
                val stroke = KeyStroke(KEYS[i], MODIFIERS[row])
                when {
                    c == NONE -> Unit
                    Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> if (c !in accents) accents[c] = stroke
                    c !in out -> out[c] = listOf(stroke)
                }
            }
            val space = KeyStroke(Key.SPACE)
            out[' '] = listOf(space)
            out['\n'] = listOf(KeyStroke(Key.ENTER))
            out['\t'] = listOf(KeyStroke(Key.TAB))
            out['\b'] = listOf(KeyStroke(Key.BACKSPACE))
            out['\u001B'] = listOf(KeyStroke(Key.ESC))
            val letters = out.keys.filter { it.isLetter() && out.getValue(it).size == 1 }
            for ((accent, stroke) in accents) {
                val alone = SPACED[accent] ?: if (name == "US_INTL") QUOTES[accent] else null
                if (alone != null && alone !in out) out[alone] = listOf(stroke, space)
                for (letter in letters) {
                    val whole = Normalizer.normalize("$letter$accent", Normalizer.Form.NFC).singleOrNull() ?: continue
                    if (whole in out || whole > '\u00FF' && whole !in MORE[name].orEmpty()) continue
                    out[whole] = listOf(stroke) + out.getValue(letter)
                }
            }
            return out
        }
    }
}
