// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import app.plugas.core.print.Http
import app.plugas.core.print.Ipp
import app.plugas.core.print.IppServer
import app.plugas.core.print.PdfWriter
import app.plugas.core.print.Raster
import app.plugas.core.print.UsbPrinter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Random
import java.util.zip.InflaterInputStream

class PrintTest {
    private val folder: File = Files.createTempDirectory("print").toFile().apply { deleteOnExit() }

    /** Notes what the app would be told. */
    private class Notes : IppServer.Listener {
        val lines = ArrayList<String>()
        val files = ArrayList<File>()
        override fun onPrinting(name: String) { lines.add("printing $name") }
        override fun onPrinted(name: String, file: File, pages: Int?) { lines.add("printed $name $pages"); files.add(file) }
        override fun onFailed(name: String, why: IppServer.Failure) { lines.add("failed $name $why") }
        override fun onIdle() { lines.add("idle") }
    }

    private class Answer(val status: String, val body: ByteArray) {
        /** Version, status and number of an answer, and then its values as the reader for questions sees them. */
        val ipp get() = Ipp.read(ByteArrayInputStream(body))
    }

    private fun ask(operation: Int, vararg values: Triple<Int, String, Any>, document: ByteArray = ByteArray(0), chunked: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        d.write(byteArrayOf(2, 0)); d.writeShort(operation); d.writeInt(77); d.writeByte(1)
        for ((tag, name, value) in listOf(Triple(0x47, "attributes-charset", "utf-8"), Triple(0x48, "attributes-natural-language", "en"), Triple(0x45, "printer-uri", "ipp://localhost:60000/ipp/print")) + values) {
            d.writeByte(tag); d.writeShort(name.length); d.writeBytes(name)
            val bytes = when (value) { is Int -> ByteArray(4) { (value ushr (24 - 8 * it)).toByte() }; is Boolean -> byteArrayOf(if (value) 1 else 0); else -> value.toString().toByteArray() }
            d.writeShort(bytes.size); d.write(bytes)
        }
        if (values.any { it.second == "!" }) return post(out.toByteArray().copyOf(9) + byteArrayOf(3))
        d.writeByte(3); d.write(document)
        return post(out.toByteArray(), chunked)
    }

