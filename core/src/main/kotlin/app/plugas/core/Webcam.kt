// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.File

data class PictureSize(val width: Int, val height: Int, val fps: Int) {
    override fun toString() = "$width $height $fps"

    companion object {
        /** Null for the empty text that says that nobody is watching. */
        fun parse(text: String): PictureSize? {
            val n = text.trim().split(' ').map { it.toIntOrNull() ?: return null }
            return if (n.size == 3) PictureSize(n[0], n[1], n[2]) else null
        }
    }
}

/**
 * The camera as the computer sees it. Everything is laid down before plugging in: the computer picks
 * one of [SIZES], and the program in `native/plugcam.c` answers its questions about them.
 */
object Webcam {
    /** The first one is what programs get that don't ask for anything. */
    val SIZES = listOf(PictureSize(1280, 720, 30), PictureSize(1920, 1080, 30), PictureSize(640, 480, 30))

    /**
     * Bytes in one packet, 8000 times a second. Three times as much is allowed, but takes more memory
     * in the controller than some phones have left. The program has the same number.
     */
    const val PACKET = 1024

    /** What fits through the cable in the time of one picture, with a little left over. */
    fun limit(size: PictureSize): Int = (8000L * (PACKET - 2) * 85 / 100 / size.fps).toInt()

    fun build(function: File) {
        val control = File(function, "control/header/h")
        val streaming = File(function, "streaming/header/h")
        val format = File(function, "streaming/mjpeg/m")
        for (dir in listOf(control, streaming, format)) GadgetFs.mkdir(dir)
        for (s in SIZES) {
            val frame = File(format, "${s.height}p")
            GadgetFs.mkdir(frame)
            GadgetFs.write(File(frame, "wWidth"), s.width.toString())
            GadgetFs.write(File(frame, "wHeight"), s.height.toString())
            GadgetFs.write(File(frame, "dwMaxVideoFrameBufferSize"), (s.width * s.height * 2).toString())
            val interval = (10_000_000 / s.fps).toString()
            GadgetFs.write(File(frame, "dwFrameInterval"), interval)
            GadgetFs.write(File(frame, "dwDefaultFrameInterval"), interval)
        }
        GadgetFs.link(File(streaming, "m"), format)
        for (speed in listOf("fs", "hs", "ss")) GadgetFs.link(File(function, "streaming/class/$speed/h"), streaming)
        for (speed in listOf("fs", "ss")) GadgetFs.link(File(function, "control/class/$speed/h"), control)
        // Windows shows this name. Older kernels always say "UVC Camera".
        GadgetFs.writeOptional(File(function, "function_name"), "PlugAs")
        GadgetFs.write(File(function, "streaming_maxpacket"), PACKET.toString())
        // The phone sets its camera itself, so the computer gets no knobs. Older kernels don't let us
        // say so; there the program declines when the computer asks about them.
        GadgetFs.writeOptional(File(function, "control/processing/default/bmControls"), "0\n0")
        GadgetFs.writeOptional(File(function, "control/terminal/camera/default/bmControls"), "0\n0\n0")
    }

    /** What [build] made inside the function, in the order in which it can be removed. */
    fun parts(function: File): List<File> {
        val classes = listOf("control", "streaming").flatMap { GadgetFs.list(File(function, "$it/class")) }
        val format = File(function, "streaming/mjpeg/m")
        return classes.map { File(it, "h") } + File(function, "streaming/header/h/m") +
            GadgetFs.list(format).filter { it.isDirectory } + format +
            File(function, "streaming/header/h") + File(function, "control/header/h")
    }
}

/** Brings the camera's picture into the shape and place that a computer expects. */
object Frames {
    /** One of the three layers of a camera picture: brightness, or one of two for colour. */
    class Layer(val bytes: ByteArray, val rowStride: Int, val pixelStride: Int)

    /**
     * Turns the picture by [turn] degrees clockwise and scales it to [outWidth] x [outHeight], in the
     * NV21 order that Android's JPEG writer takes. A picture that lies like the target fills it, and
     * one that stands is shown whole between black bars.
     */
    fun nv21(y: Layer, u: Layer, v: Layer, width: Int, height: Int, turn: Int, outWidth: Int, outHeight: Int, out: ByteArray) {
        val size = outWidth * outHeight
        require(out.size >= size * 3 / 2) { "too small" }
        val aside = turn == 90 || turn == 270
        val w = if (aside) height else width
        val h = if (aside) width else height
        val byWidth = outWidth.toDouble() / w
        val byHeight = outHeight.toDouble() / h
        val scale = if ((w > h) == (outWidth > outHeight)) maxOf(byWidth, byHeight) else minOf(byWidth, byHeight)
        // Even numbers, because two by two dots share their colour.
        val shownWidth = minOf(outWidth, (w * scale / 2 + 0.01).toInt() * 2)
        val shownHeight = minOf(outHeight, (h * scale / 2 + 0.01).toInt() * 2)
        val left = (outWidth - shownWidth) / 4 * 2
        val top = (outHeight - shownHeight) / 4 * 2
        if (shownWidth < outWidth || shownHeight < outHeight) {
            java.util.Arrays.fill(out, 0, size, 0)
            java.util.Arrays.fill(out, size, size * 3 / 2, 128.toByte())
        }

        /** Where dot [i] of [shown] comes from, among [whole]. */
        fun from(i: Int, shown: Int, whole: Int) = ((i + 0.5 - shown / 2.0) / scale + whole / 2.0).toInt().coerceIn(0, whole - 1)

        /** The place in a layer is the sum of one number for the column and one for the row. */
        fun column(i: Int, l: Layer, half: Int) = from(i * half, shownWidth, w).let {
            when (turn) {
                90 -> (height - 1 - it) / half * l.rowStride
                180 -> (width - 1 - it) / half * l.pixelStride
                270 -> it / half * l.rowStride
                else -> it / half * l.pixelStride
            }
        }
        fun row(i: Int, l: Layer, half: Int) = from(i * half, shownHeight, h).let {
            when (turn) {
                90 -> it / half * l.pixelStride
                180 -> (height - 1 - it) / half * l.rowStride
                270 -> (width - 1 - it) / half * l.pixelStride
                else -> it / half * l.rowStride
            }
        }

        val columns = IntArray(shownWidth) { column(it, y, 1) }
        for (r in 0 until shownHeight) {
            val start = row(r, y, 1)
            var at = (top + r) * outWidth + left
            if (turn == 0 && y.pixelStride == 1 && scale == 1.0) System.arraycopy(y.bytes, start + columns[0], out, at, shownWidth)
            else for (c in columns) out[at++] = y.bytes[start + c]
        }
        val us = IntArray(shownWidth / 2) { column(it, u, 2) }
        val vs = IntArray(shownWidth / 2) { column(it, v, 2) }
        for (r in 0 until shownHeight / 2) {
            val uRow = row(r, u, 2)
            val vRow = row(r, v, 2)
            var at = size + (top / 2 + r) * outWidth + left
            for (c in us.indices) {
                out[at++] = v.bytes[vRow + vs[c]]
                out[at++] = u.bytes[uRow + us[c]]
            }
        }
    }
}
