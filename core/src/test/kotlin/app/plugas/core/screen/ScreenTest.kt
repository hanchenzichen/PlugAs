// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.screen

import app.plugas.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Random

class ScreenTest {
    /** Makes what a computer sends, piece by piece as the standard has it. */
    private class Sender {
        val packets = ArrayList<ByteArray>()
        private val pieces = ByteArrayOutputStream()
        var number = 0

        fun piece(pid: Int, begins: Boolean, content: ByteArray, from: Int): Int {
            val room = 184; val n = minOf(room, content.size - from); val p = ByteArray(188) { -1 }
            p[0] = 0x47; p[1] = ((if (begins) 0x40 else 0) or (pid shr 8)).toByte(); p[2] = pid.toByte()
            if (n == room) p[3] = 0x10 else { p[3] = 0x30; p[4] = (room - n - 1).toByte(); if (room - n > 1) p[5] = 0 }
            System.arraycopy(content, from, p, 188 - n, n); pieces.write(p)
            if (pieces.size() == 7 * 188) flush()
            return from + n
        }
        fun all(pid: Int, content: ByteArray) { var at = piece(pid, true, content, 0); while (at < content.size) at = piece(pid, false, content, at) }
        fun flush() {
            if (pieces.size() == 0) return
            packets.add(byteArrayOf(0x80.toByte(), 33, (number shr 8).toByte(), number.toByte(), 0, 0, 0, 0, 0, 0, 0, 1) + pieces.toByteArray()); pieces.reset(); number = (number + 1) and 0xFFFF
        }
        fun tables() {
            all(0, byteArrayOf(0, 0, 0xB0.toByte(), 13, 0, 1, 0xC1.toByte(), 0, 0, 0, 1, 0xE1.toByte(), 0, 0, 0, 0, 0))
            all(0x100, byteArrayOf(0, 2, 0xB0.toByte(), 23, 0, 1, 0xC1.toByte(), 0, 0, 0xF0.toByte(), 0, 0xF0.toByte(), 0, 0x1B, 0xF0.toByte(), 0x11, 0xF0.toByte(), 0, 0x83.toByte(), 0xF1.toByte(), 0, 0xF0.toByte(), 0, 0, 0, 0, 0))
        }
        private fun head(id: Int, length: Int, micros: Long): ByteArray {
            val t = micros * 9 / 100
            return byteArrayOf(0, 0, 1, id.toByte(), (length shr 8).toByte(), length.toByte(), 0x80.toByte(), 0x80.toByte(), 5,
                (0x21 or (t shr 29).toInt().and(0x0E)).toByte(), (t shr 22).toByte(), ((t shr 14).toInt() or 1).toByte(), (t shr 7).toByte(), ((t shl 1).toInt() or 1).toByte())
        }
        fun picture(data: ByteArray, micros: Long, said: Boolean) = all(0x1011, head(0xE0, if (said) data.size + 8 else 0, micros) + data)
        fun sound(numbers: ByteArray, micros: Long) = all(0x1100, head(0xBD, numbers.size + 12, micros) + byteArrayOf(0xA0.toByte(), 6, 0, 9) + numbers)
    }
    private class Heard : StreamReader.Events {
        val pictures = ArrayList<Triple<ByteArray, Long, Boolean>>(); val sounds = ArrayList<ByteArray>(); var losses = 0
        override fun onPicture(data: ByteArray, micros: Long, key: Boolean) { pictures.add(Triple(data, micros, key)) }
        override fun onSound(data: ByteArray, micros: Long) { sounds.add(data) }
        override fun onLoss() { losses++ }
    }
    private val random = Random(7)
    private fun nal(type: Int, size: Int) = byteArrayOf(0, 0, 0, 1, type.toByte()) + ByteArray(size) { (random.nextInt(250) + 4).toByte() }
    private fun send(vararg p: Pair<ByteArray, Long>, first: Int = 0): Sender = Sender().apply { number = first; tables(); for ((d, t) in p) { picture(d, t, d.size < 300); sound(byteArrayOf(1, 2, 3, 4), t) }; flush() }

