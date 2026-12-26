// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import app.plugas.core.CheckReport
import app.plugas.core.Delay
import app.plugas.core.DeviceKind
import app.plugas.core.ImageFile
import app.plugas.core.LetGo
import app.plugas.core.PictureSize
import app.plugas.core.PlugError
import app.plugas.core.PlugException
import app.plugas.core.PlugRequest
import app.plugas.core.ScanReport
import app.plugas.core.Wire
import app.plugas.core.key.Ctap
import app.plugas.core.key.KeyHid
import app.plugas.core.nfc.CardReader
import app.plugas.core.print.UsbPrinter
import app.plugas.core.screen.UsbDisplay
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.Executors

class PlugApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Engine.init(this)
    }
}

enum class Root { UNKNOWN, ASKING, GRANTED, REFUSED }

enum class Phase { IDLE, SCANNING, CHECKING, PLUGGING, PLUGGED, UNPLUGGING }

/**
 * The app's single source of truth. The screens only read it and call it from the main thread; all
 * waiting for the other end happens on one background thread, so steps can't overtake each other.
 */
object Engine : ScreenLink.Events {
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "engine") }
    private lateinit var usb: UsbLink

    /** The phone's loudspeaker and microphone for the computer. */
    val sound by lazy { SoundBox(app, { onLog("sound: $it") }, { main.post { changed() } }) { send(DeviceKind.SOUND_CARD, it) } }

    /** The sign-ins kept on this phone. */
    val keys: KeySafe by lazy {
        KeySafe(app, { onLog("key: $it") }) {
            main.post {
                PlugService.call(app, keys.ask.takeIf { away })
                lookAtTouch()
                changed()
            }
        }
    }

    /** Between the computer and [keys], while this phone is a security key. */
    @Volatile private var keyWire: KeyHid? = null

    /** What was printed stays there after the printer is gone. */
    val tray by lazy { PrintTray(app, { onLog(it) }, { main.post { changed() } }) }
    @Volatile private var printWire: UsbPrinter? = null

    /** Where cards lie while the phone is a card reader. */
    lateinit var desk: CardDesk
        private set
    @Volatile private var cardWire: CardReader? = null

    /** What the computer gets of the phone's sensors. */
    lateinit var senses: SenseFeed
        private set

    /** What a computer shows on the phone over the cable. */
    @Volatile var display: UsbDisplay? = null
        private set
    val isDisplayLit: Boolean get() = displaySize != null
    val displaySize: Pair<Int, Int>? get() = display?.let { d -> synchronized(d.lock) { d.frame?.let { it.width to it.height } } }

    /** What the computer sees of the phone's camera. */
    val feed by lazy { Feed(app) { send(DeviceKind.WEBCAM, it) } }
    private lateinit var bluetooth: BluetoothLink
    private val observers = LinkedHashSet<() -> Unit>()

    var root = Root.UNKNOWN
        private set
    var rootDetail = ""
        private set
    var phase = Phase.IDLE
        private set
    var report: ScanReport? = null
        private set
    var current: PlugRequest? = null
        private set

    /** How [current] reaches the other end. */
    var way = Way.USB
        private set
    var linkState = LinkState.WAITING
        private set
    private val link: Link get() = when (way) {
        Way.USB -> usb
        Way.BLUETOOTH -> bluetooth
        Way.DIRECT -> checkNotNull(screen)
        Way.NFC -> touch
    }

    /** Being touched, as a tag or as a security key. */
    lateinit var touch: TouchLink
        private set

    /** How often the tag was read since it is in use. */
    var given = 0
        private set

    /** The phone as a second screen. Null where that can't be. */
    var screen: ScreenLink? = null
        private set

    /** A computer that waits for an answer before its picture may come. */
    var guest: ScreenGuest? = null
        private set

    /** Set while the last computer is gone and the next one can't come yet. */
    private var turning = false

    /** Whether this phone can be a Bluetooth keyboard. */
    var radio = Radio.UNKNOWN
        private set
    var error: PlugException? = null
        private set
    var images: List<ImageFile>? = null
        private set

    /** Set after unplugging, so that the app can ask whether it worked. */
    var justUsed: Set<DeviceKind> = emptySet()

    /** Whether anything answered at the other end since plugging in. */
    private var reached = false
    var stalled = false
        private set

    /** When the trial ends, in [SystemClock.elapsedRealtime]; 0 if the device stays. */
    var trialEnd = 0L
        private set

    /** Set when time ran out, so that the app can say why the device is gone. */
    var trialOver = false
    var checked: CheckReport? = null

    val serialText = StringBuilder()
    private var serialDecoder = Utf8Stream()
    private val logLines = ArrayDeque<String>()

    fun init(context: Application) {
        app = context
        bluetooth = BluetoothLink(context, this)
        senses = SenseFeed(context) { changed() }
        desk = CardDesk(context, { onLog(it) }, { main.post { changed() } })
        touch = TouchLink(context, this, { keys }) {
            main.post {
                given++
                changed()
            }
        }
        usb = UsbLink(context, this) { state, detail ->
            main.post {
                root = state
                rootDetail = detail
                changed()
            }
        }
        if (ScreenLink.possible(context)) screen = ScreenLink(context, usb, this)
    }

    fun observe(observer: () -> Unit) {
        observers.add(observer)
    }

    fun stopObserving(observer: () -> Unit) {
        observers.remove(observer)
    }

    /** Quiet on purpose: the caller is about to show the error and is called by observers itself. */
    fun clearError() {
        error = null
    }

    val isBusy: Boolean get() = phase != Phase.IDLE && phase != Phase.PLUGGED || root == Root.ASKING

    val log: String get() = synchronized(logLines) { logLines.joinToString("\n") }

    /** Finds out what this phone can do. It only looks, unless the user has [agreed] that USB is tried. */
    fun scan(agreed: Boolean = false) {
        if (isBusy || phase == Phase.PLUGGED) return
        phase = Phase.SCANNING
        run({ usb.scan(agreed) }) { result ->
            report = result ?: report
            phase = Phase.IDLE
        }
    }

    fun loadImages() = run({ usb.images() }) { images = it ?: emptyList() }

    fun createImage(name: String, size: Long, done: (ImageFile?) -> Unit) =
        run({ usb.createImage(name, size) }) { image ->
            if (image != null) images = images.orEmpty() + image
            done(image)
        }

    /** With [host], the address of a Bluetooth device, that one is called right away. */
    fun plug(request: PlugRequest, by: Way = Way.USB, host: String = "") {
        if (isBusy || phase == Phase.PLUGGED) return
        phase = Phase.PLUGGING
        way = by
        linkState = LinkState.WAITING
        reached = false
        serialText.setLength(0)
        serialDecoder = Utf8Stream()
        stalled = false
        given = 0
        guest = null
        // The computer may ask before plugging in is over, so whoever answers has to be there first.
        if (by == Way.USB && DeviceKind.SECURITY_KEY in request.kinds) keyWire = KeyHid(Ctap(keys)) { usb.send(DeviceKind.SECURITY_KEY, it) }
        if (by == Way.USB && DeviceKind.PRINTER in request.kinds) printWire = tray.start { usb.send(DeviceKind.PRINTER, it) }
        if (by == Way.USB && DeviceKind.SMART_CARD in request.kinds) cardWire = desk.start { usb.send(DeviceKind.SMART_CARD, it) }
        if (by == Way.USB && DeviceKind.DISPLAY in request.kinds) {
            display = UsbDisplay({ onLog(it) }, { usb.send(DeviceKind.DISPLAY, it) }) { main.post { changed() } }
        }
        run({
            try {
                link.plug(request)
            } catch (e: PlugException) {
                throw if (e.code == PlugError.BLUETOOTH_REFUSED) explained(e) else e
            }
        }) { ok ->
            if (by == Way.BLUETOOTH && ok != null) radio = if (bluetooth.isLow) Radio.LOW else Radio.OPEN
            if (ok != null) {
                current = request
                phase = Phase.PLUGGED
                trialEnd = if (request.trialSeconds > 0) SystemClock.elapsedRealtime() + request.trialSeconds * 1000L else 0
                if (trialEnd != 0L) stayAwake()
                startService()
                if (by == Way.USB && DeviceKind.SENSORS in request.kinds) senses.start { usb.send(DeviceKind.SENSORS, it) }
                if (host.isNotEmpty()) connect(host)
            } else {
                phase = Phase.IDLE
                closeWires()
            }
        }
    }

    private fun closeWires() {
        keyWire?.close()
        keyWire = null
        printWire?.close()
        printWire = null
        if (cardWire != null) desk.stop()
        senses.stop()
        cardWire = null
        display?.close()
        display = null
    }

    /** Android gives an app no reason. With root its own log may have one. */
    private fun explained(e: PlugException): PlugException {
        val why = try {
            usb.whyBluetooth()
        } catch (x: Exception) {
            "$x"
        } ?: return e
        for (line in why.lines()) onLog("bluetooth log: $line")
        return if ("another app is registered" in why) PlugException(PlugError.BLUETOOTH_BUSY, e.detail, e) else e
    }

    fun unplug() {
        if (phase != Phase.PLUGGED) return
        phase = Phase.UNPLUGGING
        run({ link.unplug() }) { ok ->
            // The link may have ended by itself in the meantime.
            if (phase == Phase.UNPLUGGING) if (ok != null) finished() else phase = Phase.PLUGGED
        }
    }

    /** Asks again whether Bluetooth can be used, because it may have been switched on or off. */
    fun lookAtBluetooth() {
        if (phase == Phase.PLUGGED && way == Way.BLUETOOTH) return
        bluetooth.check { answer ->
            if (answer == radio) return@check
            radio = answer
            changed()
        }
    }

    val isBluetoothOn: Boolean get() = bluetooth.isOn
    val phoneName: String get() = bluetooth.phoneName

    /** The name of the Bluetooth device at the other end. */
    val hostName: String get() = bluetooth.hostName
    val hostAddress: String get() = bluetooth.hostAddress

    /** The other end has to look for the phone and pair anew, because this phone is no ordinary Bluetooth keyboard. */
    val lowEnergy: Boolean get() = bluetooth.isLow

    fun hosts(): List<Host> = bluetooth.hosts()

    /** Calls a Bluetooth device while this phone is a keyboard or the like. */
    fun connect(host: String) {
        if (phase == Phase.PLUGGED && way == Way.BLUETOOTH) run({ bluetooth.connect(host) }) {}
    }

    /** Lets the computer in that waits at the door of the second screen, or sends it away. */
    fun answer(yes: Boolean) {
        if (guest == null) return
        guest = null
        if (yes) linkState = LinkState.NEGOTIATING
        run({ screen?.answer(yes) }) { ok -> if (ok == null) nextGuest() }
    }

    /** The other way of being found, for computers that don't list this phone. */
    fun searchScreenOtherWay() {
        if (phase == Phase.PLUGGED && way == Way.DIRECT && linkState == LinkState.WAITING) run({ screen?.again(otherWay = true) }) {}
    }

    private fun nextGuest() {
        if (phase != Phase.PLUGGED || way != Way.DIRECT || turning) return
        turning = true
        guest = null
        linkState = LinkState.WAITING
        run({ screen?.again() }) { turning = false }
    }

    /** A second screen out of sight is no use, and nothing should listen that nobody sees. A short look elsewhere is fine. */
    fun outOfSight(gone: Boolean) {
        away = gone
        lookAtTouch()
        if (keyWire != null) PlugService.call(app, keys.ask.takeIf { gone })
        main.removeCallbacks(leaveScreen)
        main.removeCallbacks(rest)
        if (gone && phase == Phase.PLUGGED && way == Way.DIRECT) main.postDelayed(leaveScreen, AWAY_MS)
        if (gone) main.postDelayed(rest, REST_MS)
    }

    private var away = false

    /** Out of sight a touch finds nothing. Android's question for the finger may cover this app, though, and that is no leaving. */
    private fun lookAtTouch() {
        val seen = !away || phase == Phase.PLUGGED && way == Way.NFC && keys.ask?.signer != null
        if (seen != TouchLink.seen) TouchLink.seen = seen
    }

    /** Nothing of ours runs as root while the app is out of sight and nothing is plugged in. */
    private val rest = object : Runnable {
        override fun run() {
            if (!away || phase == Phase.PLUGGED && (way == Way.USB || way == Way.DIRECT)) return
            // What is still being done comes first. Then this is looked at again.
            if (isBusy) main.postDelayed(this, REST_MS) else worker.execute { usb.rest() }
        }
    }

    private val leaveScreen = Runnable {
        if (phase != Phase.PLUGGED || way != Way.DIRECT) return@Runnable
        error = PlugException(PlugError.SCREEN_AWAY, "")
        unplug()
    }

    /** The user says that the device works, so it stays. */
    fun keep() {
        if (trialEnd == 0L) return
        run({ usb.keep() }) { ok -> if (ok != null) trialEnd = 0 }
    }

    /** Tries plugging in and going back once, by itself. The result is in [checked]. */
    fun check(kind: DeviceKind) {
        if (isBusy || phase == Phase.PLUGGED) return
        phase = Phase.CHECKING
        run({ usb.check(kind) }) { result ->
            checked = result
            phase = Phase.IDLE
        }
    }

    /** Presses Caps Lock a few dozen times and tells how long the computer took to answer. */
    fun measure(done: (Delay?) -> Unit) {
        if (phase != Phase.PLUGGED) return
        run({ link.measure(PRESSES) }, done)
    }

    /** The emergency button: clears everything of ours away and reconnects the phone's own USB. */
    fun recover(done: (Boolean) -> Unit) {
        run({ usb.recover() }) { ok ->
            if (ok != null && phase == Phase.PLUGGED && way == Way.USB) finished()
            done(ok != null)
        }
    }

    /** The user has read what went wrong, so skipped tests may run again. */
    fun forgetCrashes() {
        run({ usb.forgetCrashes() }) { scan() }
    }

    /** True while the computer may be writing to a file on this phone. */
    val isWritableDisk: Boolean get() = current?.image?.writable == true

    fun send(kind: DeviceKind, data: ByteArray) {
        if (phase == Phase.PLUGGED) link.send(kind, data)
    }

    /** Whatever is held down on the computer is let go, for when the app goes out of sight. */
    fun letGo() {
        for (kind in current?.kinds.orEmpty()) for (report in LetGo.of(kind)) send(kind, report)
    }

    /** Keeps the phone awake until the trial is over, so that it ends on time. Android lets go by itself after that. */
    private fun stayAwake() {
        val power = app.getSystemService(PowerManager::class.java) ?: return
        val lock = trialLock ?: power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "plugas:trial").apply { setReferenceCounted(false) }.also { trialLock = it }
        lock.acquire(trialEnd - SystemClock.elapsedRealtime() + 5000)
    }

    private var trialLock: PowerManager.WakeLock? = null

    private fun finished() {
        feed.ask(null)
        trialLock?.takeIf { it.isHeld }?.release()
        // Bluetooth that never found anyone has nothing to be asked about.
        guest = null
        main.removeCallbacks(leaveScreen)
        justUsed = if (way == Way.USB || reached) current?.kinds.orEmpty() else emptySet()
        trialEnd = 0
        current = null
        phase = Phase.IDLE
        linkState = LinkState.WAITING
        PlugService.stop()
        sound.stop()
        closeWires()
        if (away) main.postDelayed(rest, REST_MS)
    }

    /** Runs [work] in the background and [then] on the main thread, with null if it failed. */
    private fun <T : Any> run(work: () -> T?, then: (T?) -> Unit) {
        changed()
        worker.execute {
            var failure: PlugException? = null
            val result = try {
                work()
            } catch (e: PlugException) {
                failure = e
                null
            } catch (e: Exception) {
                failure = PlugException(PlugError.INTERNAL, e.message ?: e.toString(), e)
                null
            }
            main.post {
                if (failure != null) {
                    // A refused root request has a message of its own on the start screen.
                    if (root != Root.REFUSED || failure.cause !is IOException) error = failure
                    onLog("${failure.code} ${failure.detail}")
                }
                then(result)
                changed()
            }
        }
    }

    private fun startService() {
        try {
            app.startForegroundService(Intent(app, PlugService::class.java))
        } catch (e: RuntimeException) {
            // Without it Android may end the app sooner, but USB still comes back in that case.
            onLog("service: $e")
        }
    }

    private fun changed() {
        for (o in observers.toList()) o()
    }

    // From the links, on their own threads.

    override fun onState(way: Way, state: LinkState) {
        main.post {
            // The cable goes on reporting while Bluetooth is in use.
            if (way != this.way) return@post
            // Pulled out in the middle of a question: nobody waits for the answer any more.
            if (linkState == LinkState.CONNECTED && state == LinkState.WAITING) keyWire?.reset()
            linkState = state
            if (state == LinkState.CONNECTED) {
                stalled = false
                reached = true
            }
            changed()
        }
    }

    override fun onData(kind: DeviceKind, data: ByteArray) {
        // Sound can't wait for whatever the screens are doing.
        if (kind == DeviceKind.SOUND_CARD) return sound.heard(data)
        if (kind == DeviceKind.SECURITY_KEY) return keyWire?.heard(data) ?: Unit
        if (kind == DeviceKind.PRINTER) return printWire?.heard(data) ?: Unit
        if (kind == DeviceKind.DISPLAY) return display?.heard(data) ?: Unit
        if (kind == DeviceKind.SMART_CARD) return cardWire?.heard(data) ?: Unit
        main.post {
            if (kind == DeviceKind.WEBCAM) {
                feed.ask(PictureSize.parse(Wire.decodeText(data)))
                return@post changed()
            }
            serialText.append(serialDecoder.decode(data))
            if (serialText.length > SERIAL_LIMIT) serialText.delete(0, serialText.length - SERIAL_LIMIT)
            changed()
        }
    }

    override fun onGuest(guest: ScreenGuest?) {
        main.post {
            if (phase != Phase.PLUGGED && phase != Phase.PLUGGING || way != Way.DIRECT) return@post
            this.guest = guest
            changed()
        }
    }

    override fun onGone(why: String) {
        main.post {
            if (screen?.player?.broken == true) error = PlugException(PlugError.SCREEN_NO_PICTURE, why)
            nextGuest()
        }
    }

    override fun onTouch() {
        main.post { changed() }
    }

    override fun onStalled() {
        main.post {
            stalled = true
            changed()
        }
    }

    override fun onTrialOver(error: PlugException?) {
        main.post {
            if (phase == Phase.PLUGGED) {
                trialEnd = 0
                if (error == null) {
                    trialOver = true
                    finished()
                } else {
                    // Still plugged in. The button to go back stays on screen for another try.
                    this.error = error
                }
            }
            changed()
        }
    }

    override fun onEnded(why: PlugException) {
        main.post {
            if (phase == Phase.PLUGGED) {
                if (why.code in GONE) finished()
                error = why
            }
            changed()
        }
    }

    override fun onLog(line: String) {
        synchronized(logLines) {
            logLines.addLast(line)
            while (logLines.size > LOG_LINES) logLines.removeFirst()
        }
    }

    override fun onClosed(way: Way) {
        main.post {
            if (way == Way.USB && root == Root.GRANTED) root = Root.UNKNOWN
            if (way == this.way && phase == Phase.UNPLUGGING) {
                finished()
            } else if (way == this.way && phase == Phase.PLUGGED) {
                finished()
                if (way == Way.USB) return@post afterLoss()
                if (way == Way.DIRECT) {
                    // Whatever is still open is put back first.
                    run({ screen?.unplug() }) {}
                    error = PlugException(PlugError.SCREEN_LOST, "")
                    return@post changed()
                }
                error = PlugException(PlugError.BLUETOOTH_LOST, "$way ended")
            }
            changed()
        }
    }

    /** The helper's watchdog has most likely done this already. If both were ended, nobody else would. */
    private fun afterLoss() {
        phase = Phase.UNPLUGGING
        run({ usb.recover() }) { ok ->
            phase = Phase.IDLE
            if (ok != null) error = PlugException(PlugError.HELPER_LOST, "")
        }
    }

    /** After these nothing of ours is plugged in any more. */
    private val GONE = setOf(PlugError.TAKEN_OVER, PlugError.LEFT_ALONE, PlugError.RESTORED_LATE)

    private const val AWAY_MS = 60_000L

    /** Soon, because newer Androids stop an app that is out of sight altogether after ten seconds. */
    private const val REST_MS = 5_000L
    private const val SERIAL_LIMIT = 60_000
    private const val LOG_LINES = 300

    /** Even, so that Caps Lock ends as it was. */
    private const val PRESSES = 40
}

/** Decodes text that arrives in pieces, where a Chinese character may be cut in the middle. */
class Utf8Stream {
    private var rest = ByteArray(0)

    fun decode(piece: ByteArray): String {
        val all = rest + piece
        var end = all.size
        // At most the last three bytes can belong to a character that is still incomplete.
        for (back in 1..minOf(3, all.size)) {
            val b = all[all.size - back].toInt() and 0xFF
            if (b and 0xC0 == 0x80) continue
            val needed = when {
                b >= 0xF0 -> 4
                b >= 0xE0 -> 3
                b >= 0xC0 -> 2
                else -> 1
            }
            if (needed > back) end = all.size - back
            break
        }
        rest = all.copyOfRange(end, all.size)
        return String(all, 0, end, Charsets.UTF_8)
    }
}
