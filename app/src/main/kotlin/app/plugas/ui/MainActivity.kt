// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewAnimationUtils
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.window.OnBackInvokedDispatcher
import android.widget.CheckBox
import android.widget.FrameLayout
import app.plugas.Engine
import app.plugas.LinkState
import app.plugas.Phase
import app.plugas.PrintTray
import app.plugas.Root
import app.plugas.Way
import app.plugas.core.CheckReport
import app.plugas.core.CheckResult
import app.plugas.core.CheckStep
import app.plugas.core.Compatibility
import app.plugas.core.DeviceKind
import app.plugas.core.screen.ScreenSize
import app.plugas.core.DiskImage
import app.plugas.core.Layouts
import app.plugas.core.PlugError
import app.plugas.core.PlugRequest
import app.plugas.core.ScanReport
import app.plugas.core.Support
import app.plugas.core.Target
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.math.hypot

/** One screen of the app. [refresh] is called whenever something in [Engine] changed. */
abstract class Screen(val host: MainActivity) {
    /** Colours of this screen. A device in use fills it with the colour of its category. */
    open val kit: Kit get() = host.kit
    abstract val view: View
    abstract fun refresh()

    /** The phone was turned or the window got another size. */
    open fun onResize() = refresh()
    open fun onLeave() {}

    /** Closes what is open inside this screen. False if there is nothing, and then the screen itself goes. */
    open fun onBack(): Boolean = false
}

class MainActivity : Activity() {
    lateinit var kit: Kit
        private set
    lateinit var store: Store
        private set
    val version: String get() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    /** Of several plugged devices, the one to show first. */
    var prefer: DeviceKind? = null
    val night by lazy { Palette.isNight(this) }
    private lateinit var root: FrameLayout

    /** Holds the screen, clear of the system's bars. */
    private lateinit var frame: FrameLayout
    private var screen: Screen? = null
    private val observer: () -> Unit = { onEngineChanged() }
    private var dialog: Dialog? = null

    /** The question whether to unplug, which has no point any more once nothing is plugged in. */
    private var leaving: Dialog? = null

