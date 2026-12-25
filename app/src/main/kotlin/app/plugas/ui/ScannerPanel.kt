// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.AudioManager
import android.media.ImageReader
import android.media.ToneGenerator
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.R
import app.plugas.core.DeviceKind
import app.plugas.core.KeyboardReport
import app.plugas.core.scan.CodeReader
import app.plugas.core.scan.Scanned
import kotlin.math.abs

/** The camera reads codes, and the computer gets them as if from a scanner at a till. */
class ScannerPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val stage = FrameLayout(host)
    private val results = kit.column(gap = 0)
    private var camera: CodeCamera? = null

    /** Set when opening failed, so that it isn't tried again and again by itself. */
    private var failed = false
    private var last = ""
    private var lastSeen = 0L
    private val enter = kit.switch(Texts.SCAN_ENTER, host.store.scanEnter).apply {
        setOnCheckedChangeListener { _, on -> host.store.scanEnter = on }
    }
    private val list = ScrollView(host).apply { addView(results) }
    override val view = LinearLayout(host)

    init {
        stage.background = kit.shape(kit.color.card, 36)
        stage.clipToOutline = true
        with(kit) { view.pad(Kit.EDGE, 8) }
        hint(Texts.SCAN_HINT)
        onResize()
    }

    override fun onResize() = with(kit) {
        val now = host.resources.configuration
        val wide = now.screenWidthDp > now.screenHeightDp
        val high = ViewGroup.LayoutParams.MATCH_PARENT
        view.removeAllViews()
        for (v in listOf<View>(enter, list)) (v.parent as? ViewGroup)?.removeView(v)
        val side = if (wide) column(enter, list.at(fill()), gap = 6)
        else column(enter, list.at(matchWide().apply { height = dp(if (now.screenHeightDp < 640) 64 else 108) }), gap = 6)
        view.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        view.addView(stage, if (wide) weighted(high, 1.4f) else fill())
        view.addView(side, if (wide) weighted(high).apply { marginStart = dp(18) } else matchWide().apply { topMargin = dp(8) })
    }

    override fun refresh() {
        if (camera != null || failed) return
        stage.removeAllViews()
        if (host.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) open() else askPermission()
    }

    private fun open() {
        val fresh = CodeCamera(host, onCode = { found(it) }, onFailure = { fail() })
        camera = fresh
        stage.addView(fresh.view)
        if (fresh.hasLight) {
            val light = kit.iconButton(R.drawable.ic_flashlight_on, Texts.LIGHT, 0xFF111318.toInt(), fill = -1) { fresh.light = !fresh.light }
            stage.addView(light, FrameLayout.LayoutParams(kit.dp(48), kit.dp(48), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, kit.dp(14), kit.dp(14)) })
        }
    }

    private fun askPermission() = card(Texts.CAMERA_BODY, Texts.CAMERA_ALLOW) {
        // After a second no Android stops asking, and then only its settings help.
        if (host.store.askedCamera && !host.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            host.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", host.packageName, null)))
        } else {
            host.store.askedCamera = true
            host.requestPermissions(arrayOf(Manifest.permission.CAMERA), 2)
        }
    }

    private fun fail() {
        stop()
        failed = true
        card(Texts.CAMERA_FAILED, Texts.CAMERA_RETRY) {
            failed = false
            refresh()
        }
    }

    private fun card(body: String, label: String, onTap: () -> Unit) = with(kit) {
        stage.removeAllViews()
        stage.addView(
            column(text(body, 16f).apply { gravity = Gravity.CENTER }, button(label, Kit.Look.MAIN, onClick = onTap), gap = 16).pad(28, 20),
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
    }

    private fun found(code: Scanned) {
        val now = SystemClock.elapsedRealtime()
        // The same code stays in view for a while, and has to leave it before it counts again.
        val again = code.text == last && now - lastSeen < AGAIN_MS
        last = code.text
        lastSeen = now
        if (again || camera == null) return
        // A code may hold keys as well as letters, such as Enter in the middle of a command. Nobody
        // expects a code to press those, so only what can be seen is typed.
        val text = code.text.filter { !it.isISOControl() }
        val typed = host.store.layout.layout.type(if (host.store.scanEnter) text + "\n" else text, host.store.target)
        val tooLong = typed.strokes.size > Typist.LIMIT
        if (!tooLong) KeyboardReport.sequence(typed.strokes).forEach { Engine.send(DeviceKind.SCANNER, it) }
        stage.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        beep()
        with(kit) {
            if (results.childCount > 0 && results.getChildAt(0).tag == HINT) results.removeAllViews()
            val lines = column(text(text.take(300), 15f, bold = true))
            if (tooLong) lines.addView(text(Texts.SCAN_TOO_LONG, 13f, color.danger))
            else if (typed.skipped.isNotEmpty()) lines.addView(text(Texts.scanSkipped(typed.skipped.take(40)), 13f, color.danger))
            results.addView(lines.pad(4, 5), 0)
            while (results.childCount > KEEP) results.removeViewAt(KEEP)
        }
    }

    private fun hint(value: String) = results.addView(kit.text(value, 14f, kit.color.faint).apply { tag = HINT; with(kit) { pad(4, 5) } })

    private fun beep() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 60)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
            Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, 200)
        } catch (_: RuntimeException) {
            // Without sound the phone still shakes.
        }
    }

    private fun stop() {
        camera?.close()
        camera = null
        stage.removeAllViews()
    }

    override fun release() {
        stop()
        failed = false
        Engine.send(DeviceKind.SCANNER, KeyboardReport.RELEASE)
    }

    private companion object {
        const val AGAIN_MS = 1500L
        const val KEEP = 20
        const val HINT = "hint"
    }
}

