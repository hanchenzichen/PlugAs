// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

/** Takes private things out of text that may end up in a report. */
object Redact {
    private const val STORAGE = "(/data/media/\\d+|/mnt/[a-z_]+/\\d+/emulated/\\d+|/sdcard|/storage)/"

    /** File names can be private, and error messages from the kernel may quote them. */
    fun report(text: String): String = text
        .replace(Regex(STORAGE + "[^\\n]*?\\.(img|iso)", RegexOption.IGNORE_CASE), "<image>")
        .replace(Regex(STORAGE + "[^\\n]*"), "<file>")
}