    /** The screens that led to this one, for going back one by one. Empty on the start screen and while something is plugged in. */
    private val trail = ArrayDeque<Screen>()
    private var unfolding: View? = null
    private var touchX = 0f
    private var touchY = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = Kit(this, Palette.plain(night))
        store = Store(getSharedPreferences("plugas", Context.MODE_PRIVATE))
        frame = FrameLayout(this)
        root = FrameLayout(this).apply { addView(frame) }
        setContentView(root)
        drawBehindBars()
        if (Build.VERSION.SDK_INT >= 33) listenForBack()
        show(if (Engine.phase == Phase.PLUGGED) ControlScreen(this) else HomeScreen(this))
        // Later starts go straight on: root was granted before, so no question comes up.
        if (store.wasGranted && Engine.report == null) Engine.scan()
        if (savedInstanceState == null && intent?.action == ACTION_UNPLUG) unplug()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_UNPLUG) unplug()
    }

    /** The one place that unplugs, so that the reminder to eject can't be missed. */
    fun unplug() {
        if (Engine.phase != Phase.PLUGGED) return
        if (!Engine.isWritableDisk) {
            Engine.unplug()
            return
        }
        ask(
            Texts.EJECT_TITLE, Texts.EJECT_BODY, null,
            Choice(Texts.EJECT_DONE) { Engine.unplug() }, Choice(Texts.CANCEL),
        )
        leaving = dialog
    }

    /** Asked when going back from a device in use. Going back once more means to stay. */
    private fun askLeave(from: ControlScreen) {
        from.letGo()
        val drive = Engine.isWritableDisk
        val body = when {
            drive -> Texts.LEAVE_DRIVE
            Engine.way == Way.BLUETOOTH -> Texts.LEAVE_AIR
            Engine.way == Way.DIRECT -> Texts.LEAVE_SCREEN
            Engine.way == Way.NFC -> Texts.LEAVE_TOUCH
            else -> Texts.LEAVE_BODY
        }
        ask(
            Texts.leaveTitle(Engine.current?.kinds.orEmpty()), body, null,
            Choice(if (drive) Texts.EJECT_LEAVE else Texts.LEAVE) { Engine.unplug() }, Choice(Texts.STAY),
        )
        leaving = dialog
    }

    override fun onStart() {
        super.onStart()
        Engine.observe(observer)
        Engine.lookAtBluetooth()
        Engine.outOfSight(false)
        onEngineChanged()
    }

    override fun onStop() {
        Engine.stopObserving(observer)
        // A key or button must not stay pressed on the computer while the app is out of sight.
        screen?.onLeave()
        Engine.letGo()
        Engine.outOfSight(true)
        super.onStop()
    }

    override fun onDestroy() {
        dialog?.dismiss()
        super.onDestroy()
    }

    /** From Android 16 on, apps built for it are no longer told about the back key in the old way. */
    @SinceApi(33)
    private fun listenForBack() =
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { goBack() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = goBack()

    /** One step back: what is open on this screen, then the screen before it, and from the start screen out of the app. */
    fun goBack() {
        val now = screen
        when {
            now == null || now is HomeScreen -> moveTaskToBack(true)
            now.onBack() -> Unit
            now is ControlScreen -> when {
                Engine.phase != Phase.PLUGGED -> Unit
                // Nobody is connected yet, so there is nothing to lose.
                now.alone -> Engine.unplug()
                else -> askLeave(now)
            }
            Engine.phase == Phase.PLUGGED -> show(ControlScreen(this))
            else -> replace(trail.removeLastOrNull() ?: HomeScreen(this))
        }
    }

    /** Goes one step further. [goBack] returns to the screen of now. */
    fun open(next: Screen) {
        screen?.let { trail.addLast(it) }
        replace(next)
    }

    /** Starts anew from [next]: from there, back leads to the start screen. */
    fun show(next: Screen) {
        trail.clear()
        replace(next)
    }

    private fun replace(next: Screen) {
        screen?.onLeave()
        endUnfolding()
        currentFocus?.let {
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0)
        }
        screen = next
        if (next !is ControlScreen) turn(null)
        if (next is ControlScreen && frame.childCount > 0 && root.isAttachedToWindow && motionAllowed) unfold(next) else place(next)
        next.refresh()
    }

    private fun place(next: Screen) {
        frame.removeAllViews()
        frame.addView(next.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        paint(next.kit.color)
    }

    private var turned: Boolean? = null

    /** Holds the screen sideways, or upright, or as the phone is held. */
    fun turn(wide: Boolean?) {
        turned = wide
        requestedOrientation = when (wide) {
            true -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            false -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            null -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    /** The colour of the device spreads from where the finger was, then its controls are there. */
    private fun unfold(next: Screen) {
        val cover = View(this).apply {
            setBackgroundColor(next.kit.color.background)
            // So that nothing below it can be tapped any more.
            isClickable = true
        }
        root.addView(cover, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // The cover has no size before the next layout, and a reveal needs one.
        cover.measure(
            View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY),
        )
        cover.layout(0, 0, root.width, root.height)
        val far = hypot(root.width.toFloat(), root.height.toFloat())
        unfolding = cover
        ViewAnimationUtils.createCircularReveal(cover, touchX.toInt(), touchY.toInt(), 0f, far).apply {
            duration = UNFOLD_MS
            start()
        }
        // By the clock and not by the animation's own word, so that nothing can leave the cover on the controls.
        root.postDelayed({
            if (unfolding === cover) {
                endUnfolding()
                place(next)
            }
        }, UNFOLD_MS)
    }

    private fun endUnfolding() {
        unfolding?.let { root.removeView(it) }
        unfolding = null
    }

    /** Set while a picture has the whole screen, behind the bars and the camera cut-out too. */
    private var filled = false

    /** Gives the screen everything there is, or takes it back. The bars come out with a swipe from the edge. */
    fun fill(on: Boolean) {
        if (filled == on || Build.VERSION.SDK_INT < 30) return
        filled = on
        fill30(on)
    }

    @SinceApi(30)
    private fun fill30(on: Boolean) {
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (on) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (on) hide(WindowInsets.Type.systemBars()) else show(WindowInsets.Type.systemBars())
        }
        frame.requestApplyInsets()
    }

    /** Colours the whole window, bars included. */
    fun paint(color: Palette) {
        root.setBackgroundColor(color.background)
        if (Build.VERSION.SDK_INT >= 30) paintBars30(color) else paintBars(color)
    }

    @Suppress("DEPRECATION")
    private fun paintBars(color: Palette) {
        root.systemUiVisibility = if (color.isDark) 0
        else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }

    @SinceApi(30)
    private fun paintBars30(color: Palette) {
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (color.isDark) 0 else light, light)
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        touchX = e.x
        touchY = e.y
        return super.dispatchTouchEvent(e)
    }

    override fun onConfigurationChanged(now: Configuration) {
        super.onConfigurationChanged(now)
        screen?.onResize()
    }

    /** Keeps the picture the way it stands now, while the phone itself is the control. */
    fun still(on: Boolean) {
        if (on) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED else turn(turned)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        screen?.refresh()
        if (code == ASK_BLUETOOTH) if (mayUseBluetooth()) resumeWireless() else {
            waiting = null
            then = null
            askSettings(Texts.BT_PERMISSION_TITLE, PlugError.BLUETOOTH_DENIED)
        }
        if (code == ASK_WIFI) if (checkSelfPermission(NEARBY_WIFI) == PackageManager.PERMISSION_GRANTED) openScreen()
        else askSettings(Texts.WIFI_PERMISSION_TITLE, PlugError.WIFI_DENIED)
    }

    /** After a second "no" Android doesn't ask again, so the settings are the only way left. */
    private fun askSettings(title: String, why: PlugError) = ask(
        title, Texts.error(why), null,
        Choice(Texts.OPEN_SETTINGS) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        },
        Choice(Texts.CANCEL),
    )

    private var keeping: PrintTray.Paper? = null

    /** Android asks where the copy should go. */
    fun keep(paper: PrintTray.Paper) {
        keeping = paper
        try {
            startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf").putExtra(Intent.EXTRA_TITLE, paper.file.name),
                ASK_PLACE,
            )
        } catch (_: ActivityNotFoundException) {
            message(Texts.name(DeviceKind.PRINTER), Texts.PRINT_NOT_KEPT)
        }
    }

    private fun copyTo(place: Uri) {
        val paper = keeping ?: return
        keeping = null
        thread(name = "keep") {
            val worked = try {
                val out = contentResolver.openOutputStream(place) ?: throw IOException("no place")
                out.use { to -> paper.file.inputStream().use { it.copyTo(to) } }
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            if (!worked) runOnUiThread { message(Texts.name(DeviceKind.PRINTER), Texts.PRINT_NOT_KEPT) }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code == ASK_PLACE) data?.data?.takeIf { result == RESULT_OK }?.let { copyTo(it) }
        if (code != ASK_BLUETOOTH) return
        if (Engine.isBluetoothOn) resumeWireless() else {
            waiting = null
            then = null
        }
    }

    // As a second screen

    /** The one place that starts it. */
    fun goScreen() {
        if (Engine.isBusy || Engine.screen == null) return
        if (checkSelfPermission(NEARBY_WIFI) == PackageManager.PERMISSION_GRANTED) return openScreen()
        ask(
            Texts.WIFI_PERMISSION_TITLE, Texts.WIFI_PERMISSION_BODY, null,
            Choice(Texts.GO_ON) { requestPermissions(arrayOf(NEARBY_WIFI), ASK_WIFI) }, Choice(Texts.CANCEL),
        )
    }

    private fun openScreen() {
        askNotify()
        Engine.plug(PlugRequest(setOf(DeviceKind.SCREEN)), Way.DIRECT)
    }

    // Being touched

    /** A security key is nothing without a screen lock. */
    private fun askLock() = ask(
        Texts.KEY_LOCK_TITLE, Texts.KEY_LOCK_BODY, null,
        Choice(Texts.OPEN_SETTINGS) { settings(Settings.ACTION_SECURITY_SETTINGS) }, Choice(Texts.CANCEL),
    )

    fun settings(page: String) = try {
        startActivity(Intent(page))
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }

    /** The one place that starts it. What a tag gives away is set before. */
    fun goTouch(kind: DeviceKind) {
        if (Engine.isBusy) return
        if (kind == DeviceKind.SECURITY_KEY && !Engine.keys.ready) return askLock()
        if (!Engine.touch.isOn) return ask(
            Texts.NFC_OFF_TITLE, Texts.error(PlugError.NFC_OFF), null,
            Choice(Texts.OPEN_SETTINGS) { settings(Settings.ACTION_NFC_SETTINGS) }, Choice(Texts.CANCEL),
        )
        askNotify()
        Engine.plug(PlugRequest(setOf(kind)), Way.NFC)
    }

    private var inFront = false
    private var claimed = false
    private var reading = false

    /** Android lets a screen claim touches for itself only while it is in front. */
    private fun claim() {
        val cards = inFront && Engine.phase == Phase.PLUGGED && Engine.way == Way.USB && DeviceKind.SMART_CARD in Engine.current?.kinds.orEmpty()
        if (cards != reading) {
            reading = cards
            Engine.desk.front(this, cards)
        }
        val want = inFront && Engine.phase == Phase.PLUGGED && Engine.way == Way.NFC
        if (want == claimed) return
        claimed = want
        Engine.touch.front(this, want)
    }

    override fun onResume() {
        super.onResume()
        inFront = true
        claim()
    }

    override fun onPause() {
        inFront = false
        claim()
        super.onPause()
    }

    // Over Bluetooth

    /** What to go on with once Android's questions are answered: the devices, and whom to call. */
    private var waiting: Pair<PlugRequest, String>? = null
    private var then: (() -> Unit)? = null

    /** Does [go] once Bluetooth may be used and is on. */
    fun withBluetooth(go: () -> Unit) {
        waiting = null
        then = go
        askBluetooth()
    }

    /** The one place that starts Bluetooth. With [call], the address of a paired device, that one is called right away. */
    fun goWireless(request: PlugRequest, call: String = "") {
        waiting = request to call
        then = null
        askBluetooth()
    }

    private fun askBluetooth() {
        if (mayUseBluetooth()) return resumeWireless()
        ask(
            Texts.BT_PERMISSION_TITLE, Texts.BT_PERMISSION_BODY, null,
            Choice(Texts.GO_ON) { if (Build.VERSION.SDK_INT >= 31) requestPermissions(BLUETOOTH_PERMISSIONS, ASK_BLUETOOTH) },
            Choice(Texts.CANCEL),
        )
    }

    private fun mayUseBluetooth() = Build.VERSION.SDK_INT < 31 ||
        BLUETOOTH_PERMISSIONS.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    @Suppress("DEPRECATION")
    private fun resumeWireless() {
        if (waiting == null && then == null) return
        if (!Engine.isBluetoothOn) {
            // Android asks whether to switch it on.
            return open(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }
        val go = then
        val (request, call) = waiting ?: (null to "")
        waiting = null
        then = null
        if (go != null) return go()
        askNotify()
        if (request != null) Engine.plug(request, Way.BLUETOOTH, call)
    }

    /** Android asks first, and stops showing the phone to others after two minutes. */
    fun beFound() = open(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120))

    @Suppress("DEPRECATION")
    private fun open(question: Intent) = try {
        startActivityForResult(question, if (question.action == BluetoothAdapter.ACTION_REQUEST_ENABLE) ASK_BLUETOOTH else 0)
    } catch (_: ActivityNotFoundException) {
        message(Texts.WAY_BLUETOOTH, Texts.error(PlugError.BLUETOOTH_CLOSED))
    } catch (_: SecurityException) {
        message(Texts.WAY_BLUETOOTH, Texts.error(PlugError.BLUETOOTH_DENIED))
    }

    private fun onEngineChanged() {
        if (Engine.root == Root.GRANTED) store.wasGranted = true
        if (Engine.phase == Phase.PLUGGED) {
            store.last = Engine.current
            store.way = Engine.way
            if (Engine.way == Way.BLUETOOTH) store.air = true
            if (Engine.way == Way.BLUETOOTH && Engine.linkState == LinkState.CONNECTED) store.host = Engine.hostAddress
        }
        if (Engine.phase != Phase.PLUGGED) leaving?.dismiss()
        claim()
        when {
            Engine.phase == Phase.PLUGGED && screen !is ControlScreen && screen !is DiagnosticsScreen -> show(ControlScreen(this))
            Engine.phase == Phase.IDLE && screen is ControlScreen -> show(HomeScreen(this))
            Engine.phase == Phase.IDLE && Engine.report != null && !store.sawResult -> {
                store.sawResult = true
                show(ResultScreen(this))
            }
            else -> screen?.refresh()
        }
        if (dialog?.isShowing == true) return
        val error = Engine.error
        val used = Engine.justUsed
        val checked = Engine.checked
        if (error != null) {
            Engine.clearError()
            if (error.code == PlugError.BLUETOOTH_REFUSED || error.code == PlugError.BLUETOOTH_BUSY) store.air = false
            message(Texts.APP, Texts.error(error.code) + "\n\n" + error.detail.take(300))
        } else if (checked != null) {
            Engine.checked = null
            store.lastCheck = checked.text()
            screen?.refresh()
            message(Texts.CHECK_TITLE, describe(checked))
        } else if (used.isNotEmpty() && Engine.phase == Phase.IDLE) {
            Engine.justUsed = emptySet()
            // Who has said that it works need not say so every time.
            if (Engine.trialOver || used.any { store.feedback(it, Engine.way) != Store.GOOD }) askFeedback(used)
        }
    }

    private fun describe(r: CheckReport): String {
        val sum = when {
            !r.passed -> Texts.CHECK_BAD
            r.lines.any { it.step == CheckStep.COMPUTER && it.result == CheckResult.SKIPPED } -> Texts.CHECK_NO_COMPUTER
            else -> Texts.CHECK_GOOD
        }
        return sum + "\n\n" + r.lines.joinToString("\n") {
            val mark = when (it.result) {
                CheckResult.PASSED -> "✓"
                CheckResult.FAILED -> "✗"
                CheckResult.SKIPPED -> "–"
            }
            mark + " " + Texts.step(it.step)
        }
    }

    /** The one place that lets USB be tried on a phone for the first time. */
    fun askUsb() {
        if (Engine.isBusy) return
        ask(Texts.USB_TRY_TITLE, Texts.USB_TRY_BODY, null, Choice(Texts.USB_TRY_BUTTON) { Engine.scan(agreed = true) }, Choice(Texts.CANCEL))
    }

    fun askCheck() = ask(Texts.CHECK_TITLE, Texts.CHECK_BODY, null, Choice(Texts.CHECK_BUTTON) { check() }, Choice(Texts.CANCEL))

    private fun check() {
        val kind = Engine.report?.let { checkable(it) }
        if (kind == null) message(Texts.CHECK_TITLE, Texts.CHECK_NONE) else Engine.check(kind)
    }

    fun recover() = Engine.recover { ok -> if (ok) message(Texts.APP, Texts.RECOVERED) }

    fun measure() {
        if (Engine.linkState != LinkState.CONNECTED) return message(Texts.DELAY, Texts.STATE_WAITING)
        ask(Texts.DELAY, Texts.DELAY_RUNNING, null)
        Engine.measure { delay ->
            val usual = delay?.within(50)
            val most = delay?.within(95)
            // An error has a message of its own, shown when this one closes.
            if (delay == null) dialog?.dismiss()
            else if (usual == null || most == null) message(Texts.DELAY, Texts.DELAY_NONE)
            else {
                fun millis(micros: Int) = "%.1f".format(micros / 1000.0)
                store.lastDelay = "delay ${millis(usual)} ms usually, ${millis(most)} ms for 95% of ${delay.micros.size}"
                message(Texts.DELAY, Texts.delay(millis(usual), millis(most), delay.micros.size))
            }
        }
    }

    /** From now on these devices start without a trial. */
    fun keep() {
        Engine.current?.kinds?.forEach { store.setTried(it) }
        Engine.keep()
    }

    /** The one place that starts plugging in, so that the warning can't be skipped by accident. */
    fun plug(request: PlugRequest) {
        if (DeviceKind.SECURITY_KEY in request.kinds && !Engine.keys.ready) return askLock()
        if (!store.warned) {
            val again = CheckBox(this).apply {
                text = Texts.WARN_AGAIN
                textSize = 15f
                setTextColor(kit.color.text)
                minHeight = kit.dp(48)
            }
            ask(
                Texts.WARN_TITLE, Texts.WARN_BODY, again,
                Choice(Texts.PLUG) {
                    store.warned = again.isChecked
                    reallyPlug(request)
                },
                Choice(Texts.CANCEL),
            )
        } else {
            reallyPlug(request)
        }
    }

    /** For the notification with the way back. Only once, and nothing depends on the answer. */
    private fun askNotify() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !store.askedNotify
        ) {
            store.askedNotify = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun reallyPlug(request: PlugRequest) {
        askNotify()
        // Pulling a drive while the computer writes to it would do harm, so that one gets no trial.
        val sides = if (Build.VERSION.SDK_INT >= 30) wholeScreen() else resources.displayMetrics.let { ScreenSize(it.widthPixels, it.heightPixels, 60) }
        val held = if (DeviceKind.DISPLAY !in request.kinds) null else if (sides.upright == store.screenUpright) sides else ScreenSize(sides.height, sides.width, 60)
        val trial = request.image?.writable != true && request.kinds.any { !store.tried(it) }
        Engine.plug(request.copy(trialSeconds = if (trial) TRIAL_SECONDS else request.trialSeconds, panel = held))
    }

    @SinceApi(30)
    private fun wholeScreen() = windowManager.maximumWindowMetrics.bounds.let { ScreenSize(it.width(), it.height(), 60) }

    private fun askFeedback(kinds: Set<DeviceKind>) {
        val why = if (Engine.trialOver) Texts.TRIAL_OVER + "\n\n" else ""
        Engine.trialOver = false
        ask(
            Texts.FEEDBACK_TITLE, "$why${Texts.names(kinds)}\n\n${Texts.FEEDBACK_BODY}", null,
            Choice(Texts.FEEDBACK_GOOD) { mark(kinds, Store.GOOD) },
            Choice(Texts.FEEDBACK_BAD) { mark(kinds, Store.BAD) },
            Choice(Texts.FEEDBACK_SKIP),
        )
    }

    private fun mark(kinds: Set<DeviceKind>, value: String) {
        for (k in kinds) store.setFeedback(k, value, Engine.way)
        if (value == Store.GOOD && Engine.way == Way.USB) for (k in kinds) store.setTried(k)
        screen?.refresh()
    }

    fun message(title: String, body: String) = ask(title, body, null, Choice(Texts.CLOSE))

    /** One question at a time: a new one takes the place of the last. */
    fun ask(title: String, body: CharSequence, content: View?, vararg choices: Choice) {
        dialog?.dismiss()
        if (isFinishing) return
        dialog = Sheet.show(this, kit, title, body, content, choices.toList()).apply {
            setOnDismissListener { frame.post { if (!isDestroyed) onEngineChanged() } }
        }
    }

    fun <T> choose(title: String, body: String, items: List<T>, current: T, label: (T) -> String, pick: (T) -> Unit) = ask(
        title, body, Sheet.options(kit, items, current, label) {
            dialog?.dismiss()
            pick(it)
        },
    )

    @Suppress("DEPRECATION")
    private fun drawBehindBars() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) drawBehindBars30() else frame.fitsSystemWindows = true
    }

    @SinceApi(30)
    @Suppress("DEPRECATION")
    private fun drawBehindBars30() {
        window.setDecorFitsSystemWindows(false)
        frame.setOnApplyWindowInsetsListener { v, insets -> keepClear(v, insets) }
    }

    /** Keeps the content clear of the bars, the camera cut-out and the on-screen keyboard. */
    @SinceApi(30)
    private fun keepClear(v: View, insets: WindowInsets): WindowInsets {
        if (filled) {
            v.setPadding(0, 0, 0, 0)
            return WindowInsets.CONSUMED
        }
        val b = insets.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
        )
        v.setPadding(b.left, b.top, b.right, b.bottom)
        return WindowInsets.CONSUMED
    }

    companion object {
        const val ACTION_UNPLUG = "app.plugas.UNPLUG"
        const val TRIAL_SECONDS = 30
        private const val ASK_BLUETOOTH = 2
        private const val ASK_WIFI = 3
        private const val ASK_PLACE = 4
        private const val NEARBY_WIFI = "android.permission.NEARBY_WIFI_DEVICES"
        private val BLUETOOTH_PERMISSIONS = arrayOf("android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_ADVERTISE")
        private const val UNFOLD_MS = 280L

        /** The least intrusive device this phone can be for a moment. */
        fun checkable(report: ScanReport): DeviceKind? = listOf(DeviceKind.MOUSE, DeviceKind.MIDI, DeviceKind.SERIAL)
            .firstOrNull { Compatibility.verdict(it, report).support == Support.YES }
    }
}

