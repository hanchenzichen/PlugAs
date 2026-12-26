// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecList
import android.media.MediaFormat
import android.view.Surface
import app.plugas.core.screen.ScreenMode
import app.plugas.core.screen.ScreenSize
import app.plugas.ui.SinceApi
import java.util.ArrayDeque
import kotlin.concurrent.thread

/**
 * Shows the computer's pictures and plays its sound, both at once and not at the time written on them:
 * on a second screen, late is worse than uneven. What the phone can't keep up with is left out.
 *
 * Worked on one real phone (Android 13) with a Windows computer. The delay was not measured.
 */
@SinceApi(33)
class ScreenPlayer(private val log: (String) -> Unit) {
    /** Width and height of the picture as it is shown, on any thread. */
    @Volatile var onSize: (Int, Int) -> Unit = { _, _ -> }

    /** What the computer picked. */
    @Volatile var mode: ScreenSize? = null

    /**
     * By how many degrees a wide picture is turned to the right before it is shown. A computer whose screen
     * stands upright lays the picture on its side, as if somebody had turned the monitor. A picture that
     * comes upright stays as it is.
     */
    var turn = 0
        set(v) = synchronized(lock) {
            if (field == v) return
            field = v
            // A decoder learns this only when it starts, and it can only start with a whole picture. The next one is asked for.
            if (codec != null) endCodec()
        }

    /** What the running decoder does. */
    @Volatile var turned = 0
        private set

    /** The decoder failed again and again, so there is no use in going on. */
    @Volatile var broken = false
        private set

    private val lock = Object()
    private var surface: Surface? = null
    private var codec: MediaCodec? = null
    private var running = false
    private var failures = 0
    private var track: AudioTrack? = null

    /** When pictures went in, to tell how long the decoder takes. */
    private val waiting = ArrayDeque<Long>()
    private var shown = 0
    private var skipped = 0
    private var nanos = 0L

    /** The best size that this phone can show without falling behind. */
    val best: ScreenMode by lazy { ScreenMode.values().lastOrNull { can(it.size) } ?: ScreenMode.VGA }

