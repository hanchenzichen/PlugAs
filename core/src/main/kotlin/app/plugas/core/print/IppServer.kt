// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.print

import app.plugas.core.PipeDevice
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * A printer whose paper is a PDF file. Runs in the app and without root, because all of this is about
 * what a computer sends. Any number of connections may use it at once.
 */
class IppServer(
    private val folder: File,
    private val uuid: String,
    private val listener: Listener,
    /** Millis since some moment; only differences count. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val room: () -> Long = { folder.usableSpace },
) {
    interface Listener {
        /** Something is coming in. [name] is what the computer calls it. */
        fun onPrinting(name: String)

        /** [pages] is null where only a PDF reader could tell. */
        fun onPrinted(name: String, file: File, pages: Int?)
        fun onFailed(name: String, why: Failure)
        fun onIdle()
    }

    enum class Failure { NO_SPACE, NOT_UNDERSTOOD, CANCELLED }

    private enum class State(val number: Int) { HELD(4), WORKING(5), CANCELLED(7), FAILED(8), DONE(9) }

    private class Job(val id: Int, val name: String, val user: String, val created: Int, @Volatile var state: State) {
        @Volatile var ended = 0
        @Volatile var pages = 0
        val over: Boolean get() = state.number >= State.CANCELLED.number
        var documents = 0
    }

    private val start = clock()
    private fun now() = ((clock() - start) / 1000).toInt() + 1
    private val numbers = AtomicInteger()
    private val jobs = ArrayList<Job>()

    /** One connection, until its end. */
    fun serve(input: InputStream, out: OutputStream) {
        while (true) {
            val ask = Http.read(input, out) ?: return
            // Computers also look for a fax and a scanner, each in a place of its own.
            if (ask.method != "POST" || ask.path.substringBefore('?').let { it != "/ipp/print" && it != "/" } || ask.headers["content-type"]?.startsWith("application/ipp") != true) {
                drain(ask.body)
                if (ask.method == "GET" && ask.path == "/") {
                    Http.answer(out, "200 OK", "text/plain; charset=utf-8", "PlugAs PDF Printer\n".toByteArray())
                } else Http.answer(out, "404 Not Found", "text/plain", ByteArray(0))
                continue
            }
            val answer = try {
                answer(Ipp.read(ask.body), ask.body)
            } catch (e: IOException) {
                // Within the question that is damage; at the end of the wire the next read tells.
                null
            }
            // Otherwise the rest would be taken for the next question.
            drain(ask.body)
            if (answer == null) Http.answer(out, "400 Bad Request", "text/plain", ByteArray(0)) else Http.answer(out, "200 OK", "application/ipp", answer)
        }
    }

    private fun drain(body: InputStream) {
        val waste = ByteArray(1 shl 14)
        while (body.read(waste) >= 0) Unit
    }

    private fun answer(ask: Ipp.Request, document: InputStream): ByteArray {
        val wanted = ask.texts("requested-attributes").toSet()
        fun plain(status: Int) = Ipp.Writer(ask, status).done()
        if (ask.major !in 1..2) return plain(BAD_VERSION)
        if (!ask.proper || ask.text("printer-uri") == null && ask.text("job-uri") == null) return plain(BAD_REQUEST)
        return when (ask.operation) {
            GET_PRINTER -> Ipp.Writer(ask, OK, wanted.takeIf { it.isNotEmpty() && it.none { w -> w in EVERYTHING } }).group(Ipp.PRINTER)
                .also { describe(it, address(ask), media = "media-col-database" in wanted) }.done()
            VALIDATE -> if (isKnown(ask)) plain(OK) else plain(BAD_FORMAT)
            PRINT -> {
                if (!isKnown(ask)) return plain(BAD_FORMAT)
                val job = create(ask)
                job(ask, take(job, ask, document), job)
            }
            CREATE -> job(ask, OK, create(ask))
            SEND -> {
                val job = find(ask) ?: return plain(NOT_FOUND)
                if (job.over) return plain(NOT_POSSIBLE)
                if (!isKnown(ask)) return plain(BAD_FORMAT)
                val last = ask.yes("last-document") ?: return plain(BAD_REQUEST)
                job(ask, take(job, ask, document, last), job)
            }
            CLOSE -> {
                val job = find(ask) ?: return plain(NOT_FOUND)
                if (!job.over) end(job, State.DONE)
                job(ask, OK, job)
            }
            CANCEL -> {
                val job = find(ask) ?: return plain(NOT_FOUND)
                if (job.over) return plain(NOT_POSSIBLE)
                end(job, State.CANCELLED)
                plain(OK)
            }
            CANCEL_MINE -> {
                synchronized(jobs) { jobs.filter { !it.over } }.forEach { end(it, State.CANCELLED) }
                plain(OK)
            }
            GET_JOB -> find(ask)?.let { j ->
                Ipp.Writer(ask, OK, wanted.takeIf { it.isNotEmpty() && it.none { w -> w in EVERYTHING } }).group(Ipp.JOB).also { describe(it, address(ask), j) }.done()
            } ?: plain(NOT_FOUND)
            GET_JOBS -> {
                val done = ask.text("which-jobs") == "completed"
                // Without a wish only the names, by the rules.
                val writer = Ipp.Writer(ask, OK, if (wanted.isEmpty()) setOf("job-uri", "job-id") else wanted.takeIf { it.none { w -> w in EVERYTHING } })
                val mine = ask.text("requesting-user-name").takeIf { ask.yes("my-jobs") == true }
                val some = synchronized(jobs) { jobs.filter { it.over == done && (mine == null || it.user == mine) }.let { if (done) it.reversed() else it } }.let { all -> ask.number("limit")?.let { all.take(maxOf(0, it)) } ?: all }
                for (j in some) describe(writer.group(Ipp.JOB), address(ask), j)
                writer.done()
            }
            IDENTIFY -> plain(OK)
            else -> plain(UNKNOWN_OPERATION)
        }
    }

    /** The computer's own idea of where we are, which over a cable is as good as any. */
    private fun address(ask: Ipp.Request) = (ask.text("printer-uri") ?: ask.text("job-uri") ?: "ipp://localhost/ipp/print")
        .takeIf { it.length <= 500 && it.startsWith("ipp") }?.substringBefore("/ipp/print")?.plus("/ipp/print") ?: "ipp://localhost/ipp/print"

    private fun isKnown(ask: Ipp.Request) = (ask.text("document-format") ?: ANYTHING).lowercase() in FORMATS &&
        (ask.text("compression") ?: "none") == "none"

    private fun create(ask: Ipp.Request): Job {
        val name = listOf("job-name", "document-name").firstNotNullOfOrNull { ask.text(it)?.trim()?.takeIf { n -> n.isNotEmpty() } }.orEmpty()
        val job = Job(numbers.incrementAndGet(), name.take(200), ask.text("requesting-user-name").orEmpty().take(100), now(), State.HELD)
        synchronized(jobs) {
            jobs.add(job)
            while (jobs.size > REMEMBERED) jobs.remove(jobs.firstOrNull { it.over } ?: jobs[0])
        }
        return job
    }

    private fun find(ask: Ipp.Request): Job? {
        val id = ask.number("job-id") ?: ask.text("job-uri")?.substringAfterLast('/')?.toIntOrNull() ?: return null
        return synchronized(jobs) { jobs.firstOrNull { it.id == id } }
    }

    private fun end(job: Job, state: State) = synchronized(jobs) {
        if (!job.over) {
            job.ended = now()
            job.state = state
        }
    }

    /** Stores one document. The answer is about whether it was understood; a computer looks at the job for the rest. */
    private fun take(job: Job, ask: Ipp.Request, document: InputStream, last: Boolean = true): Int {
        val head = ByteArray(8)
        var n = 0
        while (n < head.size) {
            val got = document.read(head, n, head.size - n)
            if (got < 0) break
            n += got
        }
        // "That was all" comes without a document.
        if (n == 0) {
            if (last) end(job, if (job.documents > 0) State.DONE else State.FAILED)
            return OK
        }
        job.state = State.WORKING
        job.documents++
        listener.onPrinting(job.name)
        val file = File(folder, "%s%d.pdf".format(COMING, numbers.incrementAndGet()))
        var failure: Failure? = null
        try {
            folder.mkdirs()
            val all = Watched(SequenceInputStream(ByteArrayInputStream(head, 0, n), document), job)
            val pages = store(all, String(head, 0, n, Charsets.ISO_8859_1), file)
            pages?.let { job.pages += it }
            if (job.state == State.CANCELLED) throw Cancelled()
            if (last) end(job, State.DONE) else job.state = State.HELD
            listener.onPrinted(job.name, file, pages)
            return OK
        } catch (e: Cancelled) {
            failure = Failure.CANCELLED
        } catch (e: Full) {
            failure = Failure.NO_SPACE
        } catch (e: IOException) {
            failure = Failure.NOT_UNDERSTOOD
            // The wire itself ended.
            if (e is EOFException) throw e
        } finally {
            if (failure != null) {
                file.delete()
                end(job, State.FAILED)
                listener.onFailed(job.name, failure)
            }
            listener.onIdle()
        }
        return when (failure) {
            Failure.NO_SPACE -> NO_ROOM
            Failure.NOT_UNDERSTOOD -> BROKEN_DOCUMENT
            else -> OK
        }
    }

    private fun store(from: InputStream, head: String, file: File): Int? {
        when {
            head.startsWith("%PDF") -> {
                FileOutputStream(file).use { from.copyTo(it, 1 shl 16) }
                return null
            }
            head.startsWith("RaS2") || head.startsWith("UNIRAST") -> PdfWriter(file).use { pdf ->
                Raster.convert(from.buffered(1 shl 16), pdf)
                pdf.finish()
                return pdf.count
            }
            head.startsWith("\u00FF\u00D8") -> {
                photo(from, file)
                return 1
            }
            else -> throw IOException("an unknown kind of document")
        }
    }

    /** On A4, as large as it goes with a small margin. */
    private fun photo(from: InputStream, file: File) {
        val raw = File(file.path + ".jpg")
        try {
            FileOutputStream(raw).use { from.copyTo(it, 1 shl 16) }
            val size = raw.inputStream().buffered().use { Jpeg.size(it) }
            val wide = size.width > size.height
            val scale = minOf((if (wide) A4_LONG else A4_SHORT) / size.width, (if (wide) A4_SHORT else A4_LONG) / size.height)
            PdfWriter(file).use { pdf ->
                pdf.page(size.width, size.height, size.color, size.width * scale, size.height * scale, "DCTDecode") { put ->
                    raw.inputStream().use { photo ->
                        val block = ByteArray(1 shl 16)
                        while (true) put(block, photo.read(block).takeIf { it > 0 } ?: break)
                    }
                }
                pdf.finish()
            }
        } finally {
            raw.delete()
        }
    }

    private class Full : IOException()
    private class Cancelled : IOException()

    /** Stops in the middle when the phone runs full or the computer has changed its mind. */
    private inner class Watched(private val from: InputStream, private val job: Job) : InputStream() {
        private var since = 0L

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (job.state == State.CANCELLED) throw Cancelled()
            if (since == 0L && room() < SPARE) throw Full()
            val n = from.read(b, off, len)
            if (n > 0) since += n
            if (since > LOOK_EVERY) since = 0
            return n
        }
    }

    private fun job(ask: Ipp.Request, status: Int, job: Job) =
        Ipp.Writer(ask, status).group(Ipp.JOB).also { describe(it, address(ask), job) }.done()

    private fun describe(w: Ipp.Writer, address: String, job: Job) {
        w.add(Ipp.URI, "job-uri", "$address/${job.id}")
        w.add(Ipp.INTEGER, "job-id", job.id)
        w.add(Ipp.URI, "job-printer-uri", address)
        w.add(Ipp.NAME, "job-name", job.name)
        w.add(Ipp.NAME, "job-originating-user-name", job.user)
        w.add(Ipp.ENUM, "job-state", job.state.number)
        w.add(
            Ipp.KEYWORD, "job-state-reasons",
            when (job.state) {
                State.HELD -> "job-incoming"
                State.WORKING -> "job-printing"
                State.CANCELLED -> "job-canceled-by-user"
                State.FAILED -> "aborted-by-system"
                State.DONE -> "job-completed-successfully"
            },
        )
        w.add(Ipp.INTEGER, "job-impressions-completed", job.pages)
        w.add(Ipp.INTEGER, "job-printer-up-time", now())
        w.add(Ipp.INTEGER, "time-at-creation", job.created)
        if (job.documents > 0) w.add(Ipp.INTEGER, "time-at-processing", job.created) else w.none("time-at-processing")
        if (job.over) w.add(Ipp.INTEGER, "time-at-completed", job.ended) else w.none("time-at-completed")
    }

    private class Paper(val name: String, val width: Int, val height: Int) {
        val size: Map<String, Any> = mapOf("x-dimension" to width, "y-dimension" to height)
        /** With the usual white edge and without. Linux can't cope with a printer that has only the second. */
        fun whole(edge: Int): Map<String, Any> = linkedMapOf(
            "media-size" to size, "media-bottom-margin" to edge, "media-left-margin" to edge, "media-right-margin" to edge, "media-top-margin" to edge,
            "media-source" to "main", "media-type" to "stationery",
        )

        val both: List<Map<String, Any>> get() = listOf(whole(EDGE), whole(0))
    }

    private fun describe(w: Ipp.Writer, address: String, media: Boolean) {
        val working = synchronized(jobs) { jobs.count { it.state == State.WORKING } }
        w.add(Ipp.URI, "printer-uri-supported", address)
        w.add(Ipp.KEYWORD, "uri-security-supported", "none")
        w.add(Ipp.KEYWORD, "uri-authentication-supported", "none")
        w.add(Ipp.NAME, "printer-name", "PlugAs")
        w.add(Ipp.TEXT, "printer-info", "PlugAs PDF Printer")
        w.add(Ipp.TEXT, "printer-location", "")
        w.add(Ipp.TEXT, "printer-make-and-model", "PlugAs PDF Printer")
        w.add(Ipp.TEXT, "printer-device-id", PipeDevice.PRINTER_ID)
        w.add(Ipp.URI, "printer-uuid", "urn:uuid:$uuid")
        w.add(Ipp.URI, "printer-more-info", address.replaceFirst("ipp", "http").substringBefore("/ipp/print") + "/")
        w.add(Ipp.ENUM, "printer-state", if (working > 0) 4 else 3)
        w.add(Ipp.KEYWORD, "printer-state-reasons", "none")
        w.add(Ipp.INTEGER, "printer-state-change-time", 1)
        w.add(Ipp.INTEGER, "printer-config-change-time", 1)
        w.add(Ipp.BOOLEAN, "printer-is-accepting-jobs", true)
        w.add(Ipp.INTEGER, "queued-job-count", working)
        w.add(Ipp.INTEGER, "printer-up-time", now())
        w.add(Ipp.KEYWORD, "ipp-versions-supported", "1.1", "2.0")
        w.add(Ipp.ENUM, "operations-supported", PRINT, VALIDATE, CREATE, SEND, CANCEL, GET_JOB, GET_JOBS, GET_PRINTER, CANCEL_MINE, CLOSE, IDENTIFY)
        w.add(Ipp.BOOLEAN, "multiple-document-jobs-supported", false)
        w.add(Ipp.KEYWORD, "multiple-operation-time-out-action", "process-job")
        w.add(Ipp.INTEGER, "multiple-operation-time-out", 120)
        w.add(Ipp.CHARSET, "charset-configured", "utf-8")
        w.add(Ipp.CHARSET, "charset-supported", "utf-8")
        w.add(Ipp.LANGUAGE, "natural-language-configured", "en")
        w.add(Ipp.LANGUAGE, "generated-natural-language-supported", "en")
        w.add(Ipp.MIME, "document-format-default", ANYTHING)
        w.add(Ipp.MIME, "document-format-supported", *FORMATS.toTypedArray())
        w.add(Ipp.KEYWORD, "compression-supported", "none")
        w.add(Ipp.KEYWORD, "pdl-override-supported", "attempted")
        w.add(Ipp.KEYWORD, "pdf-versions-supported", "adobe-1.7", "iso-32000-1_2008")
        w.add(Ipp.KEYWORD, "job-creation-attributes-supported", "copies", "media", "media-col", "orientation-requested", "output-bin", "print-color-mode", "print-quality", "printer-resolution", "sides")
        w.add(Ipp.KEYWORD, "which-jobs-supported", "completed", "not-completed")
        w.add(Ipp.KEYWORD, "identify-actions-default", "display")
        w.add(Ipp.KEYWORD, "identify-actions-supported", "display")

        w.add(Ipp.INTEGER, "copies-default", 1)
        w.range("copies-supported", 1, 1)
        w.add(Ipp.KEYWORD, "sides-default", "one-sided")
        w.add(Ipp.KEYWORD, "sides-supported", "one-sided")
        w.add(Ipp.BOOLEAN, "color-supported", true)
        w.add(Ipp.INTEGER, "pages-per-minute", 20)
        w.add(Ipp.INTEGER, "pages-per-minute-color", 20)
        // 3 is "none".
        w.add(Ipp.ENUM, "finishings-default", 3)
        w.add(Ipp.ENUM, "finishings-supported", 3)
        w.add(Ipp.KEYWORD, "print-color-mode-default", "color")
        w.add(Ipp.KEYWORD, "print-color-mode-supported", "auto", "color", "monochrome")
        w.add(Ipp.ENUM, "print-quality-default", 4)
        w.add(Ipp.ENUM, "print-quality-supported", 4, 5)
        w.add(Ipp.ENUM, "orientation-requested-default", 3)
        w.add(Ipp.ENUM, "orientation-requested-supported", 3, 4)
        w.add(Ipp.KEYWORD, "output-bin-default", "face-down")
        w.add(Ipp.KEYWORD, "output-bin-supported", "face-down")
        w.resolutions("printer-resolution-default", 300)
        w.resolutions("printer-resolution-supported", 300, 600)
        w.resolutions("pwg-raster-document-resolution-supported", 300, 600)
        w.add(Ipp.KEYWORD, "pwg-raster-document-type-supported", "sgray_8", "srgb_8")
        w.add(Ipp.KEYWORD, "pwg-raster-document-sheet-back", "normal")
        w.add(Ipp.KEYWORD, "urf-supported", "V1.4", "CP1", "W8", "SRGB24", "RS300-600", "IS1", "MT1", "OB10", "PQ4-5")

        w.add(Ipp.KEYWORD, "media-default", PAPERS[0].name)
        w.add(Ipp.KEYWORD, "media-ready", PAPERS[0].name, PAPERS[1].name)
        w.add(Ipp.KEYWORD, "media-supported", *PAPERS.map { it.name }.toTypedArray())
        w.collections("media-col-default", listOf(PAPERS[0].whole(EDGE)))
        w.collections("media-col-ready", PAPERS.take(2).flatMap { it.both })
        w.collections("media-size-supported", PAPERS.map { it.size })
        w.add(Ipp.KEYWORD, "media-col-supported", "media-bottom-margin", "media-left-margin", "media-right-margin", "media-size", "media-source", "media-top-margin", "media-type")
        for (side in listOf("bottom", "left", "right", "top")) w.add(Ipp.INTEGER, "media-$side-margin-supported", 0, EDGE)
        w.add(Ipp.KEYWORD, "media-source-supported", "main")
        w.add(Ipp.KEYWORD, "media-type-supported", "stationery")
        // Long, and by the rules only for those who ask for it by name.
        if (media) w.collections("media-col-database", PAPERS.flatMap { it.both })
    }

    companion object {
        /** How a file is called that nobody has given a name yet. */
        const val COMING = "coming-"

        private const val OK = 0
        private const val BAD_REQUEST = 0x0400
        private const val NOT_POSSIBLE = 0x0404
        private const val NOT_FOUND = 0x0406
        private const val BAD_FORMAT = 0x040A
        private const val BROKEN_DOCUMENT = 0x0411
        private const val UNKNOWN_OPERATION = 0x0501
        private const val BAD_VERSION = 0x0503
        private const val NO_ROOM = 0x0505

        private const val PRINT = 0x02
        private const val VALIDATE = 0x04
        private const val CREATE = 0x05
        private const val SEND = 0x06
        private const val CANCEL = 0x08
        private const val GET_JOB = 0x09
        private const val GET_JOBS = 0x0A
        private const val GET_PRINTER = 0x0B
        private const val CANCEL_MINE = 0x39
        private const val CLOSE = 0x3B
        private const val IDENTIFY = 0x3C

        private const val ANYTHING = "application/octet-stream"
        private val FORMATS = listOf("application/pdf", "image/pwg-raster", "image/urf", "image/jpeg", ANYTHING)
        private val EVERYTHING = setOf("all", "printer-description", "job-template", "job-description")

        /** In hundredths of a millimetre, as on many printers. */
        private const val EDGE = 423

        private const val REMEMBERED = 50
        private const val A4_SHORT = 595.28
        private const val A4_LONG = 841.89

        /** The phone needs some room for itself. */
        private const val SPARE = 300L shl 20
        private const val LOOK_EVERY = 4L shl 20

        /** In hundredths of a millimetre. */
        private val PAPERS = listOf(
            Paper("iso_a4_210x297mm", 21000, 29700),
            Paper("na_letter_8.5x11in", 21590, 27940),
            Paper("na_legal_8.5x14in", 21590, 35560),
            Paper("iso_a3_297x420mm", 29700, 42000),
            Paper("iso_a5_148x210mm", 14800, 21000),
            Paper("iso_a6_105x148mm", 10500, 14800),
            Paper("jis_b5_182x257mm", 18200, 25700),
            Paper("na_index-4x6_4x6in", 10160, 15240),
        )
    }
}