/** Marks code that runs only after a version check. tools/ApiCheck.java skips it. */
@Retention(AnnotationRetention.BINARY)
annotation class SinceApi(val level: Int)

/** What the app remembers between starts. Nothing in here leaves the phone by itself. */
class Store(private val prefs: SharedPreferences) {
    var wasGranted by flag("granted")
    var warned by flag("warned")
    var askedNotify by flag("asked-notify")
    var askedCamera by flag("asked-camera")
    var askedMicrophone by flag("asked-microphone")
    var sawResult by flag("saw-result")
    var scanEnter by flag("scan-enter", true)
    var webcamFront by flag("webcam-front")
    var touchWide by flag("touch-wide", true)

    /** Which television set the remote control was for, and which of its numbers it listened to. */
    var brand by word("remote-brand")
    var remote by word("remote")
    var beaconKind by flag("beacon-place-kind", true)
    var beaconPlace by word("beacon-place")
    var beaconPart by word("beacon-part", "1")
    var beaconSpot by word("beacon-spot", "1")
    var beaconLink by word("beacon-link")
    var askedPlace by flag("asked-place")
    var penWide by flag("pen-wide", true)

    /** How hard a finger presses on the drawing tablet, in hundredths. */
    var penForce: Int
        get() = prefs.getInt("pen-force", 50)
        set(v) = prefs.edit().putInt("pen-force", v).apply()