    @Test fun picturesAndSoundArriveWhole() {
        val a = nal(7, 20) + nal(8, 4) + nal(5, 90_000); val b = nal(1, 100); val c = nal(1, 1000)
        val h = Heard(); val r = StreamReader(h)
        for (p in send(a to 3_600_000_000L, b to 3_600_016_666L, c to 3_600_033_333L, first = 65530).packets) r.packet(p, p.size)
        assertEquals(3, h.pictures.size); assertEquals(0, h.losses); assertEquals(0, r.lost)
        listOf(a, b, c).forEachIndexed { i, d -> assertArrayEquals(d, h.pictures[i].first) }
        assertEquals(listOf(true, false, false), h.pictures.map { it.third })
        assertEquals(listOf(3600000L, 3600016L, 3600033L), h.pictures.map { it.second / 1000 })
        assertArrayEquals(byteArrayOf(2, 1, 4, 3), h.sounds[0])
    }

    @Test fun lastPieceEndsAPictureWithoutTheNextOne() {
        val h = Heard(); val r = StreamReader(h)
        for (p in Sender().apply { tables(); picture(nal(5, 5000), 0, false); flush() }.packets) r.packet(p, p.size)
        assertEquals(1, h.pictures.size)
    }

    @Test fun orderIsPutRightAndDoublesAreIgnored() {
        val s = send(*Array(40) { nal(if (it == 0) 5 else 1, 3000) to it * 16_666L }); val h = Heard(); val r = StreamReader(h)
        val p = s.packets.toMutableList(); for (i in 1 until p.size - 3 step 5) { val x = p[i]; p[i] = p[i + 2]; p[i + 2] = x }
        for (x in p) { r.packet(x, x.size); r.packet(x, x.size) }
        assertEquals(40, h.pictures.size); assertEquals(0, h.losses)
    }

    @Test fun afterALossNothingIsShownUntilAFreshPicture() {
        val s = send(*Array(60) { nal(if (it == 0 || it == 40) 5 else 1, 3000) to it * 16_666L }); val h = Heard(); val r = StreamReader(h)
        s.packets.forEachIndexed { i, x -> if (i != 30) r.packet(x, x.size) }
        assertEquals(1, r.lost); assertEquals(1, h.losses)
        val times = h.pictures.map { it.second / 16_000 }; val gap = h.pictures.indices.first { it > 0 && h.pictures[it].second - h.pictures[it - 1].second > 17_000 }
        assertTrue("$times", h.pictures[gap].third)
    }

    @Test fun aLongGapIsSurvived() {
        val h = Heard(); val r = StreamReader(h)
        for (x in send(nal(5, 3000) to 0L, first = 100).packets) r.packet(x, x.size)
        for (x in send(nal(5, 3000) to 1L, nal(1, 100) to 2L, first = 9000).packets) r.packet(x, x.size)
        assertEquals(3, h.pictures.size)
    }

    /** What a stranger could send: anything. Nothing may break, hang or grow without end. */
    @Test(timeout = 60_000) fun rubbishBreaksNothing() {
        val good = send(*Array(20) { nal(if (it % 7 == 0) 5 else 1, 100 + it * 200) to it * 16_666L }).packets
        val h = Heard(); val r = StreamReader(h)
        for (round in 0 until 300_000) {
            val p = good[random.nextInt(good.size)].copyOf(if (random.nextInt(4) == 0) random.nextInt(1400) else 12 + 7 * 188)
            if (p.size > 4 && random.nextBoolean()) { p[2] = (round shr 8).toByte(); p[3] = round.toByte() }
            repeat(random.nextInt(6)) { if (p.isNotEmpty()) p[random.nextInt(p.size)] = random.nextInt(256).toByte() }
            // Mostly where the lengths are.
            if (p.size > 20 && random.nextInt(3) == 0) p[12 + random.nextInt(minOf(8, p.size - 12))] = random.nextInt(256).toByte()
            r.packet(p, p.size)
            if (h.pictures.size > 1000) { h.pictures.clear(); h.sounds.clear() }
        }
        for (round in 0 until 50_000) { val p = ByteArray(random.nextInt(1500)).also { random.nextBytes(it) }; if (p.size > 1) { p[0] = 0x80.toByte(); p[1] = 33 }; r.packet(p, p.size) }
    }

