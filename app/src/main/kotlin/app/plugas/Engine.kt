// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import app.plugas.core.CheckReport
import app.plugas.core.Delay
import app.plugas.core.DeviceKind
import app.plugas.core.HelperClient
import app.plugas.core.HelperMain
import app.plugas.core.ImageFile
import app.plugas.core.PlugError
import app.plugas.core.PlugException
import app.plugas.core.PlugRequest
import app.plugas.core.ScanReport
import java.io.File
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
 * waiting for the root helper happens on one background thread, so steps can't overtake each other.
 */
object Engine : HelperClient.Listener {
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "engine") }
    private var client: HelperClient? = null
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
    var usbState = ""
        private set
    var error: PlugException? = null
        private set
    var images: List<ImageFile>? = null
        private set

    /** Set after unplugging, so that the app can ask whether it worked. */
    var justUsed: Set<DeviceKind> = emptySet()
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

    fun scan() {
        if (isBusy || phase == Phase.PLUGGED) return
        phase = Phase.SCANNING
        run({ connected().scan() }) { result ->
            report = result ?: report
            phase = Phase.IDLE
        }
    }

    fun loadImages() = run({ connected().images() }) { images = it ?: emptyList() }

    fun createImage(name: String, size: Long, done: (ImageFile?) -> Unit) =
        run({ connected().createImage(name, size) }) { image ->
            if (image != null) images = images.orEmpty() + image
            done(image)
        }

    fun plug(request: PlugRequest) {
        if (isBusy || phase == Phase.PLUGGED) return
        phase = Phase.PLUGGING
        serialText.setLength(0)
        serialDecoder = Utf8Stream()
        stalled = false
        run({ connected().plug(request) }) { ok ->
            if (ok != null) {
                current = request
                phase = Phase.PLUGGED
                trialEnd = if (request.trialSeconds > 0) SystemClock.elapsedRealtime() + request.trialSeconds * 1000L else 0
                startService()
            } else {
                phase = Phase.IDLE
            }
        }
    }

    fun unplug() {
        if (phase != Phase.PLUGGED) return
        phase = Phase.UNPLUGGING
        run({ client?.unplug() }) { ok ->
            // Without a helper there is nothing left to unplug: it gave USB back when it ended.
            if (ok != null || client == null) finished() else phase = Phase.PLUGGED
        }
    }

    /** The user says that the device works, so it stays. */
    fun keep() {
        if (trialEnd == 0L) return
        run({ client?.keep() }) { ok -> if (ok != null) trialEnd = 0 }
    }

    /** Tries plugging in and going back once, by itself. The result is in [checked]. */
    fun check(kind: DeviceKind) {
        if (isBusy || phase == Phase.PLUGGED) return
        phase = Phase.CHECKING
        run({ connected().check(kind) }) { result ->
            checked = result
            phase = Phase.IDLE
        }
    }

    /** Presses Caps Lock a few dozen times and tells how long the computer took to answer. */
    fun measure(done: (Delay?) -> Unit) {
        if (phase != Phase.PLUGGED) return
        run({ client?.measure(PRESSES) }, done)
    }

    /** The emergency button: clears everything of ours away and reconnects the phone's own USB. */
    fun recover(done: (Boolean) -> Unit) {
        run({ connected().recover() }) { ok ->
            if (ok != null && phase == Phase.PLUGGED) finished()
            done(ok != null)
        }
    }

    /** The user has read what went wrong, so skipped tests may run again. */
    fun forgetCrashes() {
        run({ connected().forgetCrashes() }) { scan() }
    }

    /** True while the computer may be writing to a file on this phone. */
    val isWritableDisk: Boolean get() = current?.image?.writable == true

    fun send(kind: DeviceKind, data: ByteArray) {
        if (phase == Phase.PLUGGED) client?.send(kind, data)
    }

    private fun finished() {
        justUsed = current?.kinds.orEmpty()
        trialEnd = 0
        current = null
        phase = Phase.IDLE
        usbState = ""
        PlugService.stop()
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
                    if (root != Root.REFUSED) error = failure
                    onLog("${failure.code} ${failure.detail}")
                }
                then(result)
                changed()
            }
        }
    }

    /** Called on the worker thread. Shows the root manager's question the first time. */
    private fun connected(): HelperClient {
        client?.let { return it }
        main.post {
            root = Root.ASKING
            changed()
        }
        try {
            val state = File(app.filesDir, "root").apply { mkdirs() }
            // Work profiles and second users have shared storage of their own.
            val user = Process.myUid() / 100000
            val command = HelperMain.command(app.applicationInfo.sourceDir, state.path, "/data/media/$user")
            val process = ProcessBuilder("su", "-c", command).start()
            val fresh = HelperClient(process, this)
            fresh.connect(60)
            client = fresh
            main.post {
                root = Root.GRANTED
                rootDetail = ""
                changed()
            }
            return fresh
        } catch (e: Exception) {
            main.post {
                root = Root.REFUSED
                rootDetail = e.message.orEmpty()
                changed()
            }
            throw e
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

    // From the helper, on its own threads.

    override fun onState(state: String) {
        main.post {
            usbState = state
            if (state == "configured") stalled = false
            changed()
        }
    }

    override fun onData(kind: DeviceKind, data: ByteArray) {
        main.post {
            serialText.append(serialDecoder.decode(data))
            if (serialText.length > SERIAL_LIMIT) serialText.delete(0, serialText.length - SERIAL_LIMIT)
            changed()
        }
    }

    override fun onStalled(kind: DeviceKind) {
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

    override fun onLog(line: String) {
        synchronized(logLines) {
            logLines.addLast(line)
            while (logLines.size > LOG_LINES) logLines.removeFirst()
        }
    }

    override fun onClosed() {
        client = null
        main.post {
            if (root == Root.GRANTED) root = Root.UNKNOWN
            if (phase == Phase.PLUGGED) {
                finished()
                error = PlugException(PlugError.INTERNAL, "helper ended")
            }
            changed()
        }
    }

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