    /** At how many degrees the steering wheel is turned all the way. */
    var wheelFull: Int
        get() = prefs.getInt("wheel-full", 90)
        set(v) = prefs.edit().putInt("wheel-full", v).apply()
    var dialUse: String
        get() = prefs.getString("dial-use", "").orEmpty()
        set(v) = prefs.edit().putString("dial-use", v).apply()

    /** What the tag gave away last. It never goes into the report. */
    var tagCard by flag("tag-card")
    fun tag(field: String): String = prefs.getString("tag-$field", "").orEmpty()
    fun setTag(field: String, value: String) = prefs.edit().putString("tag-$field", value).apply()

    /** What was plugged in last, to offer it again with one tap. */
    var last: PlugRequest?
        get() {
            val names = prefs.getString("last-kinds", "").orEmpty().split(",")
            val kinds = DeviceKind.values().filter { it.name in names }.toSet()
            val path = prefs.getString("last-image", "").orEmpty()
            if (kinds.isEmpty() || HomeScreen.needsImage(kinds) && path.isEmpty()) return null
            return PlugRequest(kinds, if (path.isEmpty()) null else DiskImage(path, prefs.getBoolean("last-writable", false)))
        }
        set(v) {
            if (v == null || v.copy(trialSeconds = 0) == last) return
            prefs.edit().putString("last-kinds", v.kinds.joinToString(",") { it.name })
                .putString("last-image", v.image?.path.orEmpty()).putBoolean("last-writable", v.image?.writable == true).apply()
        }