    private fun answers(text: String, best: ScreenMode = ScreenMode.FULL60, upright: List<ScreenSize> = emptyList(), picked: (ScreenSize?) -> Unit = {}, touched: ((TouchWay?) -> Unit)? = null): List<Rtsp> {
        val out = ByteArrayOutputStream()
        WfdSink(ByteArrayInputStream(text.replace("\n", "\r\n").toByteArray()), out, "My phone", best, 19000, upright, touched != null, object : WfdSink.Events { override fun onTouch(way: TouchWay?) { touched!!(way) }; override fun onMode(size: ScreenSize?) = picked(size); override fun onPlaying() {} }).run()
        val i = ByteArrayInputStream(out.toByteArray()); return generateSequence { Rtsp.read(i) }.toList()
    }

    @Test fun saysWhatItCanAndNoneForTheRest() {
        val ask = "wfd_video_formats\nwfd_uibc_capability\nmicrosoft_cursor\nsomething_new\n"
        val a = answers("GET_PARAMETER rtsp://localhost/wfd1.0 RTSP/1.0\nCSeq: 5\nContent-Length: ${ask.length + 4}\n\n$ask", ScreenMode.FULL30).single()
        assertEquals("5", a["CSeq"]); assertEquals("none", a.lines["something_new"]); assertEquals("none", a.lines["microsoft_cursor"])
        // 1080p with 30 pictures and below, not the 60 that this phone can't do.
        assertTrue(a.lines["wfd_video_formats"], a.lines["wfd_video_formats"]!!.startsWith("38 00 01 10 000000E1 "))
    }

    @Test fun choiceOfTheComputer() {
        assertEquals(ScreenMode.FULL60, ScreenMode.chosen("00 00 02 10 00000100 00000000 00000000 00 0000 0000 00 none none"))
        assertNull(ScreenMode.chosen("00 00 02 10 00000102 00000000 00000000 00 0000 0000 00 none none")); assertNull(ScreenMode.chosen("")); assertNull(ScreenMode.chosen("none"))
    }

    @Test fun uprightIsSaidOnlyIfWanted() {
        val ask = "wfd_video_formats\nwfd_display_edid\n"; val q = "GET_PARAMETER rtsp://localhost/wfd1.0 RTSP/1.0\nCSeq: 5\nContent-Length: ${ask.length + 2}\n\n$ask"
        assertEquals("none", answers(q).single().lines["wfd_display_edid"])
        val sizes = Edid.upright(2400, 1080); assertEquals(listOf(ScreenSize(864, 1920, 60), ScreenSize(1080, 1920, 60)), sizes)
        val a = answers(q, upright = sizes).single(); assertTrue(a.lines["wfd_video_formats"]!!.startsWith("40 01 01 10 ")); val said = a.lines["wfd_display_edid"]!!
        assertTrue(said, said.startsWith("0002 00FFFFFFFFFFFF00")); assertEquals(5 + 512, said.length)
        // A screen as wide as high, or of no size at all, or one that is not that long
        assertEquals(1, Edid.upright(0, 0).size); assertEquals(1, Edid.upright(1000, 1000).size); assertEquals(1, Edid.upright(1920, 1200).size); assertEquals(1, Edid.upright(9000, 100).size)
        for (s in sizes) assertTrue((s.width + 15) / 16 * ((s.height + 15) / 16) <= 8704)
        // What it picks counts only if it was on offer
        fun picks(line: String, offer: List<ScreenSize> = sizes): List<ScreenSize?> { val l = ArrayList<ScreenSize?>(); answers("SET_PARAMETER rtsp://localhost/wfd1.0 RTSP/1.0\nCSeq: 2\nContent-Length: ${line.length + line.count { it == '\n' }}\n\n$line", upright = offer, picked = { l.add(it) }); return l }
        val mode = "wfd_preferred_display_mode: 002F4B 0360 00A0 0030 0020 0780 0028 0003 0005 0000 00 08 02 10 00000000 00000000 00000000 00 0000 0000 00 none none\n"
        assertEquals(listOf<ScreenSize?>(sizes[0]), picks(mode)); assertEquals(emptyList<ScreenSize?>(), picks(mode, emptyList())); assertEquals(emptyList<ScreenSize?>(), picks(mode.replace("0360", "4000")))
        assertEquals(listOf<ScreenSize?>(ScreenMode.FULL30.size), picks("wfd_video_formats: 00 00 02 10 00000080 00000000 00000000 00 0000 0000 00 none none\n"))
    }

