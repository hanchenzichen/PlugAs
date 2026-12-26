// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.SystemClock
import app.plugas.core.Pace
import app.plugas.core.SoundCard
import app.plugas.core.Stretch
import app.plugas.core.loudness
import app.plugas.core.toBytes
import app.plugas.core.toSamples
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * The phone's loudspeaker and microphone while it is a sound card. The microphone is only open while a
 * program on the computer records, the user has not turned it off, and the app is in sight. Nothing is kept.
 */
class SoundBox(private val app: Context, private val log: (String) -> Unit, private val changed: () -> Unit, private val send: (ByteArray) -> Unit) {
    /** The computer plays something, or records. */
    @Volatile var playing = false
        private set
    @Volatile var recording = false
        private set

    /** The user's wishes. */
    @Volatile var loud = true
        set(v) {
            field = v
            player?.turn()
        }
    @Volatile var open = true
        set(v) {
            field = v
            look()
        }

    /** The page with the microphone's button is in sight. */
    @Volatile var seen = false
        set(v) {
            field = v
            look()
        }

    /** Another app has the microphone, or the phone has none. */
    @Volatile var failed = false
        private set

    /** How loud it is now, from 0 to 1. */
    @Volatile var speakerLevel = 0f
        private set
    @Volatile var microphoneLevel = 0f
        private set

    /** Whether somebody could be heard on the computer now. */
    val live: Boolean get() = listener != null

    private var player: Player? = null
    private var listener: Listener? = null

    fun mayRecord() = app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** What the root helper passes on. On its reading thread, and never waits. */
    fun heard(data: ByteArray) {
        when (val m = SoundCard.Message.parse(data)) {
            // What was still on its way when it ended would start it once more, for good.
            is SoundCard.Message.Sound -> synchronized(this) { if (playing) player ?: Player().also { player = it } else null }?.take(m.samples)
            is SoundCard.Message.Speaker -> {
                play(m.on)
                changed()
            }
            is SoundCard.Message.Microphone -> {
                recording = m.on
                failed = false
                look()
                changed()
            }
            is SoundCard.Message.Level -> listener?.level(m.samples)
            null -> Unit
        }
    }

    /** Opens the microphone or lets go of it, as things stand. */
    fun look(): Unit = synchronized(this) {
        val wanted = recording && open && seen && !failed && mayRecord()
        val now = listener
        if (wanted && now == null) listener = Listener()
        if (!wanted && now != null) {
            listener = null
            now.end()
        }
    }

    fun retry() {
        failed = false
        look()
    }

    /** Unplugged: silence, both ways. */
    fun stop() {
        recording = false
        play(false)
        look()
    }

    private fun play(on: Boolean) = synchronized(this) {
        playing = on
        if (!on) {
            player?.end()
            player = null
        }
    }

    /** Plays what the computer plays, a moment later, at the pace of this phone's own clock. */
    private inner class Player {
        private val queue = LinkedBlockingQueue<ShortArray>()
        private val queued = AtomicInteger()
        @Volatile private var ended = false
        @Volatile private var track: AudioTrack? = null

        /** Another app needs quiet, for a call for example. */
        @Volatile private var hush = 1f
        private val manager = app.getSystemService(AudioManager::class.java)
        private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes).setOnAudioFocusChangeListener {
            hush = when (it) {
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> 0.25f
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> 0f
                // Also when another app starts playing for good: Android would never say when that is over.
                else -> 1f
            }
            turn()
        }.build()

        init {
            thread(name = "sound-play", isDaemon = true) { run() }
        }

        fun take(bytes: ByteArray) {
            // A second behind means that nothing plays it. Old sound is worth nothing.
            if (queued.get() > SoundCard.SPEAKER_RATE) return
            val block = bytes.toSamples()
            queued.addAndGet(block.size / CHANNELS)
            queue.add(block)
        }

        fun turn() {
            try {
                track?.setVolume(if (loud) hush else 0f)
            } catch (_: IllegalStateException) {
                // Just let go of.
            }
        }

        fun end() {
            ended = true
            queue.add(ShortArray(0))
        }