    /** What the computer's keyboard is set to. The app can't find that out by itself. */
    var layout: Layouts
        get() = Layouts.values().firstOrNull { it.name == prefs.getString("layout", "") } ?: Layouts.US
        set(v) = prefs.edit().putString("layout", v.name).apply()

    var target: Target
        get() = Target.values().firstOrNull { it.name == prefs.getString("target", "") } ?: Target.ANY
        set(v) = prefs.edit().putString("target", v.name).apply()

    /** The last measured delay, for the diagnostic report. */
    var lastDelay: String
        get() = prefs.getString("last-delay", "").orEmpty()
        set(v) = prefs.edit().putString("last-delay", v).apply()

    /** True the first few times. Who has used a thing that often knows how it goes. */
    fun stillNew(what: String): Boolean {
        val times = prefs.getInt("seen-$what", 0)
        if (times < NEW_TIMES) prefs.edit().putInt("seen-$what", times + 1).apply()
        return times < NEW_TIMES
    }

    var pointerSpeed: Int
        get() = prefs.getInt("pointer-speed", 50)
        set(v) = prefs.edit().putInt("pointer-speed", v).apply()

    /** What the last self-check found, kept for the diagnostic report. */
    var lastCheck: String
        get() = prefs.getString("last-check", "").orEmpty()
        set(v) = prefs.edit().putString("last-check", v).apply()