    @Test fun touchIsOfferedOnlyIfWanted() {
        val q = "GET_PARAMETER rtsp://localhost/wfd1.0 RTSP/1.0\nCSeq: 5\nContent-Length: 21\n\nwfd_uibc_capability\n"
        assertEquals("none", answers(q).single().lines["wfd_uibc_capability"]); assertEquals(TouchWay.OFFER, answers(q, touched = {}).single().lines["wfd_uibc_capability"])
        fun heard(words: String, wanted: Boolean = true): List<TouchWay?> { val l = ArrayList<TouchWay?>(); val b = words.replace("|", "\n") + "\n"; answers("SET_PARAMETER rtsp://localhost/wfd1.0 RTSP/1.0\nCSeq: 2\nContent-Length: ${b.length + b.count { it == '\n' }}\n\n$b", touched = if (wanted) ({ l.add(it) }) else null); return l }
        val hid = "wfd_uibc_capability: input_category_list=HIDC;hidc_cap_list=MultiTouch/USB;port=51234"
        assertEquals(listOf<TouchWay?>(TouchWay(TouchWay.Kind.HID, 51234)), heard("$hid|wfd_uibc_setting: enable")); assertEquals(listOf<TouchWay?>(TouchWay(TouchWay.Kind.HID, 51234), null), heard("$hid|wfd_uibc_setting: disable"))
        assertTrue(heard(hid, wanted = false).isEmpty())
        assertEquals(TouchWay.Kind.PLACES, TouchWay.of("input_category_list=GENERIC;generic_cap_list=SingleTouch;port=1")!!.kind); assertEquals(TouchWay.Kind.HID, TouchWay.of("input_category_list=GENERIC, HIDC;generic_cap_list=MultiTouch;hidc_cap_list=Keyboard/USB, MultiTouch/USB;port=1")!!.kind)
        for (bad in listOf("none", "", TouchWay.OFFER, "input_category_list=HIDC;hidc_cap_list=MultiTouch/USB;port=0", "input_category_list=HIDC;hidc_cap_list=MultiTouch/USB;port=70000", "input_category_list=HIDC;hidc_cap_list=Keyboard/USB;port=5", "input_category_list=none;port=5", "port=5", ";;;=;port==5")) assertNull(bad, TouchWay.of(bad))
    }

