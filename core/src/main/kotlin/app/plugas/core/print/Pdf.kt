// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.print

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.zip.Deflater

/** Writes a PDF in which every page is one picture. Nothing is kept in memory but where the parts begin. */
class PdfWriter(file: File) : Closeable {
    private val out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
    private var at = 0L
    private val places = ArrayList<Long>()
    private val pages = ArrayList<Int>()

    init {
        // Catalogue and list of pages come last but have the first two numbers.
        places.add(0)
        places.add(0)
        write("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n")
    }

    private fun write(text: String) = write(text.toByteArray(Charsets.ISO_8859_1))

    private fun write(data: ByteArray, size: Int = data.size) {
        out.write(data, 0, size)
        at += size
    }

    private fun begin(number: Int = places.size + 1): Int {
        if (number > places.size) places.add(at) else places[number - 1] = at
        write("$number 0 obj\n")
        return number
    }

    /** [width] and [height] in dots, the size of the paper in points of 1/72 inch. */
    fun page(width: Int, height: Int, color: Boolean, paperWidth: Double, paperHeight: Double, filter: String, body: ((ByteArray, Int) -> Unit) -> Unit) {
        val picture = begin()
        val space = if (color) "/DeviceRGB" else "/DeviceGray"
        write("<</Type/XObject/Subtype/Image/Width $width/Height $height/ColorSpace$space/BitsPerComponent 8/Filter/$filter/Length ${picture + 1} 0 R>>\nstream\n")
        val start = at
        body { data, size -> write(data, size) }
        val length = at - start
        write("\nendstream\nendobj\n")
        begin()
        write("$length\nendobj\n")
        val draw = "q %.2f 0 0 %.2f 0 0 cm /P Do Q".format(Locale.ROOT, paperWidth, paperHeight)
        val content = begin()
        write("<</Length ${draw.length}>>\nstream\n$draw\nendstream\nendobj\n")
        pages.add(begin())
        write(
            "<</Type/Page/Parent 2 0 R/MediaBox[0 0 %.2f %.2f]/Resources<</XObject<</P $picture 0 R>>>>/Contents $content 0 R>>\nendobj\n"
                .format(Locale.ROOT, paperWidth, paperHeight),
        )
    }

    /** Rows of dots, packed while they come. */
    fun dots(width: Int, height: Int, color: Boolean, dpiX: Int, dpiY: Int, row: (ByteArray) -> Unit) {
        val packer = Deflater(Deflater.DEFAULT_COMPRESSION)
        try {
            page(width, height, color, width * 72.0 / dpiX, height * 72.0 / dpiY, "FlateDecode") { put ->
                val line = ByteArray(width * if (color) 3 else 1)
                val packed = ByteArray(1 shl 16)
                for (y in 0 until height) {
                    row(line)
                    packer.setInput(line)
                    while (!packer.needsInput()) put(packed, packer.deflate(packed))
                }
                packer.finish()
                while (!packer.finished()) put(packed, packer.deflate(packed))
            }
        } finally {
            packer.end()
        }
    }

    val count: Int get() = pages.size

    /** Without this the file is no PDF. */
    fun finish() {
        if (pages.isEmpty()) throw IOException("no page")
        begin(1)
        write("<</Type/Catalog/Pages 2 0 R>>\nendobj\n")
        begin(2)
        write("<</Type/Pages/Count ${pages.size}/Kids[${pages.joinToString(" ") { "$it 0 R" }}]>>\nendobj\n")
        val table = at
        write("xref\n0 ${places.size + 1}\n0000000000 65535 f \n")
        for (p in places) write("%010d 00000 n \n".format(Locale.ROOT, p))
        write("trailer\n<</Size ${places.size + 1}/Root 1 0 R>>\nstartxref\n$table\n%%EOF\n")
        out.flush()
    }

    override fun close() = out.close()
}

/** A photo goes into the PDF as it is. Only its size has to be known. */
object Jpeg {
    class Size(val width: Int, val height: Int, val color: Boolean)

    fun size(from: InputStream): Size {
        fun byte() = from.read().also { if (it < 0) throw IOException("the photo ends too early") }
        fun word() = byte() * 256 + byte()
        if (word() != 0xFFD8) throw IOException("no photo")
        while (true) {
            if (byte() != 0xFF) throw IOException("a damaged photo")
            var mark = byte()
            while (mark == 0xFF) mark = byte()
            val length = word() - 2
            if (length < 0) throw IOException("a damaged photo")
            // All the marks that begin a picture, whatever the way it is packed.
            if (mark in 0xC0..0xCF && mark != 0xC4 && mark != 0xC8 && mark != 0xCC) {
                if (byte() != 8) throw IOException("not 8 bits")
                val height = word()
                val width = word()
                val parts = byte()
                if (width == 0 || height == 0 || parts != 1 && parts != 3) throw IOException("an unusual photo")
                return Size(width, height, parts == 3)
            }
            for (i in 0 until length) byte()
        }
    }
}
