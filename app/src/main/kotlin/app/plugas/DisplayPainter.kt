// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import app.plugas.core.screen.UsbDisplay
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Brings the picture of a screen on the cable to the phone's, on a thread of its own: the computer
 * waits for nobody, so pictures that come faster than they can be shown are left out.
 */
class DisplayPainter(private val display: UsbDisplay, val holder: SurfaceHolder) {
    @Volatile private var open = true
    private val main = Handler(Looper.getMainLooper())
    private val bell = Object()
    private var due = true
    private var bitmap: Bitmap? = null

    private val worker = thread(name = "display-paint", isDaemon = true) {
        try {
            while (open) {
                synchronized(bell) {
                    while (!due) bell.wait()
                    due = false
                }
                try {
                    if (open) paint()
                } catch (_: IllegalStateException) {
                    // The surface went away in the middle. A new one brings a painter of its own.
                } catch (_: IllegalArgumentException) {
                }
            }
        } catch (_: InterruptedException) {
        }
    }

    init {
        display.onPicture = { again() }
    }

    /** There is something new to see. */
    fun again() = synchronized(bell) {
        due = true
        bell.notifyAll()
    }

    /** Nothing draws on the surface any more once this returns. */
    fun close() {
        open = false
        display.onPicture = {}
        worker.interrupt()
        try {
            worker.join(1000)
        } catch (_: InterruptedException) {
        }
    }

    private fun paint() {
        val picture = synchronized(display.lock) {
            val f = display.frame ?: return
            val b = bitmap?.takeIf { it.width == f.width && it.height == f.height } ?: Bitmap.createBitmap(f.width, f.height, Bitmap.Config.RGB_565).also { bitmap = it }
            b.copyPixelsFromBuffer(ByteBuffer.wrap(f.dots))
            b
        }
        // The phone's hardware makes it as large as the place that it gets.
        val size = holder.surfaceFrame
        if (size.width() != picture.width || size.height() != picture.height) {
            // Only the thread of the screen may ask for that. The surface says so when it is done.
            main.post { if (open) holder.setFixedSize(picture.width, picture.height) }
            return
        }
        val canvas = holder.lockCanvas() ?: return
        try {
            canvas.drawBitmap(picture, 0f, 0f, null)
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
    }
}
