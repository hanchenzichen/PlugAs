// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.screen

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A picture size that the computer may choose, by its place in the standard's list of television sizes. */
enum class ScreenMode(val bit: Int, val width: Int, val height: Int, val fps: Int) {
    VGA(0, 640, 480, 60),
    HD30(5, 1280, 720, 30),
    HD60(6, 1280, 720, 60),
    FULL30(7, 1920, 1080, 30),
    FULL60(8, 1920, 1080, 60),
    ;

    val size get() = ScreenSize(width, height, fps)

    companion object {
        /** What the computer chose: exactly one bit is set in the first of the three lists. */
        fun chosen(formats: String): ScreenMode? {
            val list = formats.split(' ').getOrNull(4)?.toLongOrNull(16) ?: return null
            return values().firstOrNull { list == 1L shl it.bit }
        }

        /** Or a size that is in none of the lists, taken from what the screen said about itself. Only one of those counts. */
        fun preferred(words: String, from: List<ScreenSize>): ScreenSize? {
            val f = words.trim().split(' ')
            val width = f.getOrNull(1)?.toIntOrNull(16) ?: return null
            val height = f.getOrNull(5)?.toIntOrNull(16) ?: return null
            return from.firstOrNull { it.width == width && it.height == height }
        }
    }
}

/**
 * The phone's end of a wireless screen (Wi-Fi Display, which Windows opens with Win+K): answers the
 * computer's questions, then asks for the picture. The pictures come another way, see [StreamReader].
 * [run] returns when the computer ends it.
 */