    fun tried(kind: DeviceKind): Boolean = prefs.getBoolean("tried-$kind", false)

    fun setTried(kind: DeviceKind) = prefs.edit().putBoolean("tried-$kind", true).apply()

    /** Cable or Bluetooth for keyboard and the like, as picked on the start screen. */
    var prefer: Way
        get() = if (prefs.getString("prefer-way", "") == Way.BLUETOOTH.name) Way.BLUETOOTH else Way.USB
        set(v) = prefs.edit().putString("prefer-way", v.name).apply()

    /** Whether this phone could be a Bluetooth keyboard when it was last tried; null if it never was. */
    var air: Boolean?
        get() = if (prefs.contains("air")) prefs.getBoolean("air", false) else null
        set(v) = prefs.edit().apply { if (v == null) remove("air") else putBoolean("air", v) }.apply()

    /** How the second screen fills the phone's. */
    var screenFit: ScreenFit
        get() = ScreenFit.values().firstOrNull { it.name == prefs.getString("screen-fit", "") } ?: ScreenFit.WHOLE
        set(v) = prefs.edit().putString("screen-fit", v.name).apply()

    /** Whether the phone stands upright as a second screen. */
    var screenUpright: Boolean
        get() = prefs.getBoolean("screen-upright", false)
        set(v) = prefs.edit().putBoolean("screen-upright", v).apply()