    @Test fun fingersAsReports() {
        val out = ArrayList<ByteArray>(); val t = TouchBack(TouchWay.Kind.HID, ScreenMode.FULL60.size) { out.add(it) }
        fun check(p: ByteArray, usage: Int): ByteArray { assertEquals(0, p[0].toInt()); assertEquals(1, p[1].toInt()); assertEquals(p.size, (p[2].toInt() and 0xFF shl 8) or (p[3].toInt() and 0xFF)); assertEquals(0, p.size % 2)
            assertEquals(listOf(1, 3, usage), p.slice(4..6).map { it.toInt() }); val n = (p[7].toInt() and 0xFF shl 8) or (p[8].toInt() and 0xFF); assertTrue(p.size - 9 - n in 0..1); return p.copyOfRange(9, 9 + n) }
        t.begin(1000); assertArrayEquals(HidDescriptors.TOUCH, check(out[0], 1))
        t.down(7, 100, 200, 1001); t.move(7, 300, 400); t.moved(1010); t.release(1020); assertEquals(4, out.size)
        val r = check(out[2], 0); assertEquals(HidDescriptors.TOUCH_REPORT_LENGTH, r.size); assertEquals(1, r[1].toInt()); assertEquals(300, (r[3].toInt() and 0xFF) or (r[4].toInt() shl 8)); assertEquals(0, check(out[3], 0)[1].toInt())
        t.release(1030); t.up(7, 1030); t.moved(1030); t.move(9, 1, 1); assertEquals(4, out.size)
        // Introduced again, but never while a finger is down
        t.down(1, 0, 0, 20_000); assertEquals(6, out.size); check(out[4], 1); t.down(2, 0, 0, 60_000); assertEquals(7, out.size); check(out[6], 0)
        assertArrayEquals(TouchState.RELEASE, check(TouchBack.farewell(TouchWay.Kind.HID), 0))
        // The sixth finger is not counted, and lifting it says nothing
        for (i in 3..5) t.down(i, 0, 0, 60_001); val n = out.size; t.down(6, 0, 0, 60_002); t.up(6, 60_003); assertEquals(n, out.size)
    }

    @Test fun fingersAsPlaces() {
        val out = ArrayList<ByteArray>(); val t = TouchBack(TouchWay.Kind.PLACES, ScreenMode.FULL60.size) { out.add(it) }; val most = HidDescriptors.TOUCH_MAX
        t.begin(0); assertTrue(out.isEmpty()); t.down(3, most, most, 1); t.down(4, 0, most / 2, 2); t.moved(3); t.release(4); assertEquals(5, out.size)
        assertEquals(listOf(0, 0, 0, 14, 0, 0, 6, 1, 3, 1919 shr 8, 1919 and 255, 1079 shr 8, 1079 and 255, 0), out[0].map { it.toInt() and 0xFF })
        assertEquals(listOf(2, 0, 11, 2), out[2].slice(4..7).map { it.toInt() }); assertEquals(1, out[3][4].toInt()); assertEquals(3, out[3][8].toInt()); assertEquals(4, out[4][8].toInt())
        assertEquals(34, TouchBack.farewell(TouchWay.Kind.PLACES).size)
    }

    /** The picture is turned to the right by 90: what was its left lower corner is now left at the top. */
    @Test fun fingersFindTheirPlaceInATurnedPicture() {
        assertEquals(0f to 1f, TouchBack.unturn(0f, 0f, 90)); assertEquals(0f to 0f, TouchBack.unturn(1f, 0f, 90)); assertEquals(1f to 0f, TouchBack.unturn(1f, 1f, 90))
        assertEquals(1f to 0f, TouchBack.unturn(0f, 0f, 270)); assertEquals(1f to 1f, TouchBack.unturn(0f, 0f, 180)); assertEquals(0.25f to 0.5f, TouchBack.unturn(0.25f, 0.5f, 0))
    }

    /** Written for `edid-decode`, which knows the standard better than we do. */
    @Test fun edidAddsUp() {
        val e = Edid.of("PlugAs", Edid.upright(2400, 1080)); for (b in 0..1) assertEquals(0, (0 until 128).sumOf { e[b * 128 + it].toInt() } and 0xFF)
        System.getProperty("edid.out")?.let { java.io.File(it).writeBytes(e) }
    }

