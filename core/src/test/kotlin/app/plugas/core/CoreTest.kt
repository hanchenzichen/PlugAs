// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class CoreTest {
    private val us = Layouts.US.layout

    private fun scan(vararg p: Pair<String, ProbeResult>, hidInUse: Int = 0) = ScanReport(
        "5.15", "enforcing", true, listOf(ControllerInfo("a600000.dwc3", "configured", "super-speed")),
        listOf(GadgetInfo("g1", "a600000.dwc3", listOf("ffs.adb"), listOf("ffs.adb"))), mapOf(*p), mapOf("x" to "why"), hidInUse, "KEYBOARD",
    )

    @Test fun everyPrintableAsciiCharacterCanBeTyped() {
        val all = (' '..'~').joinToString("") + "\n\t"
        val typed = us.type(all)
        assertEquals("", typed.skipped)
        assertEquals(all.length, typed.strokes.toSet().size)
    }

    @Test fun knownKeysMatchTheUsageTables() {
        assertEquals(listOf(KeyStroke(0x04)), us.strokesFor('a'))
        assertEquals(listOf(KeyStroke(0x1D, Mod.SHIFT)), us.strokesFor('Z'))
        assertEquals(listOf(KeyStroke(0x27)), us.strokesFor('0'))
        assertEquals(listOf(KeyStroke(0x1F, Mod.SHIFT)), us.strokesFor('@'))
        assertEquals(listOf(KeyStroke(0x31)), us.strokesFor('\\'))
        assertEquals(listOf(KeyStroke(0x38, Mod.SHIFT)), us.strokesFor('?'))
    }

    @Test fun everyLayoutIsCompleteAndTypesItsOwnAlphabet() {
        assertEquals(50, Layout.KEYS.toSet().size)
        val own = mapOf(
            Layouts.GERMAN to "äöüßÄÖÜ§°€", Layouts.FRENCH to "éèàùçâêîôûëïü€", Layouts.SPANISH to "ñÑáéíóúü¿¡", Layouts.PORTUGUESE to "ãõçáéíóúâêô",
            Layouts.BRAZILIAN to "ãõçáéíóúâêô", Layouts.DANISH to "æøåÆØÅ", Layouts.SWEDISH to "åäöÅÄÖ", Layouts.ICELANDIC to "áðéíóúýþæö",
            Layouts.POLISH to "ąćęłńóśźżĄĆĘŁŃÓŚŹŻ", Layouts.CZECH to "ěščřžýáíéúůďťňó", Layouts.SLOVAK to "ľščťžýáíéúäňôĺŕó", Layouts.HUNGARIAN to "áéíóöőúüűÁÉÍÓÖŐÚÜŰ",
            Layouts.ROMANIAN to "ăâîșțĂÂÎȘȚ", Layouts.CROATIAN to "čćžšđČĆŽŠĐ", Layouts.TURKISH to "ığüşöçİĞÜŞÖÇ", Layouts.ESTONIAN to "õäöüšž",
            Layouts.RUSSIAN to "абвгдеёжзийклмнопрстуфхцчшщъыьэюя№", Layouts.UKRAINIAN to "абвгдеєжзиіїйклмнопрстуфхцчшщьюя", Layouts.GREEK to "αβγδεζηθικλμνξοπρσςτυφχψωάέήίόύώ",
        )
        val gaps = ArrayList<String>()
        for (l in Layouts.values()) {
            val digits = l.layout.type("0123456789 .,").skipped
            assertEquals(l.name, "", digits)
            assertEquals(l.name, "", l.layout.type(own[l].orEmpty()).skipped)
            // Those three have no Latin letters at all.
            if (l == Layouts.RUSSIAN || l == Layouts.UKRAINIAN || l == Layouts.GREEK) continue
            for (target in Target.values()) {
                val missing = l.layout.type(('!'..'~').joinToString(""), target).skipped
                if (missing.isNotEmpty()) gaps.add("${l.name} $target $missing")
            }
        }
        // Known gaps: these signs sit on different keys, or wait for a letter on one of the two only.
        assertEquals(
            """
            FRENCH ANY `~
            SPANISH ANY ~
            ITALIAN ANY `~
            ITALIAN WINDOWS `~
            ICELANDIC ANY `
            POLISH ANY ~
            CZECH ANY ^`~
            SLOVAK ANY '^`~
            HUNGARIAN ANY ^
            CROATIAN ANY ^
            ESTONIAN ANY ^
            TURKISH ANY ^`~
            """.trimIndent(),
            gaps.joinToString("\n"),
        )
    }

    @Test fun foreignKeysAreWhereTheyShouldBe() {
        val german = Layouts.GERMAN.layout
        assertEquals(listOf(KeyStroke(0x14, Mod.ALT_GR)), german.strokesFor('@'))
        assertEquals(listOf(KeyStroke(0x1C)), german.strokesFor('z'))
        assertEquals(listOf(KeyStroke(0x35), KeyStroke(Key.SPACE)), german.strokesFor('^'))
        assertEquals(listOf(KeyStroke(0x2E), KeyStroke(0x08)), german.strokesFor('é'))
        // Written as e and an accent, which is the same character.
        assertEquals(german.type("é"), german.type("e\u0301"))
        // One character for the user is one to delete on the computer, however many keys it took.
        assertEquals(1, german.edit("é", "").strokes.size)
        val french = Layouts.FRENCH.layout
        assertEquals(listOf(KeyStroke(0x14)), french.strokesFor('a'))
        assertEquals(listOf(KeyStroke(0x1E, Mod.SHIFT)), french.strokesFor('1'))
        // The one key that types ~ on Linux waits for a letter on Windows.
        assertEquals("~", french.type("~").skipped)
        assertEquals(1, french.strokesFor('~', Target.LINUX)?.size)
        assertEquals(2, french.strokesFor('~', Target.WINDOWS)?.size)
    }

    @Test fun chineseIsReportedAsSkippedAndNeverDeletedOnTheComputer() {
        assertEquals("你好", us.type("a你好b").skipped)
        // Removing characters that never arrived must not eat the text before them.
        assertEquals(emptyList<KeyStroke>(), us.edit("a你", "a").strokes)
        assertEquals(listOf(KeyStroke(Key.BACKSPACE), KeyStroke(0x06)), us.edit("ab", "ac").strokes)
    }

    @Test fun longMouseMovesArriveInFull() {
        val parts = MouseReport.move(1, 400, -130)
        assertEquals(400, parts.sumOf { it[2].toInt() })
        assertEquals(-130, parts.sumOf { it[3].toInt() })
        assertTrue(parts.all { it.size == HidDescriptors.POINTER_REPORT_LENGTH && it[1].toInt() == 1 })
    }

    @Test fun messagesSurviveTheTrip() {
        val report = scan("hid" to ProbeResult.OK)
        assertEquals(report, Wire.decodeScan(Wire.encode(report)))
        val told = report.copy(facts = mapOf("ro.board.platform" to "kalama"))
        assertEquals(told, Wire.decodeScan(Wire.encode(told)))
        val check = CheckReport(DeviceKind.MOUSE, listOf(CheckLine(CheckStep.BACK, CheckResult.FAILED, "g1 none", 12)))
        assertEquals(check, Wire.decodeCheck(Wire.encode(check)))
        assertTrue("FAILED" in check.text())
        val trial = PlugRequest(setOf(DeviceKind.MOUSE), trialSeconds = 30)
        assertEquals(trial, Wire.decodePlug(Wire.encode(trial)))
        val request = PlugRequest(setOf(DeviceKind.DISK, DeviceKind.KEYBOARD), DiskImage("/data/media/0/PlugAs/U盘.img", true))
        assertEquals(request, Wire.decodePlug(Wire.encode(request)))
        val (kind, data) = Wire.decodeData(Wire.encodeData(DeviceKind.SERIAL, byteArrayOf(1, 2)))
        assertEquals(DeviceKind.SERIAL, kind)
        assertArrayEquals(byteArrayOf(1, 2), data)
    }

    @Test fun verdictsExplainThemselves() {
        val r = scan("hid" to ProbeResult.SLOTS_FULL, "uvc" to ProbeResult.PRESENT, "acm" to ProbeResult.CRASHED, "midi" to ProbeResult.REFUSED)
        assertEquals(Reason.HID_SLOTS_FULL, Compatibility.verdict(DeviceKind.KEYBOARD, r).reason)
        assertEquals(Support.YES, Compatibility.verdict(DeviceKind.WEBCAM, r).support)
        assertEquals(Verdict(Support.UNKNOWN, Reason.PROBE_CRASHED, "acm"), Compatibility.verdict(DeviceKind.SERIAL, r))
        assertEquals(Reason.USB_ONE_ONLY, Compatibility.verdict(DeviceKind.MIDI, r).reason)
        assertEquals(Reason.DRIVER_MISSING, Compatibility.verdict(DeviceKind.PRINTER, r).reason)
    }

    @Test fun combinationsRespectTheKernelsLimits() {
        val r = scan("hid" to ProbeResult.OK, "mass_storage" to ProbeResult.OK, hidInUse = 2)
        val hid = setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE)
        assertFalse(Compatibility.check(hid, r).blocked)
        assertEquals(listOf(ComboProblem.HID_SLOTS), Compatibility.check(hid + DeviceKind.GAMEPAD, r).problems)
        assertEquals(listOf(ComboProblem.TWO_DISKS), Compatibility.check(setOf(DeviceKind.DISK, DeviceKind.CDROM), r).problems)
        assertEquals(listOf(ComboProblem.PRINTER_ALONE), Compatibility.check(setOf(DeviceKind.PRINTER, DeviceKind.KEYBOARD), r.copy(probes = r.probes + ("ffs" to ProbeResult.OK))).problems)
    }

    @Test fun everyCombinationLooksDifferentToWindows() {
        val kinds = DeviceKind.pluggable
        val seen = HashSet<String>()
        for (bits in 1 until (1 shl kinds.size)) {
            val some = kinds.filterIndexed { i, _ -> bits shr i and 1 == 1 }.toSet()
            assertTrue("%04x".format(GadgetController.revision(some)).let { r -> r.length == 4 && r.all { it.isDigit() } })
            assertTrue(seen.add(GadgetController.serial(some)))
        }
    }

    @Test fun keysStayDownUnderTheirFinger() {
        val k = KeysDown()
        assertArrayEquals(KeyboardReport.press(0, 4), k.press(4))
        assertArrayEquals(KeyboardReport.press(0, 4, 5), k.press(5))
        assertArrayEquals(KeyboardReport.press(0, 5), k.lift(4))
        assertArrayEquals(KeyboardReport.RELEASE, k.lift(5))
        for (u in 4..10) k.press(u)
        assertArrayEquals(KeyboardReport.press(0, 4, 5, 6, 7, 8, 9), k.lift(99))
        assertArrayEquals(KeyboardReport.press(0, 5, 6, 7, 8, 9, 10), k.lift(4))
        assertArrayEquals(KeyboardReport.RELEASE, k.clear())
    }

    @Test fun aTappedModifierWaitsForOneKey() {
        val k = KeysDown()
        k.pressModifier(Mod.CTRL); k.liftModifier(Mod.CTRL)
        assertEquals(Mod.CTRL, k.modifiers)
        assertArrayEquals(KeyboardReport.press(Mod.CTRL, 6), k.press(6))
        assertArrayEquals(KeyboardReport.RELEASE, k.lift(6))
        // Held with another finger, it goes with that finger.
        k.pressModifier(Mod.SHIFT); k.press(4); k.lift(4)
        assertEquals(Mod.SHIFT, k.modifiers)
        assertArrayEquals(KeyboardReport.RELEASE, k.liftModifier(Mod.SHIFT))
        // Tapped twice, it is let go: this opens the start menu with the Windows key.
        k.pressModifier(Mod.GUI); k.liftModifier(Mod.GUI); k.pressModifier(Mod.GUI)
        assertArrayEquals(KeyboardReport.RELEASE, k.liftModifier(Mod.GUI))
        // Two waiting ones go together.
        k.pressModifier(Mod.CTRL); k.liftModifier(Mod.CTRL); k.pressModifier(Mod.ALT); k.liftModifier(Mod.ALT)
        assertArrayEquals(KeyboardReport.press(Mod.CTRL or Mod.ALT, Key.DELETE), k.press(Key.DELETE))
        assertArrayEquals(KeyboardReport.RELEASE, k.lift(Key.DELETE))
    }

    @Test fun keysShowWhatTheLayoutTypes() {
        assertEquals("aA", Layouts.US.layout.faces[0x04])
        assertEquals("1!", Layouts.US.layout.faces[0x1E])
        assertEquals("qQ", Layouts.FRENCH.layout.faces[0x04])
        assertEquals("^¨", Layouts.FRENCH.layout.faces[0x2F])
        assertEquals("yY", Layouts.GERMAN.layout.faces[0x1D])
        assertEquals(null, Layouts.US.layout.faces[0x64])
        assertEquals("<>", Layouts.GERMAN.layout.faces[0x64])
    }

    @Test fun reportsNameNoFiles() {
        val log = "BAD_IMAGE /data/media/0/我的/税单 2026.img is in use\nwrite /sdcard/DCIM/a.jpg\n/config/usb_gadget/g1/UDC: busy\n" +
            "/mnt/user/0/emulated/0/Download/secret.iso"
        assertEquals("BAD_IMAGE <image> is in use\nwrite <file>\n/config/usb_gadget/g1/UDC: busy\n<image>", Redact.report(log))
    }

    @Test fun shellQuotingHoldsAgainstHostilePaths() {
        val nasty = "/data/it's; \$(reboot) `id` \"x\"\\"
        val said = RootHelper.run(listOf("sh", "-c", "printf %s " + HelperMain.quote(nasty)))
        assertEquals(nasty, said)
    }

    @Test fun delaysAreCountedFromTheSmallest() {
        val d = Delay((1..100).shuffled())
        assertEquals(95, d.within(95))
        assertEquals(50, d.within(50))
        assertEquals(7, Delay(listOf(7)).within(95))
        assertEquals(null, Delay(emptyList()).within(95))
        assertEquals(d, Wire.decodeDelay(Wire.encode(d)))
    }

    @Test fun fingersKeepTheirNumbersAndLeaveOnce() {
        val t = TouchState()
        for (i in 10..14) assertTrue(t.down(i, i, i * 2))
        assertFalse(t.down(99, 0, 0))
        val all = t.report(0)
        assertEquals(HidDescriptors.TOUCH_REPORT_LENGTH, all.size)
        assertEquals(5, all.last().toInt())
        assertEquals(null, t.up(99, 0))
        val lifted = t.up(12, 1)!!
        // Finger 12 is number 2: named once more, no longer touching.
        assertArrayEquals(byteArrayOf(0, 2, 12, 0, 24, 0), lifted.copyOfRange(13, 19))
        assertEquals(4, t.report(2).last().toInt())
        t.down(99, -5, 99999)
        assertArrayEquals(byteArrayOf(1, 2, 0, 0, -1, 127), t.report(3).copyOfRange(13, 19))
    }

    @Test(timeout = 8000) fun aHangingToolIsGivenUp() {
        assertEquals("fine", RootHelper.run(listOf("echo", "fine"), 1))
        try {
            RootHelper.run(listOf("sleep", "60"), 1)
            fail("waited to the end")
        } catch (_: IOException) {
        }
    }

    @Test fun aDiskTooLongForACdIsKnown() {
        assertTrue(Images.CD_SIZES.last % 2048 == 0L && Images.CD_SIZES.last / 2048 == 1_151_999L)
        assertTrue(2_300_000_000L in Images.CD_SIZES && 2_400_000_000L !in Images.CD_SIZES)
    }

    @Test fun onlyImagesInSharedStorageAreAccepted() {
        val root = Files.createTempDirectory("plugas").toFile()
        val paths = Paths(state = File(root, "state"), media = File(root, "media/0").apply { mkdirs() })
        val good = File(paths.media, "Download/a.iso").apply { parentFile.mkdirs(); writeBytes(ByteArray(4096)) }
        assertEquals(good.canonicalFile, Images.require(paths, good.path))
        val outside = File(root, "b.img").apply { writeBytes(ByteArray(4096)) }
        Files.createSymbolicLink(File(paths.media, "link.img").toPath(), outside.toPath())
        File(paths.media, "photo.jpg").writeBytes(ByteArray(4096))
        for (bad in listOf(outside.path, "${paths.media}/link.img", "${paths.media}/photo.jpg", "/dev/zero", "${paths.media}/../0/../../b.img")) {
            try {
                Images.require(paths, bad)
                fail("accepted $bad")
            } catch (_: IOException) {
            }
        }
        assertEquals(listOf(ImageFile(good.path, 4096)), Images.find(paths))
        root.deleteRecursively()
    }

    @Test fun anExistingImageIsNeverOverwritten() {
        val root = Files.createTempDirectory("plugas").toFile()
        val paths = Paths(state = File(root, "state"), media = root)
        val old = File(root, "PlugAs/mine.img").apply { parentFile.mkdirs(); writeText("precious") }
        try {
            Images.create(paths, "mine", Fat32.MIN_SIZE) { "" }
            fail("overwrote")
        } catch (e: PlugException) {
            assertEquals("precious", old.readText())
        }
        for (name in listOf("../x", ".hidden", "a/b", "")) try {
            Images.create(paths, name, Fat32.MIN_SIZE) { "" }
            fail("accepted '$name'")
        } catch (e: PlugException) {
            assertEquals(PlugError.BAD_IMAGE, e.code)
        }
        root.deleteRecursively()
    }

    @Test fun theRightOneOfSeveralControllersIsUsedAgain() {
        val dir = Files.createTempDirectory("plugas").toFile()
        val paths = Paths(controllers = File(dir, "udc"), state = dir)
        for (name in listOf("a600000.dwc3", "a800000.dwc3", "dummy_udc.0")) File(paths.controllers, name).mkdirs()
        val journal = Journal(dir) { "boot-1" }
        assertEquals("a600000.dwc3", Controllers.pick(paths, emptyList(), "", journal.controller()))
        journal.rememberController("a800000.dwc3")
        assertEquals("a800000.dwc3", Controllers.pick(paths, emptyList(), "", journal.controller()))
        // What Android says counts more, and a name from before a restart counts nothing.
        assertEquals("a600000.dwc3", Controllers.pick(paths, emptyList(), "a600000.dwc3", journal.controller()))
        assertEquals("", Journal(dir) { "boot-2" }.controller())
        dir.deleteRecursively()
    }

    @Test fun aRestartInTheMiddleOfATestIsRemembered() {
        val dir = Files.createTempDirectory("plugas").toFile()
        val before = Journal(dir) { "boot-1" }
        before.beginProbe("uvc")
        before.beginSession("KEYBOARD,DISK")
        // The same boot: the app merely started again, nothing crashed.
        Journal(dir) { "boot-1" }.run { absorbCrash(); assertEquals(emptySet<String>(), crashedProbes()) }
        before.beginProbe("uvc")
        val after = Journal(dir) { "boot-2" }
        after.absorbCrash()
        assertEquals(setOf("uvc"), after.crashedProbes())
        assertEquals("KEYBOARD,DISK", after.lastFailure())
        after.forgetCrashes()
        assertEquals("", after.lastFailure())
        dir.deleteRecursively()
    }

    @Test fun `a computer that asks for a report is told that nothing is pressed, and how many fingers fit`() {
        for (kind in DeviceKind.values()) for ((number, data) in HidDescriptors.answers(kind)) {
            assertTrue("$kind", data.size in 1..64)
            if (number != 0) assertEquals("$kind", number, data[0].toInt())
        }
        assertEquals(listOf(2, 5), HidDescriptors.answers(DeviceKind.TOUCHSCREEN).getValue(HidDescriptors.TOUCH_ID_LIMIT).map { it.toInt() })
        assertTrue(HidDescriptors.answers(DeviceKind.KEYBOARD).getValue(0).all { it.toInt() == 0 })
    }
}
