// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import app.plugas.core.PipeDevice
import app.plugas.core.print.IppServer
import app.plugas.core.print.UsbPrinter
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

/**
 * Where printed pages end up. They stay in the app's own folder, which no other app can look into,
 * until the user opens, shares, keeps or deletes them.
 */
class PrintTray(private val app: Context, private val log: (String) -> Unit, private val changed: () -> Unit) : IppServer.Listener {
    class Paper(val file: File) {
        val name: String get() = file.name.removeSuffix(".pdf")
        val time: Long = file.lastModified()
        val size: Long = file.length()
        val uri: Uri get() = Uri.Builder().scheme("content").authority(PaperProvider.AUTHORITY).appendPath(file.name).build()
    }

    private val folder = folder(app)

    /** The document that is coming in right now, or null. The name may be empty. */
    @Volatile var coming: String? = null
        private set

    /** Why the last one did not make it. */
    @Volatile var failure: IppServer.Failure? = null
        private set

    @Volatile var papers: List<Paper> = look()
        private set

    private fun look() = folder.listFiles().orEmpty().filter { it.name.endsWith(".pdf") && !it.name.startsWith(IppServer.COMING) }
        .map { Paper(it) }.sortedByDescending { it.time }

    /** Always the same number, so that the computer takes it for the same printer the next time. */
    private val number: String
        get() {
            val notes = app.getSharedPreferences("printer", Context.MODE_PRIVATE)
            return notes.getString("number", null) ?: UUID.randomUUID().toString().also { notes.edit().putString("number", it).apply() }
        }

    fun start(send: (ByteArray) -> Unit): UsbPrinter {
        // Half a document from the last time, when the app was stopped in the middle.
        folder.listFiles().orEmpty().filter { it.name.startsWith(IppServer.COMING) }.forEach { it.delete() }
        failure = null
        coming = null
        return UsbPrinter(IppServer(folder.apply { mkdirs() }, number, this), PipeDevice.PRINTER.interfaces.size, log, send)
    }

    override fun onPrinting(name: String) {
        coming = name
        failure = null
        changed()
    }

    override fun onPrinted(name: String, file: File, pages: Int?) {
        synchronized(this) {
            if (!file.renameTo(free(tidy(name)))) log("printer: the file keeps its first name")
            papers = look()
        }
    }

    override fun onFailed(name: String, why: IppServer.Failure) {
        // Whoever cancelled on the computer knows.
        failure = why.takeIf { it != IppServer.Failure.CANCELLED }
    }

    override fun onIdle() {
        coming = null
        changed()
    }

    fun delete(paper: Paper) {
        synchronized(this) {
            paper.file.delete()
            papers = look()
        }
        changed()
    }

    private fun free(name: String): File {
        var n = 1
        while (true) {
            val f = File(folder, if (n == 1) "$name.pdf" else "$name ($n).pdf")
            if (!f.exists()) return f
            n++
        }
    }

    companion object {
        fun folder(app: Context) = File(app.filesDir, "prints")

        /** What the computer calls it, as far as a file may be called that. */
        fun tidy(name: String): String {
            val last = name.replace('\\', '/').substringAfterLast('/')
            val plain = last.map { if (it < ' ' || it in "\"*:<>?|\u007F" || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069') ' ' else it }
                .joinToString("").trim().trimStart('.').removeSuffix(".pdf").trim()
            var short = plain.take(80)
            // A name may not end in half a character, and files count bytes.
            while (short.toByteArray().size > 200 || short.lastOrNull()?.isHighSurrogate() == true) short = short.dropLast(1)
            return short.ifBlank { "PlugAs" }.let { if (it.startsWith(IppServer.COMING)) "_$it" else it }
        }
    }
}

/** Lets the one app that the user picks read the one document that the user picks, and nothing else. */
class PaperProvider : ContentProvider() {
    private fun file(uri: Uri): File {
        val name = uri.pathSegments.singleOrNull() ?: throw FileNotFoundException()
        // Only what is listed there, so no path can lead out of the folder.
        return PrintTray.folder(checkNotNull(context)).listFiles().orEmpty().firstOrNull { it.name == name && !name.startsWith(IppServer.COMING) }
            ?: throw FileNotFoundException()
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = "application/pdf"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read only")
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, wanted: Array<String>?, where: String?, with: Array<String>?, order: String?): MatrixCursor? {
        val f = try {
            file(uri)
        } catch (_: FileNotFoundException) {
            return null
        }
        val columns = (wanted ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
        return MatrixCursor(columns.toTypedArray(), 1).apply { addRow(columns.map { if (it == OpenableColumns.SIZE) f.length() else f.name }) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw SecurityException("read only")
    override fun delete(uri: Uri, where: String?, with: Array<String>?): Int = throw SecurityException("read only")
    override fun update(uri: Uri, values: ContentValues?, where: String?, with: Array<String>?): Int = throw SecurityException("read only")

    companion object {
        const val AUTHORITY = "app.plugas.prints"
    }
}