    /** By how much the computer's picture is turned then: 90, 270 or not at all. */
    var screenTurn: Int
        get() = prefs.getInt("screen-turn", 90).takeIf { it == 270 || it == 0 } ?: 90
        set(v) = prefs.edit().putInt("screen-turn", v).apply()

    /** Whether fingers on the computer's picture go to the computer. */
    var screenTouch: Boolean
        get() = prefs.getBoolean("screen-touch", false)
        set(v) = prefs.edit().putBoolean("screen-touch", v).apply()

    /** Whether the user has read what to change on the computer for that. */
    var toldUpright: Boolean
        get() = prefs.getBoolean("told-upright", false)
        set(v) = prefs.edit().putBoolean("told-upright", v).apply()

    /** How the devices in [last] were connected. */
    var way: Way
        get() = Way.values().firstOrNull { it.name == prefs.getString("last-way", "") } ?: Way.USB
        set(v) = prefs.edit().putString("last-way", v.name).apply()

    /** The address of the Bluetooth device that was at the other end last. It never goes into the report. */
    var host: String
        get() = prefs.getString("last-host", "").orEmpty()
        set(v) = prefs.edit().putString("last-host", v).apply()

    fun feedback(kind: DeviceKind, way: Way = Way.USB): String = prefs.getString(feedbackKey(kind, way), "").orEmpty()

    fun setFeedback(kind: DeviceKind, value: String, way: Way) = prefs.edit().putString(feedbackKey(kind, way), value).apply()

    private fun feedbackKey(kind: DeviceKind, way: Way) = when (way) {
        Way.BLUETOOTH -> "feedback-bluetooth-$kind"
        Way.NFC -> "feedback-nfc-$kind"
        else -> "feedback-$kind"
    }

    private fun word(key: String, usual: String = "") = object : kotlin.properties.ReadWriteProperty<Any?, String> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getString(key, usual) ?: usual
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: String) =
            prefs.edit().putString(key, value).apply()
    }

    private fun flag(key: String, usual: Boolean = false) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getBoolean(key, usual)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            prefs.edit().putBoolean(key, value).apply()
    }

    companion object {
        private const val NEW_TIMES = 3
        const val GOOD = "good"
        const val BAD = "bad"
    }
}
