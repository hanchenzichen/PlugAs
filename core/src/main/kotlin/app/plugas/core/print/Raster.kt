// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.print

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/**
 * The two simple picture formats in which computers send pages to a printer that they know nothing
 * about: PWG Raster (Windows, Linux, Android) and Apple's URF. Both pack each row in the same way.
 */
object Raster {
    /** Room for A3 at 1200 dots for each inch; whoever claims more is not a printer's friend. */
    private const val MOST_DOTS = 20_000
    private const val MOST_PAGES = 2000

    private class Page(val width: Int, val height: Int, val dpiX: Int, val dpiY: Int, val color: Boolean, val white: Int)

    /** Writes every page into [pdf]. The first four bytes, by which the format was recognised, are read again here. */
    fun convert(from: InputStream, pdf: PdfWriter) {
        val input = DataInputStream(from)
        val mark = ByteArray(4).also { input.readFully(it) }
        when (String(mark, Charsets.ISO_8859_1)) {
            "RaS2" -> while (pdf.count < MOST_PAGES) page(input, pwg(input) ?: return, pdf)
            "UNIR" -> {
                val rest = ByteArray(4).also { input.readFully(it) }
                if (String(rest, Charsets.ISO_8859_1) != "AST\u0000") throw IOException("no raster")
                // How many pages there are, or 0 if the computer doesn't know yet.
                input.readInt()
                while (pdf.count < MOST_PAGES) page(input, urf(input) ?: return, pdf)
            }
            else -> throw IOException("no raster")
        }
        throw IOException("more than $MOST_PAGES pages")
    }

    private fun header(input: DataInputStream, size: Int): ByteArray? {
        val first = input.read()
        if (first < 0) return null
        return ByteArray(size).also {
            it[0] = first.toByte()
            input.readFully(it, 1, size - 1)
        }
    }

    private fun ByteArray.int(at: Int) = (0..3).fold(0) { all, n -> (all shl 8) or (this[at + n].toInt() and 0xFF) }

    private fun pwg(input: DataInputStream): Page? {
        val h = header(input, 1796) ?: return null
        val bits = h.int(388)
        val space = h.int(400)
        // 18 is grey and 19 colour as screens see them; 0 and 1 are their older names, 20 is Adobe's.
        val color = when {
            bits == 8 && (space == 18 || space == 0) -> false
            bits == 24 && (space == 19 || space == 1 || space == 20) -> true
            else -> throw IOException("a page of $bits bits in space $space")
        }
        val page = check(Page(h.int(372), h.int(376), h.int(276), h.int(280), color, 0xFF))
        if (h.int(392) != page.width * bits / 8) throw IOException("rows of the wrong length")
        return page
    }

    private fun urf(input: DataInputStream): Page? {
        val h = header(input, 32) ?: return null
        val color = when (h[0].toInt()) {
            8 -> false
            24 -> true
            else -> throw IOException("a page of ${h[0]} bits")
        }
        val dpi = h.int(20)
        return check(Page(h.int(12), h.int(16), dpi, dpi, color, 0xFF))
    }

    private fun check(p: Page): Page {
        if (p.width !in 1..MOST_DOTS || p.height !in 1..MOST_DOTS || p.dpiX !in 50..2400 || p.dpiY !in 50..2400) {
            throw IOException("a page of ${p.width} x ${p.height} at ${p.dpiX} x ${p.dpiY}")
        }
        return p
    }

    private fun page(input: DataInputStream, p: Page, pdf: PdfWriter) {
        val dot = if (p.color) 3 else 1
        val current = ByteArray(p.width * dot)
        var again = 0
        pdf.dots(p.width, p.height, p.color, p.dpiX, p.dpiY) { line ->
            if (again > 0) again-- else {
                again = byte(input)
                row(input, current, dot, p.white)
            }
            current.copyInto(line)
        }
        if (again > 0) throw IOException("rows beyond the end of the page")
    }

    private fun byte(input: InputStream) = input.read().also { if (it < 0) throw EOFException() }

    private fun row(input: DataInputStream, line: ByteArray, dot: Int, white: Int) {
        var at = 0
        while (at < line.size) {
            val code = byte(input)
            if (code == 128) {
                // The rest of the row is empty paper.
                line.fill(white.toByte(), at)
                return
            }
            val count = (if (code < 128) code + 1 else 257 - code) * dot
            if (at + count > line.size) throw IOException("a row that is too long")
            if (code < 128) {
                input.readFully(line, at, dot)
                for (i in at + dot until at + count) line[i] = line[i - dot]
            } else input.readFully(line, at, count)
            at += count
        }
    }
}