    fun can(m: ScreenSize) = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
            !c.isEncoder && TYPE in c.supportedTypes &&
                c.getCapabilitiesForType(TYPE).videoCapabilities?.areSizeAndRateSupported(m.width, m.height, m.fps.toDouble()) == true
        }
    } catch (_: RuntimeException) {
        // Some phones answer nonsense. This size is one that all of them must know.
        m == ScreenMode.HD30.size
    }

    fun start() = synchronized(lock) {
        running = true
        broken = false
        failures = 0
        shown = 0
        skipped = 0
        nanos = 0
        mode = null
    }

    fun stop() = synchronized(lock) {
        if (!running) return
        running = false
        if (shown > 0) log("$shown pictures shown, $skipped left out, decoder ${nanos / shown / 1000} us")
        endCodec()
        blind?.release()
        blindTexture?.release()
        blind = null
        blindTexture = null
        track?.let {
            track = null
            runCatching { it.pause() }
            it.release()
        }
        Unit
    }

    /** Where to show it, or null when that goes away. Nothing draws there any more once this returns. */
    fun show(where: Surface?): Unit = synchronized(lock) {
        surface = where
        val c = codec ?: return
        try {
            // The decoder goes on out of sight, or it would need a whole picture again, and until then all is black.
            c.setOutputSurface(where ?: nowhere())
            if (where == null) return
        } catch (e: RuntimeException) {
            // Some decoders can't change over. Then it starts anew.
            log("decoder: other surface refused, $e")
            endCodec()
        }
    }

    /** Takes pictures and shows none. */
    private fun nowhere(): Surface = blind ?: Surface(SurfaceTexture(false).also { blindTexture = it }).also { blind = it }
    private var blind: Surface? = null
    private var blindTexture: SurfaceTexture? = null

    /** False if the decoder can only go on with a picture that needs no other one. */
    fun picture(data: ByteArray, micros: Long, key: Boolean): Boolean = synchronized(lock) {
        val to = surface
        // Out of sight before the first picture. Asking for one then would only cost the computer something.
        if (!running || broken || to == null && codec == null) return true
        if (codec == null && !key) return false
        try {
            val c = codec ?: begin(checkNotNull(to))
            val i = c.dequeueInputBuffer(PATIENCE_US)
            val buffer = if (i >= 0) c.getInputBuffer(i) else null
            if (buffer == null || buffer.capacity() < data.size) {
                skipped++
                // Whatever comes next builds on this one, so it starts anew.
                endCodec()
                return false
            }
            buffer.clear()
            buffer.put(data)
            waiting.addLast(System.nanoTime())
            c.queueInputBuffer(i, 0, data.size, micros, 0)
            return true
        } catch (e: RuntimeException) {
            failed(e)
        } catch (e: java.io.IOException) {
            failed(e)
        }
        return false
    }

    private fun failed(e: Exception) {
        log("decoder: $e")
        endCodec()
        if (++failures >= MOST_FAILURES) broken = true
    }

    private fun begin(to: Surface): MediaCodec {
        val m = mode ?: best.size
        turned = if (m.upright) 0 else turn
        val (long, short) = ScreenMode.FULL60.size.run { width to height }
        val format = MediaFormat.createVideoFormat(TYPE, m.width, m.height).apply {
            setInteger(MediaFormat.KEY_MAX_WIDTH, if (m.upright) short else long)
            setInteger(MediaFormat.KEY_MAX_HEIGHT, if (m.upright) long else short)
            if (turned != 0) setInteger(MediaFormat.KEY_ROTATION, turned)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, LARGEST)
            // At once, please.
            setInteger(MediaFormat.KEY_PRIORITY, 0)
        }
        val c = MediaCodec.createDecoderByType(TYPE)
        try {
            if (isQuick(c)) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            c.configure(format, to, null, 0)
            c.start()
        } catch (e: RuntimeException) {
            c.release()
            throw e
        }
        codec = c
        tell(m.width, m.height)
        thread(name = "screen-show", isDaemon = true) { drain(c) }
        return c
    }

    private fun isQuick(c: MediaCodec) = try {
        c.codecInfo.getCapabilitiesForType(TYPE).isFeatureSupported(CodecCapabilities.FEATURE_LowLatency)
    } catch (_: RuntimeException) {
        false
    }

    /** Puts each picture on the screen as soon as it is ready, and only the newest if there are several. */
    private fun drain(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var held = -1
        try {
            while (synchronized(lock) { codec === c }) {
                val i = c.dequeueOutputBuffer(info, if (held >= 0) 0 else 50_000)
                when {
                    i >= 0 -> {
                        if (held >= 0) c.releaseOutputBuffer(held, false)
                        held = i
                        synchronized(lock) {
                            waiting.pollFirst()?.let { nanos += System.nanoTime() - it }
                            shown++
                            failures = 0
                        }
                    }
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = c.outputFormat
                        // One that has been replaced meanwhile has no say any more.
                        synchronized(lock) { if (codec === c) tellSize(format) }
                    }
                    held >= 0 -> {
                        c.releaseOutputBuffer(held, synchronized(lock) { surface != null })
                        held = -1
                    }
                }
            }
        } catch (e: IllegalStateException) {
            // Ended from the other side, or it broke.
            synchronized(lock) { if (codec === c) failed(e) }
        }
    }

    private fun tellSize(f: MediaFormat) {
        // The picture may be smaller than what the decoder works with, 1080 lines instead of 1088.
        val cut = f.containsKey("crop-right") && f.containsKey("crop-bottom")
        val w = if (cut) f.getInteger("crop-right") - f.getInteger("crop-left", 0) + 1 else f.getInteger(MediaFormat.KEY_WIDTH)
        val h = if (cut) f.getInteger("crop-bottom") - f.getInteger("crop-top", 0) + 1 else f.getInteger(MediaFormat.KEY_HEIGHT)
        if (w > 0 && h > 0) tell(w, h)
    }

    private fun tell(w: Int, h: Int) = if (turned % 180 == 0) onSize(w, h) else onSize(h, w)

    private fun endCodec() {
        val c = codec ?: return
        codec = null
        waiting.clear()
        runCatching { c.stop() }
        c.release()
    }

    /** 48000 numbers a second for each ear. What finds no room is left out, so that the sound never falls behind. */
    fun sound(data: ByteArray): Unit = synchronized(lock) {
        if (!running) return
        try {
            val t = track ?: speaker().also { track = it }
            t.write(data, 0, data.size, AudioTrack.WRITE_NON_BLOCKING)
        } catch (e: RuntimeException) {
            log("sound: $e")
        }
    }

    private fun speaker(): AudioTrack {
        val least = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setBufferSizeInBytes(maxOf(least, RATE * 4 * SOUND_MS / 1000))
            .build().apply { play() }
    }

    private companion object {
        const val TYPE = MediaFormat.MIMETYPE_VIDEO_AVC
        const val PATIENCE_US = 20_000L
        const val LARGEST = 2 shl 20
        const val MOST_FAILURES = 4
        const val RATE = 48000
        const val SOUND_MS = 80
    }
}