    private fun post(body: ByteArray, chunked: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        if (!chunked) {
            out.write("POST /ipp/print HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/ipp\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray())
            out.write(body)
        } else {
            out.write("POST /ipp/print HTTP/1.1\r\nHost: localhost\r\nExpect: 100-continue\r\nContent-Type: application/ipp\r\nTransfer-Encoding: chunked\r\n\r\n".toByteArray())
            for (part in body.toList().chunked(1000)) { out.write("%x\r\n".format(part.size).toByteArray()); out.write(part.toByteArray()); out.write("\r\n".toByteArray()) }
            out.write("0\r\n\r\n".toByteArray())
        }
        return out.toByteArray()
    }

    private fun talk(server: IppServer, vararg asks: ByteArray): List<Answer> {
        val out = ByteArrayOutputStream()
        server.serve(ByteArrayInputStream(asks.fold(ByteArray(0)) { a, b -> a + b }), out)
        val answers = ArrayList<Answer>()
        val from = ByteArrayInputStream(out.toByteArray())
        fun line(): String { val s = StringBuilder(); while (true) { val c = from.read(); if (c < 0 || c == 10) return s.toString().trim(); s.append(c.toChar()) } }
        while (from.available() > 0) {
            val status = line().substringAfter(' ')
            var length = 0
            while (true) { val l = line(); if (l.isEmpty()) break; if (l.startsWith("Content-Length:")) length = l.substringAfter(':').trim().toInt() }
            if (status.startsWith("100")) continue
            answers.add(Answer(status, ByteArray(length).also { if (length > 0) assertEquals(length, from.read(it)) }))
        }
        return answers
    }

    private fun server(notes: Notes, room: Long = Long.MAX_VALUE) = IppServer(folder, "12345678-1234-1234-1234-123456789abc", notes, room = { room })

    /** Packs rows as computers do: equal rows, equal dots, different dots, and white to the end. */
    private fun pack(rows: List<ByteArray>, dot: Int, out: ByteArrayOutputStream) {
        var y = 0
        while (y < rows.size) {
            var same = 1
            while (y + same < rows.size && same < 256 && rows[y + same].contentEquals(rows[y])) same++
            out.write(same - 1)
            val dots = rows[y].toList().chunked(dot)
            val used = dots.indexOfLast { d -> d.any { it != (-1).toByte() } } + 1
            var x = 0
            while (x < used) {
                var run = 1
                while (x + run < used && run < 128 && dots[x + run] == dots[x]) run++
                if (run > 1) { out.write(run - 1); out.write(dots[x].toByteArray()); x += run } else {
                    var lone = 1
                    while (x + lone < used && lone < 128 && dots[x + lone] != dots[x + lone - 1]) lone++
                    if (lone == 1) { out.write(0); out.write(dots[x].toByteArray()) } else { out.write(257 - lone); for (i in 0 until lone) out.write(dots[x + i].toByteArray()) }
                    x += lone
                }
            }
            if (used < dots.size) out.write(128)
            y += same
        }
    }

    private fun picture(width: Int, height: Int, dot: Int, seed: Long): List<ByteArray> {
        val r = Random(seed)
        var row = ByteArray(width * dot) { -1 }
        return List(height) {
            if (r.nextInt(3) == 0) {
                row = ByteArray(width * dot) { -1 }
                var x = 0
                while (x < width) {
                    val n = 1 + r.nextInt(300)
                    val kind = r.nextInt(3)
                    val c = ByteArray(dot).also { r.nextBytes(it) }
                    for (i in x until minOf(width, x + n)) for (k in 0 until dot) row[i * dot + k] = if (kind == 0) c[k] else if (kind == 1) r.nextInt().toByte() else -1
                    x += n
                }
            }
            row
        }
    }

    private fun pwg(pages: List<List<ByteArray>>, width: Int, dot: Int, change: (ByteArray) -> Unit = {}): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("RaS2".toByteArray())
        for (p in pages) {
            val h = ByteArray(1796)
            fun put(at: Int, v: Int) { for (i in 0..3) h[at + i] = (v ushr (24 - 8 * i)).toByte() }
            "PwgRaster".toByteArray().copyInto(h)
            put(276, 300); put(280, 300); put(372, width); put(376, p.size); put(384, 8); put(388, 8 * dot); put(392, width * dot); put(400, if (dot == 3) 19 else 18)
            change(h)
            out.write(h)
            pack(p, dot, out)
        }
        return out.toByteArray()
    }

    private fun urf(pages: List<List<ByteArray>>, width: Int, dot: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        d.write("UNIRAST\u0000".toByteArray()); d.writeInt(pages.size)
        for (p in pages) {
            d.write(byteArrayOf((8 * dot).toByte(), if (dot == 3) 1 else 0, 1, 4)); d.writeInt(0); d.writeInt(0); d.writeInt(width); d.writeInt(p.size); d.writeInt(300); d.writeInt(0); d.writeInt(0)
            pack(p, dot, out)
        }
        return out.toByteArray()
    }