class WfdSink(
    private val input: InputStream,
    private val output: OutputStream,
    private val name: String,
    /** The best size that the phone can show. Smaller ones are offered as well. */
    private val best: ScreenMode,
    private val port: Int,
    /** Upright sizes that the phone would like, best first. Nothing is said about them if there are none. */
    private val upright: List<ScreenSize>,
    /** The user wants to touch the computer's picture. Otherwise nothing is said about it. */
    private val touch: Boolean,
    private val events: Events,
) {
    interface Events {
        /** Null for a choice that was not on offer. */
        fun onMode(size: ScreenSize?)
        fun onPlaying()

        /** The computer takes fingers, or null: no more. Never called unless they were offered. */
        fun onTouch(way: TouchWay?)
    }

    private var counter = 0
    private val asked = HashMap<String, String>()
    private var url = ""
    @Volatile private var session: String? = null
    private var playing = false

    fun run() {
        try {
            while (true) {
                val m = Rtsp.read(input) ?: return
                if (m.isAnswer) heard(m) else if (!answer(m)) return
            }
        } finally {
            session = null
        }
    }

    /** False if that was the end. */
    private fun answer(m: Rtsp): Boolean {
        val number = "CSeq" to (m["CSeq"] ?: "0")
        when (m.method) {
            "OPTIONS" -> {
                reply(number, listOf("Public" to "org.wfa.wfd1.0, GET_PARAMETER, SET_PARAMETER"))
                ask("OPTIONS", "*", listOf("Require" to "org.wfa.wfd1.0"))
            }
            // Without a question it only wants to know whether we are still here.
            "GET_PARAMETER" -> reply(number, body = m.lines.keys.joinToString("") { "$it: ${able(it)}\r\n" })
            "SET_PARAMETER" -> {
                val lines = m.lines
                val liked = lines["wfd_preferred_display_mode"]?.let { ScreenMode.preferred(it, upright) }
                if (liked != null) events.onMode(liked)
                else lines["wfd_video_formats"]?.let { events.onMode(ScreenMode.chosen(it)?.size) }
                if (touch) lines["wfd_uibc_capability"]?.let { events.onTouch(TouchWay.of(it)) }
                if (touch && lines["wfd_uibc_setting"] == "disable") events.onTouch(null)
                lines["wfd_presentation_URL"]?.let { url = it.substringBefore(' ') }
                reply(number)
                when (lines["wfd_trigger_method"]) {
                    "SETUP" -> ask("SETUP", url, listOf("Transport" to "RTP/AVP/UDP;unicast;client_port=$port"))
                    "PLAY" -> ask("PLAY", url, emptyList())
                    "PAUSE" -> ask("PAUSE", url, emptyList())
                    "TEARDOWN" -> {
                        ask("TEARDOWN", url, emptyList())
                        return false
                    }
                }
            }
            "TEARDOWN" -> {
                reply(number)
                return false
            }
            else -> Rtsp.write(output, "RTSP/1.0 501 Not Implemented", listOf(number))
        }
        return true
    }

    private fun heard(m: Rtsp) {
        val method = synchronized(asked) { asked.remove(m["CSeq"]) } ?: return
        if (m.status != 200) {
            // It may refuse to send a fresh picture, and an end is an end. Without the others there is no picture at all.
            if (method == "SET_PARAMETER" || method == "TEARDOWN") return
            throw IOException("$method: ${m.first}")
        }
        when (method) {
            "SETUP" -> {
                session = m["Session"]?.substringBefore(';') ?: throw IOException("no session")
                ask("PLAY", url, emptyList())
            }
            "PLAY" -> if (!playing) {
                playing = true
                events.onPlaying()
            }
        }
    }

    /** What this screen can do, in the standard's own words. "none" is right for everything unknown. */
    private fun able(question: String): String = when (question) {
        "wfd_video_formats" -> {
            var sizes = 0L
            for (mode in ScreenMode.values()) if (mode.ordinal <= best.ordinal) sizes = sizes or (1L shl mode.bit)
            val rest = "%08X 00000000 00000000 00 0000 0000 00 none none".format(sizes)
            // Both kinds of H.264 that the standard knows, up to level 4.2.
            // The second number says whether it may pick one of the sizes in the EDID instead.
            "%02X %02X 01 10 %s, 02 10 %s".format(best.bit shl 3, if (upright.isEmpty()) 0 else 1, rest, rest)
        }
        "wfd_display_edid" -> if (upright.isEmpty()) "none" else Edid.said(Edid.of("PlugAs", upright))
        "wfd_uibc_capability" -> if (touch) TouchWay.OFFER else "none"
        // 48000 numbers a second for two ears, not packed.
        "wfd_audio_codecs" -> "LPCM 00000002 00"
        "wfd_client_rtp_ports" -> "RTP/AVP/UDP;unicast $port 0 mode=play"
        "wfd_idr_request_capability" -> "1"
        "wfd_connector_type" -> "07"
        "intel_friendly_name" -> name
        "intel_sink_manufacturer_name", "intel_sink_model_name" -> "PlugAs"
        "microsoft_latency_management_capability", "microsoft_format_change_capability" -> "supported"
        else -> "none"
    }

    /** Asks for a picture that needs no other one, after something was lost on the way. */
    fun freshPicture() {
        if (session != null) ask("SET_PARAMETER", "rtsp://localhost/wfd1.0", emptyList(), "wfd_idr_request\r\n")
    }

    /** Tells the computer that the screen goes away. It answers by ending the connection. */
    fun leave() {
        if (session != null) ask("TEARDOWN", url, emptyList())
    }

    private fun reply(number: Pair<String, String>, more: List<Pair<String, String>> = emptyList(), body: String = "") =
        Rtsp.write(output, "RTSP/1.0 200 OK", listOf(number) + more, body)

    @Synchronized
    private fun ask(method: String, target: String, more: List<Pair<String, String>>, body: String = "") {
        val number = (++counter).toString()
        synchronized(asked) { asked[number] = method }
        val mine = session?.let { listOf("Session" to it) }.orEmpty()
        Rtsp.write(output, "$method $target RTSP/1.0", listOf("CSeq" to number) + mine + more, body)
    }
}