    @Test fun messagesHaveLimits() {
        for (bad in listOf("OPTIONS * RTSP/1.0\r\nContent-Length: 99999999\r\n\r\n", "OPTIONS * RTSP/1.0\r\nContent-Length: -1\r\n\r\n", "OPTIONS * RTSP/1.0\r\nContent-Length: x\r\n\r\n", "A".repeat(5000), "OPTIONS * RTSP/1.0\r\n" + "a: b\r\n".repeat(1).let { (0..70).joinToString("") { i -> "h$i: x\r\n" } } + "\r\n", "\r\n".repeat(100), "OPTIONS"))
            try { Rtsp.read(ByteArrayInputStream(bad.toByteArray())); fail(bad.take(40)) } catch (_: IOException) {}
    }

    @Test(timeout = 60_000) fun rubbishAsTalkEndsItAndNothingElse() {
        val good = "OPTIONS * RTSP/1.0\r\nCSeq: 1\r\nRequire: org.wfa.wfd1.0\r\n\r\nSET_PARAMETER rtsp://localhost/wfd1.0 RTSP/1.0\r\nCSeq: 4\r\nContent-Length: 27\r\n\r\nwfd_trigger_method: SETUP\r\nRTSP/1.0 200 OK\r\nCSeq: 2\r\nSession: 1;timeout=30\r\n\r\n".toByteArray()
        repeat(20_000) {
            val b = good.copyOf(random.nextInt(good.size + 1)); repeat(random.nextInt(8)) { if (b.isNotEmpty()) b[random.nextInt(b.size)] = random.nextInt(256).toByte() }
            try { WfdSink(ByteArrayInputStream(b), ByteArrayOutputStream(), "x", ScreenMode.FULL60, 1, Edid.upright(2400, 1080), true, object : WfdSink.Events { override fun onTouch(way: TouchWay?) {}; override fun onMode(size: ScreenSize?) {}; override fun onPlaying() {} }).run() } catch (_: IOException) {}
        }
    }

    private fun block(kind: Char, data: ByteArray) = byteArrayOf(kind.code.toByte(), (data.size shr 16).toByte(), (data.size shr 8).toByte(), data.size.toByte()) + data

    @Test(timeout = 30_000) fun aSessionPutsBlocksTogetherHoweverTheyAreCut() {
        val ends = java.util.concurrent.LinkedBlockingQueue<String>(); val pictures = java.util.concurrent.LinkedBlockingQueue<ByteArray>(); val sent = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        val s = ScreenSession("x", ScreenMode.FULL60, emptyList(), false, { sent.add(it) }, object : ScreenSession.Events {
            override fun onTouch(way: TouchWay?) {}
            override fun onPlaying() {}; override fun onMode(size: ScreenSize?) {}; override fun onSound(data: ByteArray, micros: Long) {}
            override fun onPicture(data: ByteArray, micros: Long, key: Boolean) { pictures.add(data) }; override fun onEnd(why: String) { ends.add(why) }
        })
        val p = nal(5, 20_000); var all = block('C', ByteArray(4)) + block('T', "OPTIONS * RTSP/1.0\r\nCSeq: 1\r\n\r\n".toByteArray())
        for (x in send(p to 0L).packets) all += block('P', x)
        var at = 0; while (at < all.size) { val n = minOf(1 + random.nextInt(2000), all.size - at); s.heard(all.copyOfRange(at, at + n)); at += n }
        assertArrayEquals(p, pictures.poll(5, java.util.concurrent.TimeUnit.SECONDS)); assertTrue(String(sent.poll(5, java.util.concurrent.TimeUnit.SECONDS)!!).startsWith("RTSP/1.0 200 OK"))
        s.heard(block('E', "closed".toByteArray())); assertEquals("closed", ends.poll(5, java.util.concurrent.TimeUnit.SECONDS)); Thread.sleep(100); assertTrue(ends.isEmpty())
    }
}