    /** The dots of each page, found by the table at the end as a reader would. */
    private fun pagesOf(pdf: File): List<ByteArray> {
        val bytes = pdf.readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)
        val table = text.substringAfterLast("startxref\n").substringBefore('\n').toInt()
        assertTrue(text.startsWith("xref\n", table))
        val lines = text.substring(table).lines()
        val count = lines[1].substringAfter(' ').toInt()
        val places = (1 until count).map { lines[2 + it].substringBefore(' ').toInt() }
        places.forEachIndexed { n, p -> assertTrue("object ${n + 1}", text.startsWith("${n + 1} 0 obj\n", p)) }
        assertTrue("/Type/Catalog" in text.substring(places[0], places[0] + 60))
        val kids = Regex("Kids\\[([^]]*)]").find(text, places[1])!!.groupValues[1].split(" 0 R").mapNotNull { it.trim().toIntOrNull() }
        return kids.map { k ->
            val picture = Regex("/P (\\d+) 0 R").find(text, places[k - 1])!!.groupValues[1].toInt()
            val length = text.substring(places[picture]).lines()[1].toInt()
            val from = text.indexOf("stream\n", places[picture - 1]) + 7
            assertTrue(text.startsWith("\nendstream", from + length))
            InflaterInputStream(ByteArrayInputStream(bytes, from, length)).readBytes()
        }
    }

    @Test fun rasterBecomesPdf() {
        for (dot in listOf(1, 3)) for (kind in 0..1) {
            val pages = listOf(picture(701, 300, dot, 5L + dot), picture(701, 120, dot, 9L), List(260) { ByteArray(701 * dot) { -1 } })
            val file = File(folder, "r$dot$kind.pdf")
            PdfWriter(file).use { Raster.convert(ByteArrayInputStream(if (kind == 0) pwg(pages, 701, dot) else urf(pages, 701, dot)), it); it.finish() }
            val got = pagesOf(file)
            assertEquals(3, got.size)
            for ((want, have) in pages.zip(got)) assertArrayEquals(want.fold(ByteArrayOutputStream()) { o, r -> o.apply { write(r) } }.toByteArray(), have)
            assertTrue("MediaBox[0 0 168.24 72.00]" in String(file.readBytes(), Charsets.ISO_8859_1))
        }
    }

    @Test fun damagedRasterEnds() {
        val good = pwg(listOf(picture(200, 60, 3, 1)), 200, 3)
        val r = Random(3)
        fun tryIt(data: ByteArray) {
            val f = File(folder, "bad.pdf")
            try { PdfWriter(f).use { Raster.convert(ByteArrayInputStream(data), it) } } catch (_: IOException) { }
        }
        repeat(3000) { tryIt(good.copyOf(1 + r.nextInt(good.size)).also { d -> repeat(1 + r.nextInt(6)) { d[r.nextInt(d.size)] = r.nextInt().toByte() } }) }
        // Sizes that would fill the memory, and rows whose length doesn't fit them
        for ((at, v) in listOf(372 to 0x7FFFFFFF, 372 to 0, 376 to -1, 372 to 20001, 392 to 5, 388 to 1, 276 to 0)) {
            val data = pwg(listOf(picture(200, 5, 3, 1)), 200, 3) { h -> for (i in 0..3) h[at + i] = (v ushr (24 - 8 * i)).toByte() }
            var said = ""
            try { PdfWriter(File(folder, "bad.pdf")).use { Raster.convert(ByteArrayInputStream(data), it) } } catch (e: IOException) { said = e.message.orEmpty() }
            assertTrue("$at $v", said.isNotEmpty())
        }
    }

    @Test fun printerTellsAboutItself() {
        val notes = Notes()
        val (all, some, old) = talk(
            server(notes), ask(0x0B), ask(0x0B, Triple(0x44, "requested-attributes", "printer-state"), Triple(0x44, "", "media-col-database")),
            ask(0x0B).also { it[String(it, Charsets.ISO_8859_1).indexOf("\r\n\r\n") + 4] = 9 },
        )
        assertEquals("200 OK", all.status)
        val a = all.ipp
        assertEquals(0, a.operation); assertEquals(77, a.id); assertEquals(2, a.major)
        assertEquals("ipp://localhost:60000/ipp/print", a.text("printer-uri-supported")); assertEquals(3, a.number("printer-state"))
        assertTrue("application/pdf" in a.texts("document-format-supported")); assertTrue("iso_a4_210x297mm" == a.text("media-default")); assertEquals(9, a.values["printer-resolution-default"]!![0].data.size)
        assertTrue("media-col-ready" in a.values); assertNull(a.values["media-col-database"])
        assertEquals(setOf("attributes-charset", "attributes-natural-language", "printer-state", "media-col-database"), some.ipp.values.keys)
        assertEquals(0x0503, old.ipp.operation)
    }

    @Test fun jobsArrive() {
        val notes = Notes()
        val s = server(notes)
        val pdf = "%PDF-1.4 something".toByteArray()
        val raster = pwg(listOf(picture(300, 100, 3, 2)), 300, 3)
        val answers = talk(
            s,
            ask(2, Triple(0x42, "job-name", "信.pdf"), Triple(0x49, "document-format", "application/pdf"), document = pdf),
            ask(5, Triple(0x42, "job-name", "photo")),
            ask(6, Triple(0x21, "job-id", 3), Triple(0x22, "last-document", true), Triple(0x49, "document-format", "image/pwg-raster"), document = raster, chunked = true),
            ask(9, Triple(0x21, "job-id", 3)), ask(0x0A), ask(0x0A, Triple(0x44, "which-jobs", "completed")),
            ask(2, Triple(0x49, "document-format", "text/html"), document = pdf),
            ask(2, Triple(0x42, "job-name", "odd"), document = "hello, I am no document".toByteArray()),
            ask(8, Triple(0x21, "job-id", 1)), ask(9, Triple(0x21, "job-id", 99)), ask(0x4000),
            "GET / HTTP/1.1\r\n\r\n".toByteArray(), "GET /x HTTP/1.1\r\n\r\n".toByteArray(), post("nonsense".toByteArray()), ask(4),
            // No name of a character set, and no word on whether this was the last one
            ask(4, Triple(0x44, "!", "")), ask(6, Triple(0x21, "job-id", 3)),
        )
        val status = answers.map { if (it.body.size > 30) "%04x".format(it.ipp.operation) else it.status }
        println(status)
        assertEquals(listOf("0000", "0000", "0000", "0000", "0000", "0000", "040a", "0411", "0404", "0406", "0501", "200 OK", "404 Not Found", "400 Bad Request", "0000", "0400", "0404"), status)
        assertEquals(listOf("printing 信.pdf", "printed 信.pdf null", "idle", "printing photo", "printed photo 1", "idle", "printing odd", "failed odd NOT_UNDERSTOOD", "idle"), notes.lines)
        assertArrayEquals(pdf, notes.files[0].readBytes()); assertEquals(1, pagesOf(notes.files[1]).size)
        assertEquals(9, answers[3].ipp.number("job-state")); assertEquals(2, answers[5].ipp.values["job-id"]!!.size)
        assertEquals("nothing left lying around", notes.files.toSet(), folder.listFiles()!!.filter { it.name.startsWith(IppServer.COMING) }.toSet())
    }

    @Test fun phoneFullOrCableGone() {
        val notes = Notes()
        val full = talk(server(notes, 1000), ask(2, Triple(0x42, "job-name", "big"), document = "%PDF-".toByteArray() + ByteArray(100_000)), ask(4))
        assertEquals(listOf(0x0505, 0), full.map { it.ipp.operation }); assertEquals("failed big NO_SPACE", notes.lines[1])
        val whole = ask(2, Triple(0x42, "job-name", "half"), document = "%PDF-".toByteArray() + ByteArray(100_000))
        var ended = false
        try { talk(server(notes), whole.copyOf(whole.size / 2)) } catch (_: IOException) { ended = true }
        assertTrue(ended); assertEquals("failed half NOT_UNDERSTOOD", notes.lines[4])
        assertEquals(0, folder.listFiles()!!.count { it.name.startsWith(IppServer.COMING) })
    }

    @Test fun noise() {
        val r = Random(11)
        val good = ask(2, Triple(0x42, "job-name", "x"), Triple(0x34, "media-col", ""), Triple(0x37, "", ""), document = pwg(listOf(picture(60, 10, 1, 2)), 60, 1))
        val s = server(Notes())
        repeat(4000) {
            val d = good.copyOf()
            repeat(1 + r.nextInt(5)) { d[r.nextInt(d.size)] = r.nextInt().toByte() }
            try { s.serve(ByteArrayInputStream(d), ByteArrayOutputStream()) } catch (_: IOException) { }
        }
        // Endless lines, endless headers, endless values
        for (d in listOf("GET ".toByteArray() + ByteArray(100_000) { 65 }, ("GET / HTTP/1.1\r\n" + "a: b\r\n".repeat(200)).toByteArray(), ("GET / HTTP/1.1\r\n" + List(200) { "a$it: b\r\n" }.joinToString("")).toByteArray(), "POST / HTTP/1.1\r\nContent-Length: -5\r\n\r\n".toByteArray())) {
            var ended = false
            try { s.serve(ByteArrayInputStream(d), ByteArrayOutputStream()) } catch (_: IOException) { ended = true }
            assertTrue(ended)
        }
        assertEquals("400 Bad Request", talk(s, ask(2, *Array(6000) { Triple(0x44, "a$it", "b") }))[0].status)
        assertNull(Http.read(ByteArrayInputStream(ByteArray(0)), ByteArrayOutputStream()))
    }

    /** The cable goes in the middle of a document, and the next question comes at once. */
    @Test fun nextConnectionIsNotTheRestOfTheLast() {
        val out = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        val p = UsbPrinter(server(Notes()), 2, {}) { if (it[0].toInt() == 1) out.add(it) }
        val whole = ask(2, Triple(0x42, "job-name", "x"), Triple(0x49, "document-format", "application/pdf"), document = "%PDF-1.4\n".toByteArray() + ByteArray(40_000) + "%%EOF\n".toByteArray())
        val get = "GET / HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()
        for (cut in listOf(1, 40, 200, 1000, 20_000, whole.size - 1)) {
            p.heard(byteArrayOf(0) + whole.copyOf(cut)); p.heard(byteArrayOf(0)); p.heard(byteArrayOf(0) + get)
            var said = ""
            while ("PlugAs PDF Printer" !in said) said += String((out.poll(5, java.util.concurrent.TimeUnit.SECONDS) ?: throw AssertionError("silent after $cut: $said")).let { it.copyOfRange(1, it.size) })
        }
        p.close()
    }

    @Test fun looks() {
        val d = PipeDevice.PRINTER
        val desc = d.descriptors()
        fun int(at: Int) = (3 downTo 0).fold(0) { a, i -> (a shl 8) or (desc[at + i].toInt() and 0xFF) }
        assertEquals(3, int(0)); assertEquals(desc.size, int(4)); assertEquals(7, int(8)); assertEquals(listOf(6, 6, 10), listOf(int(12), int(16), int(20)))
        // Two times an interface with one pipe each way, for a full speed cable
        assertEquals("09 04 00 00 02 07 01 04 01 07 05 01 02 40 00 00 07 05 82 02 40 00 00 09 04 01", desc.drop(24).take(26).joinToString(" ") { "%02x".format(it) })
        val strings = d.strings(); assertEquals(strings.size, strings[4].toInt() and 0xFF)
        assertArrayEquals(byteArrayOf(0x18), d.answer(PipeDevice.Setup(0xA1, 1, 0, 0, 1), emptyMap())); assertNull(d.answer(PipeDevice.Setup(0xA1, 9, 0, 0, 1), emptyMap()))
        val id = d.answer(PipeDevice.Setup(0xA1, 0, 0, 0, 1000), emptyMap())!!; assertEquals(id.size, id[0] * 256 + id[1]); assertTrue(String(id, 2, id.size - 2).startsWith("MFG:PlugAs;"))
    }
}
