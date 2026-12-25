// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageFormat
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import app.plugas.core.DeviceKind
import app.plugas.core.Frames
import app.plugas.core.PictureSize
import app.plugas.core.Webcam
import app.plugas.ui.Texts
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore

/**
 * Between the phone's camera and the computer: turns pictures into what the computer asked for, and
 * shows a plain card instead while the camera is off. Nothing is kept.
 */
class Feed(private val app: Context, private val send: (ByteArray) -> Unit) {
    /** What the computer is asking for now; null while no program there is looking. */
    @Volatile var wanted: PictureSize? = null
        private set

    /** Whether the camera's pictures may go out. */
    @Volatile var live = false
        private set

    /** For writing pictures small, which takes about as long as turning them. So each has a thread. */
    private val writer = Executors.newSingleThreadExecutor()
    private val small = ByteArrayOutputStream(300_000)
    private var quality = 80

    /** Two, so that one is filled while the other is written. */
    private var filled = ByteArray(0)
    private var free = ByteArray(0)
    private val slot = Semaphore(1)
    private var layers = Array(3) { ByteArray(0) }

    fun ask(size: PictureSize?) {
        wanted = size
        if (size != null && !live) cover()
    }

    fun go() {
        live = true
    }

    /** From here on the computer sees a card that says that the camera is off. */
    fun stop() {
        if (!live) return
        live = false
        cover()
    }

    private val ready: Boolean get() = wanted != null && live

    /** One picture of the camera, which has to be turned by [turn] degrees. On the camera's thread. */
    @Synchronized
    fun take(image: Image, turn: Int) {
        if (!ready) return
        val parts = image.planes.mapIndexed { i, p ->
            val bytes = p.buffer
            if (layers[i].size != bytes.remaining()) layers[i] = ByteArray(bytes.remaining())
            bytes.get(layers[i])
            Frames.Layer(layers[i], p.rowStride, p.pixelStride)
        }
        take(parts, image.width, image.height, turn)
    }

    @Synchronized
    fun take(parts: List<Frames.Layer>, width: Int, height: Int, turn: Int) {
        val size = wanted
        if (size == null || !ready) return
        val needed = size.width * size.height * 3 / 2
        if (free.size != needed) free = ByteArray(needed)
        Frames.nv21(parts[0], parts[1], parts[2], width, height, turn, size.width, size.height, free)
        // Waits while the last picture is still being written, so that nothing piles up. The camera skips what comes meanwhile.
        slot.acquire()
        val picture = free
        free = filled
        filled = picture
        writer.execute {
            try {
                write(picture, size)
            } finally {
                slot.release()
            }
        }
    }

    private fun write(picture: ByteArray, size: PictureSize) {
        val limit = Webcam.limit(size)
        val source = YuvImage(picture, ImageFormat.NV21, size.width, size.height, null)
        do {
            small.reset()
            source.compressToJpeg(Rect(0, 0, size.width, size.height), quality, small)
            val fits = small.size() <= limit
            // Down in large steps, because a late picture is worse than a coarse one, and up again slowly.
            if (!fits) quality -= 12 else if (small.size() < limit * 7 / 10 && quality < BEST) quality++
        } while (!fits && quality >= WORST)
        quality = quality.coerceIn(WORST, BEST)
        if (live && wanted == size && small.size() <= limit) send(small.toByteArray())
    }

    /** After whatever is being written, so that it is the last thing the computer sees. */
    private fun cover() = writer.execute {
        val size = wanted
        if (size == null || live) return@execute
        val card = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(card)
        canvas.drawColor(0xFF111318.toInt())
        val side = size.height / 5
        app.getDrawable(R.drawable.ic_videocam_off)?.apply {
            setTint(0xFFFFFFFF.toInt())
            setBounds((size.width - side) / 2, size.height / 2 - side, (size.width + side) / 2, size.height / 2)
            draw(canvas)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            textSize = size.height / 18f
        }
        canvas.drawText(Texts.WEBCAM_COVER, size.width / 2f, size.height / 2f + side * 0.55f, paint)
        val out = ByteArrayOutputStream()
        card.compress(Bitmap.CompressFormat.JPEG, 80, out)
        card.recycle()
        send(out.toByteArray())
    }

    private companion object {
        const val BEST = 92
        const val WORST = 20
    }
}