/**
 * Shows the back camera and looks for codes in its pictures. Pictures stay in memory and are gone with
 * the next one. Everything about the camera happens on its own thread, [onCode] and [onFailure] are
 * called on the main thread.
 */
@SuppressLint("MissingPermission")
private class CodeCamera(
    private val host: MainActivity, private val onCode: (Scanned) -> Unit, private val onFailure: () -> Unit,
) : TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("camera").apply { start() }
    private val worker = Handler(thread.looper)
    private val manager = checkNotNull(host.getSystemService(CameraManager::class.java))
    private var id: String? = null
    private var size = Size(1280, 720)
    var hasLight = false
        private set
    val view = TextureView(host)

    // On the camera's thread
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var request: CaptureRequest.Builder? = null
    private var reader: ImageReader? = null
    private var preview: Surface? = null
    private var pixels = ByteArray(0)

    /** Between asking for the camera and hearing from it. The thread has to live that long. */
    private var opening = false

    @Volatile private var closed = false

    var light = false
        set(on) {
            field = on
            worker.post { repeat() }
        }

    init {
        try {
            for (c in manager.cameraIdList) {
                val facts = manager.getCameraCharacteristics(c)
                if (facts.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
                val sizes = facts.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888) ?: continue
                id = c
                hasLight = facts.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                // Enough dots for a parcel label, few enough to read several pictures a second.
                size = sizes.filter { it.width <= 1920 && it.height <= 1080 }.minByOrNull { abs(it.width * it.height - 1280 * 720) } ?: size
                break
            }
        } catch (e: CameraAccessException) {
            id = null
        }
        view.surfaceTextureListener = this
        if (id == null) main.post { if (!closed) onFailure() }
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        fit(width, height)
        texture.setDefaultBufferSize(size.width, size.height)
        worker.post { open(texture) }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = fit(width, height)
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        close()
        return true
    }

    /** Fills the view without stretching the picture, whichever way the phone is held. */
    private fun fit(width: Int, height: Int) {
        if (width == 0 || height == 0) return
        @Suppress("DEPRECATION")
        val turned = checkNotNull(host.getSystemService(WindowManager::class.java)).defaultDisplay.rotation
        val w = width.toFloat()
        val h = height.toFloat()
        val matrix = Matrix()
        if (turned == Surface.ROTATION_90 || turned == Surface.ROTATION_270) {
            val whole = RectF(0f, 0f, w, h)
            val picture = RectF(0f, 0f, size.height.toFloat(), size.width.toFloat())
            picture.offset(whole.centerX() - picture.centerX(), whole.centerY() - picture.centerY())
            matrix.setRectToRect(whole, picture, Matrix.ScaleToFit.FILL)
            val scale = maxOf(h / size.height, w / size.width)
            matrix.postScale(scale, scale, whole.centerX(), whole.centerY())
            matrix.postRotate(90f * (turned - 2), whole.centerX(), whole.centerY())
        } else {
            // Upright, the camera's long side runs down the screen.
            val scale = maxOf(w / size.height, h / size.width)
            matrix.setScale(size.height * scale / w, size.width * scale / h, w / 2, h / 2)
            if (turned == Surface.ROTATION_180) matrix.postRotate(180f, w / 2, h / 2)
        }
        view.setTransform(matrix)
    }

    private fun open(texture: SurfaceTexture) {
        val camera = id ?: return
        if (closed) return
        opening = true
        try {
            manager.openCamera(camera, object : CameraDevice.StateCallback() {
                override fun onOpened(opened: CameraDevice) {
                    opening = false
                    device = opened
                    if (closed) return end()
                    guarded { start(opened, texture) }
                }
                override fun onDisconnected(gone: CameraDevice) = lost(gone)
                override fun onError(gone: CameraDevice, code: Int) = lost(gone)
            }, worker)
        } catch (e: Exception) {
            // No permission any more, in use elsewhere, or turned off for all apps.
            opening = false
            failed()
        }
    }

    private fun lost(gone: CameraDevice) {
        opening = false
        gone.close()
        device = null
        if (closed) end() else failed()
    }

    private fun failed() {
        main.post { if (!closed) onFailure() }
    }

    private inline fun guarded(block: () -> Unit) = try {
        block()
    } catch (e: Exception) {
        failed()
    }

    @Suppress("DEPRECATION")
    private fun start(camera: CameraDevice, texture: SurfaceTexture) {
        val shown = Surface(texture).also { preview = it }
        val pictures = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2).also { reader = it }
        pictures.setOnImageAvailableListener({ look(it) }, worker)
        request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(shown)
            addTarget(pictures.surface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        }
        camera.createCaptureSession(listOf(shown, pictures.surface), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(ready: CameraCaptureSession) {
                if (closed) return
                session = ready
                repeat()
            }
            override fun onConfigureFailed(broken: CameraCaptureSession) = failed()
        }, worker)
    }

    private fun repeat() {
        val wanted = request ?: return
        val open = session ?: return
        wanted.set(CaptureRequest.FLASH_MODE, if (light) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
        guarded { open.setRepeatingRequest(wanted.build(), null, worker) }
    }

    private fun look(source: ImageReader) {
        if (closed) return
        val code = try {
            val image = source.acquireLatestImage() ?: return
            image.use {
                val grey = it.planes[0]
                val bytes = grey.buffer
                if (pixels.size != bytes.remaining()) pixels = ByteArray(bytes.remaining())
                bytes.get(pixels)
                CodeReader.read(pixels, it.width, it.height, grey.rowStride)
            }
        } catch (e: IllegalStateException) {
            return
        } ?: return
        main.post { if (!closed) onCode(code) }
    }

    /** May be called more than once and from any thread. */
    fun close() {
        if (closed) return
        closed = true
        worker.post { if (!opening) end() }
    }

    private fun end() {
        runCatching { session?.close() }
        runCatching { device?.close() }
        runCatching { reader?.close() }
        runCatching { preview?.release() }
        thread.quitSafely()
    }
}