        private fun run() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
            try {
                val t = speaker()
                track = t
                manager?.requestAudioFocus(focus)
                turn()
                play(t)
            } catch (e: RuntimeException) {
                log("speaker: $e")
            } finally {
                speakerLevel = 0f
                manager?.abandonAudioFocusRequest(focus)
                track?.release()
                track = null
            }
        }

        private fun play(t: AudioTrack) {
            // Room for a hiccup on top of what always waits in Android's own hands.
            val target = t.bufferSizeInFrames + SoundCard.SPEAKER_RATE * SPARE_MILLIS / 1000
            val pace = Pace(SoundCard.SPEAKER_RATE, target)
            val stretch = Stretch(CHANNELS)
            var written = 0L
            var filling = true
            var gaps = 0
            t.play()
            while (!ended) {
                if (filling) {
                    if (queued.get() < target) {
                        Thread.sleep(3)
                        continue
                    }
                    filling = false
                }
                // Far too much waits after a hiccup. Better one gap than to stay behind for good.
                while (queued.get() > target * 3) queued.addAndGet(-(queue.poll() ?: break).size / CHANNELS)
                val block = queue.poll(EMPTY_MILLIS, TimeUnit.MILLISECONDS)
                if (block == null) {
                    filling = true
                    gaps++
                    pace.restart()
                    stretch.clear()
                    continue
                }
                if (block.isEmpty()) continue
                val samples = block.size / CHANNELS
                val waiting = queued.addAndGet(-samples) + samples + (written - (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL)).toInt().coerceIn(0, t.bufferSizeInFrames)
                val out = stretch.apply(block, pace.step(waiting, samples))
                speakerLevel = if (loud) block.loudness() else 0f
                val n = t.write(out, 0, out.size, AudioTrack.WRITE_BLOCKING)
                if (n < 0) throw IllegalStateException("write: $n")
                written = (written + n / CHANNELS) and 0xFFFFFFFFL
            }
            log("speaker: ${t.bufferSizeInFrames} waiting in Android, $gaps gaps, ${t.underrunCount} underruns")
        }

        private fun speaker(): AudioTrack {
            val least = AudioTrack.getMinBufferSize(SoundCard.SPEAKER_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            return AudioTrack.Builder().setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(SoundCard.SPEAKER_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setBufferSizeInBytes(maxOf(least, SoundCard.SPEAKER_RATE * CHANNELS * 2 * LEAST_MILLIS / 1000)).build()
        }
    }

    /** Sends what the microphone hears, at the pace of the computer. */
    private inner class Listener {
        @Volatile private var ended = false

        /** What waited for the computer when the helper last counted, when that was, and what was sent since. */
        private var counted = 0
        private var countedAt = 0L
        private var since = 0

        init {
            thread(name = "sound-listen", isDaemon = true) { run() }
        }

        @Synchronized
        fun level(samples: Int) {
            counted = samples
            countedAt = SystemClock.elapsedRealtimeNanos()
            since = 0
        }

        /** What waits there by now, or null as long as nobody has counted. */
        @Synchronized
        private fun waiting(): Int? {
            if (countedAt == 0L) return null
            val gone = (SystemClock.elapsedRealtimeNanos() - countedAt) * SoundCard.MICROPHONE_RATE / 1_000_000_000
            return maxOf(0, counted + since - gone.toInt())
        }

        @Synchronized
        private fun add(samples: Int) {
            since += samples
        }

        fun end() {
            ended = true
        }

        @SuppressLint("MissingPermission") // [look] has asked, and a change of mind since is caught.
        private fun run() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            var record: AudioRecord? = null
            try {
                val rate = SoundCard.MICROPHONE_RATE
                val least = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val r = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least, rate * 2 / 10))
                record = r
                r.startRecording()
                if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("taken")
                val target = rate * AHEAD_MILLIS / 1000
                val pace = Pace(rate, target)
                val stretch = Stretch(1)
                val block = ShortArray(rate / 100)
                var left = 0
                while (!ended) {
                    val n = r.read(block, 0, block.size)
                    if (n < 0) throw IllegalStateException("read: $n")
                    // Another app has the microphone: Android then gives silence and no error.
                    val got = if (n == block.size) block else block.copyOf(n)
                    microphoneLevel = got.loudness()
                    val waiting = waiting()
                    if (waiting != null && waiting > target * 4) {
                        // The computer is far behind. Old sound is worth nothing.
                        left++
                        pace.restart()
                        continue
                    }
                    val out = stretch.apply(got, if (waiting == null) 1.0 else pace.step(waiting, n))
                    if (ended || out.isEmpty()) continue
                    add(out.size)
                    send(out.toBytes())
                }
                if (left > 0) log("microphone: $left blocks left out")
            } catch (e: Exception) {
                // No right to it, taken, or not there.
                log("microphone: $e")
                failed = !ended
                look()
                changed()
            } finally {
                microphoneLevel = 0f
                record?.release()
            }
        }
    }

    private companion object {
        const val CHANNELS = SoundCard.SPEAKER_CHANNELS
        const val LEAST_MILLIS = 20
        const val SPARE_MILLIS = 40
        const val EMPTY_MILLIS = 60L
        const val AHEAD_MILLIS = 50
    }
}
