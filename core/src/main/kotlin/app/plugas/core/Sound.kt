// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.File
import java.io.IOException
import kotlin.math.floor

/** The sound card as the computer sees it: loudspeakers and a microphone, always in signed 16 bit samples, lowest byte first. */
object SoundCard {
    const val SPEAKER_RATE = 48000
    const val SPEAKER_CHANNELS = 2

    /** Not 48000 too: older kernels then promise the computer packets that are a sample too short, and Windows declines. */
    const val MICROPHONE_RATE = 44100
    const val MICROPHONE_CHANNELS = 1

    /** The most that `native/plugsnd.c` sends at once. */
    const val BLOCK = 16384

    /**
     * Creates the function in [functions], and says which of the two kinds it is. The newer one comes
     * first, but only where its loudspeakers can go by the computer's clock: without that, Windows
     * refuses it, and the older kind is the better one. [avoid] are kinds that once crashed this phone.
     */
    fun build(functions: File, name: String, avoid: Set<String>): File {
        fun create(type: String, attribute: String): File? {
            val dir = File(functions, "$type.$name")
            if (type in avoid) return null
            try {
                GadgetFs.mkdir(dir)
            } catch (_: IOException) {
                return null
            }
            if (File(dir, attribute).exists()) return dir
            GadgetFs.remove(dir)
            return null
        }
        val dir = create("uac2", "c_sync") ?: create("uac1", "c_srate") ?: create("uac2", "c_srate")
            ?: throw IOException("no sound card in this kernel")
        // For the kernel "c" is what the phone records, so what the computer plays.
        GadgetFs.write(File(dir, "c_srate"), SPEAKER_RATE.toString())
        GadgetFs.write(File(dir, "c_chmask"), ((1 shl SPEAKER_CHANNELS) - 1).toString())
        GadgetFs.write(File(dir, "c_ssize"), "2")
        GadgetFs.write(File(dir, "p_srate"), MICROPHONE_RATE.toString())
        GadgetFs.write(File(dir, "p_chmask"), ((1 shl MICROPHONE_CHANNELS) - 1).toString())
        GadgetFs.write(File(dir, "p_ssize"), "2")
        GadgetFs.writeOptional(File(dir, "c_sync"), "adaptive")
        // Packets prepared ahead, so that a busy phone does not crackle.
        GadgetFs.writeOptional(File(dir, "req_number"), "8")
        GadgetFs.writeOptional(File(dir, "function_name"), "PlugAs")
        // The computer then turns the volume down itself, and nothing here has to follow its knobs.
        for (knob in listOf("p_mute", "p_volume", "c_mute", "c_volume")) GadgetFs.writeOptional(File(dir, "${knob}_present"), "0")
        return dir
    }

    /** What goes between the helper and the app for this device: sound, or a word about it. */
    sealed class Message {
        class Sound(val samples: ByteArray) : Message()
        class Speaker(val on: Boolean) : Message()
        class Microphone(val on: Boolean) : Message()

        /** How many samples of the microphone wait for the computer. */
        class Level(val samples: Int) : Message()

        companion object {
            /** Null for anything unknown. */
            fun parse(data: ByteArray): Message? {
                if (data.isEmpty()) return null
                if (data[0] == 'S'.code.toByte()) return Sound(data.copyOfRange(1, data.size))
                if (data[0] != 'T'.code.toByte()) return null
                val line = String(data, 1, data.size - 1, Charsets.US_ASCII)
                return when (line) {
                    "speaker on" -> Speaker(true)
                    "speaker off" -> Speaker(false)
                    "microphone on" -> Microphone(true)
                    "microphone off" -> Microphone(false)
                    else -> if (line.startsWith("level ")) line.substring(6).toIntOrNull()?.let { Level(it) } else null
                }
            }
        }
    }
}

/**
 * Two clocks are never equally fast: what the computer plays in an hour lasts a little longer or
 * shorter on the phone. This makes the sound that much faster or slower, which nobody hears, so that
 * the amount that waits stays near [target] samples and never runs dry or over.
 */
class Pace(private val rate: Int, private val target: Int) {
    private var level = target.toDouble()
    private var drift = 0.0

    /** Samples to read on for each one to write, after [waiting] samples were found waiting at the end of [samples] more. */
    fun step(waiting: Int, samples: Int): Double {
        val seconds = samples.toDouble() / rate
        // Slowly, because the amount jumps with every block that comes.
        level += (waiting - level) * (seconds / SMOOTH_SECONDS).coerceAtMost(1.0)
        val off = (level - target) / rate
        // What is always missing or always too much is the difference between the clocks, and is learnt.
        drift = (drift + off * seconds * LEARN).coerceIn(-LIMIT, LIMIT)
        return 1 + (drift + off * PULL).coerceIn(-LIMIT, LIMIT)
    }

    /** After a gap, when what waits was filled up anew. What was learnt about the clocks stays. */
    fun restart() {
        level = target.toDouble()
    }

    companion object {
        /** Half a percent is less than a tenth of a semitone. Clocks differ by a fiftieth of that. */
        const val LIMIT = 0.005
        private const val SMOOTH_SECONDS = 1.0
        private const val PULL = 0.2
        private const val LEARN = 0.01
    }
}

/** Reads sound a little faster or slower than it was made, with a smooth curve through the samples. */
class Stretch(private val channels: Int) {
    /** The last three samples of the block before. */
    private val before = ShortArray(3 * channels)

    /** Where the next sample is read, counted from the first of [before]. */
    private var at = 1.0

    /** Takes whole samples, [input] is not changed. */
    fun apply(input: ShortArray, step: Double): ShortArray {
        val all = before + input
        val samples = all.size / channels
        val count = if (at + 2 >= samples) 0 else floor((samples - 2 - at) / step).toInt() + 1
        val out = ShortArray(count * channels)
        var n = 0
        for (i in 0 until count) {
            val place = at + i * step
            val whole = place.toInt()
            if (whole + 2 >= samples) break
            val t = place - whole
            for (c in 0 until channels) {
                val a = all[(whole - 1) * channels + c].toDouble()
                val b = all[whole * channels + c].toDouble()
                val d = all[(whole + 1) * channels + c].toDouble()
                val e = all[(whole + 2) * channels + c].toDouble()
                val v = b + 0.5 * t * (d - a + t * (2 * a - 5 * b + 4 * d - e + t * (3 * (b - d) + e - a)))
                out[n * channels + c] = Math.round(v).coerceIn(-32768, 32767).toInt().toShort()
            }
            n++
        }
        at += n * step - (samples - 3)
        all.copyInto(before, 0, all.size - before.size)
        return if (n == count) out else out.copyOf(n * channels)
    }

    fun clear() {
        before.fill(0)
        at = 1.0
    }
}

fun ByteArray.toSamples(): ShortArray = ShortArray(size / 2) { ((this[it * 2].toInt() and 0xFF) or (this[it * 2 + 1].toInt() shl 8)).toShort() }

fun ShortArray.toBytes(): ByteArray = ByteArray(size * 2) { (this[it / 2].toInt() shr (it % 2 * 8)).toByte() }

/** How loud a block is, from 0 to 1, along the way that ears judge it: 0 is 60 dB below the loudest. */
fun ShortArray.loudness(): Float {
    if (isEmpty()) return 0f
    var sum = 0.0
    for (s in this) sum += s.toDouble() * s
    val level = Math.sqrt(sum / size) / 32768
    return if (level <= 0.001) 0f else (1 + Math.log10(level) / 3).coerceIn(0.0, 1.0).toFloat()
}
