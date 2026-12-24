// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.window.OnBackInvokedDispatcher
import android.widget.CheckBox
import android.widget.FrameLayout
import app.plugas.Engine
import app.plugas.Phase
import app.plugas.Root
import app.plugas.core.CheckReport
import app.plugas.core.CheckResult
import app.plugas.core.CheckStep
import app.plugas.core.Compatibility
import app.plugas.core.DeviceKind
import app.plugas.core.PlugRequest
import app.plugas.core.ScanReport
import app.plugas.core.Support

/** One screen of the app. [refresh] is called whenever something in [Engine] changed. */
abstract class Screen(val host: MainActivity) {
    val kit: Kit get() = host.kit
    abstract val view: View
    abstract fun refresh()
    open fun onLeave() {}
}

class MainActivity : Activity() {
    lateinit var kit: Kit
        private set
    lateinit var store: Store
        private set
    private lateinit var frame: FrameLayout
    private var screen: Screen? = null
    private val observer: () -> Unit = { onEngineChanged() }
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = Kit(this)
        store = Store(getSharedPreferences("plugas", Context.MODE_PRIVATE))
        frame = FrameLayout(this).apply { setBackgroundColor(kit.color.background) }
        setContentView(frame)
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
        open(
            AlertDialog.Builder(this).setTitle(Texts.EJECT_TITLE).setMessage(Texts.EJECT_BODY)
                .setNegativeButton(Texts.CANCEL, null)
                .setPositiveButton(Texts.EJECT_DONE) { _, _ -> Engine.unplug() }
        )
    }

    override fun onStart() {
        super.onStart()
        Engine.observe(observer)
        onEngineChanged()
    }

    override fun onStop() {
        Engine.stopObserving(observer)
        // A key or button must not stay pressed on the computer while the app is out of sight.
        screen?.onLeave()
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

    private fun goBack() {
        when (screen) {
            is HomeScreen -> if ((screen as HomeScreen).leaveCombo()) return else moveTaskToBack(true)
            // Going back must not pull the plug by accident; the app just steps aside.
            is ControlScreen -> moveTaskToBack(true)
            else -> show(HomeScreen(this))
        }
    }

    fun show(next: Screen) {
        screen?.onLeave()
        currentFocus?.let {
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0)
        }
        screen = next
        frame.removeAllViews()
        frame.addView(next.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        next.refresh()
    }

    private fun onEngineChanged() {
        if (Engine.root == Root.GRANTED) store.wasGranted = true
        when {
            Engine.phase == Phase.PLUGGED && screen !is ControlScreen && screen !is DiagnosticsScreen -> show(ControlScreen(this))
            Engine.phase == Phase.IDLE && screen is ControlScreen -> show(HomeScreen(this))
            else -> screen?.refresh()
        }
        if (dialog?.isShowing == true) return
        val error = Engine.error
        val used = Engine.justUsed
        val checked = Engine.checked
        if (error != null) {
            Engine.clearError()
            message(Texts.APP, Texts.error(error.code) + "\n\n" + error.detail.take(300))
        } else if (checked != null) {
            Engine.checked = null
            store.lastCheck = checked.text()
            screen?.refresh()
            message(Texts.CHECK_TITLE, describe(checked))
        } else if (used.isNotEmpty() && Engine.phase == Phase.IDLE) {
            Engine.justUsed = emptySet()
            askFeedback(used)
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

    fun check() {
        val kind = Engine.report?.let { checkable(it) }
        if (kind == null) message(Texts.CHECK_TITLE, Texts.CHECK_NONE) else Engine.check(kind)
    }

    /** From now on these devices start without a trial. */
    fun keep() {
        Engine.current?.kinds?.forEach { store.setTried(it) }
        Engine.keep()
    }

    /** The one place that starts plugging in, so that the warning can't be skipped by accident. */
    fun plug(request: PlugRequest) {
        if (!store.warned) {
            val again = CheckBox(this).apply { text = Texts.WARN_AGAIN }
            val holder = FrameLayout(this).apply {
                setPadding(kit.dp(20), kit.dp(8), kit.dp(20), 0)
                addView(again)
            }
            open(
                AlertDialog.Builder(this).setTitle(Texts.WARN_TITLE).setMessage(Texts.WARN_BODY).setView(holder)
                    .setNegativeButton(Texts.CANCEL, null)
                    .setPositiveButton(Texts.PLUG) { _, _ ->
                        store.warned = again.isChecked
                        reallyPlug(request)
                    }
            )
        } else {
            reallyPlug(request)
        }
    }

    private fun reallyPlug(request: PlugRequest) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !store.askedNotify
        ) {
            store.askedNotify = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        // Pulling a drive while the computer writes to it would do harm, so that one gets no trial.
        val trial = request.image?.writable != true && request.kinds.any { !store.tried(it) }
        Engine.plug(if (trial) request.copy(trialSeconds = TRIAL_SECONDS) else request)
    }

    private fun askFeedback(kinds: Set<DeviceKind>) {
        val names = kinds.sorted().joinToString("、") { Texts.name(it) }
        val why = if (Engine.trialOver) Texts.TRIAL_OVER + "\n\n" else ""
        Engine.trialOver = false
        open(
            AlertDialog.Builder(this).setTitle(Texts.FEEDBACK_TITLE).setMessage("$why$names\n\n${Texts.FEEDBACK_BODY}")
                .setPositiveButton(Texts.FEEDBACK_GOOD) { _, _ -> mark(kinds, Store.GOOD) }
                .setNegativeButton(Texts.FEEDBACK_BAD) { _, _ -> mark(kinds, Store.BAD) }
                .setNeutralButton(Texts.FEEDBACK_SKIP, null)
        )
    }

    private fun mark(kinds: Set<DeviceKind>, value: String) {
        for (k in kinds) store.setFeedback(k, value)
        if (value == Store.GOOD) for (k in kinds) store.setTried(k)
        screen?.refresh()
    }

    fun message(title: String, body: String) = open(
        AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton(Texts.CLOSE, null)
    )

    fun open(builder: AlertDialog.Builder) {
        dialog?.dismiss()
        if (!isFinishing) dialog = builder.setOnDismissListener { frame.post { if (!isDestroyed) onEngineChanged() } }.show()
    }

    @Suppress("DEPRECATION")
    private fun drawBehindBars() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            drawBehindBars30()
            return
        }
        frame.fitsSystemWindows = true
        if (!kit.color.isNight) {
            frame.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    @SinceApi(30)
    @Suppress("DEPRECATION")
    private fun drawBehindBars30() {
        window.setDecorFitsSystemWindows(false)
        if (!kit.color.isNight) {
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(light, light)
        }
        frame.setOnApplyWindowInsetsListener { v, insets -> keepClear(v, insets) }
    }

    /** Keeps the content clear of the bars, the camera cut-out and the on-screen keyboard. */
    @SinceApi(30)
    private fun keepClear(v: View, insets: WindowInsets): WindowInsets {
        val b = insets.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
        )
        v.setPadding(b.left, b.top, b.right, b.bottom)
        return WindowInsets.CONSUMED
    }

    companion object {
        const val ACTION_UNPLUG = "app.plugas.UNPLUG"
        const val TRIAL_SECONDS = 30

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

    var pointerSpeed: Int
        get() = prefs.getInt("pointer-speed", 50)
        set(v) = prefs.edit().putInt("pointer-speed", v).apply()

    /** What the last self-check found, kept for the diagnostic report. */
    var lastCheck: String
        get() = prefs.getString("last-check", "").orEmpty()
        set(v) = prefs.edit().putString("last-check", v).apply()

    fun tried(kind: DeviceKind): Boolean = prefs.getBoolean("tried-$kind", false)

    fun setTried(kind: DeviceKind) = prefs.edit().putBoolean("tried-$kind", true).apply()

    fun feedback(kind: DeviceKind): String = prefs.getString("feedback-$kind", "").orEmpty()

    fun setFeedback(kind: DeviceKind, value: String) = prefs.edit().putString("feedback-$kind", value).apply()

    private fun flag(key: String) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getBoolean(key, false)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            prefs.edit().putBoolean(key, value).apply()
    }

    companion object {
        const val GOOD = "good"
        const val BAD = "bad"
    }
}
