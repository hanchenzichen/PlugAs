// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import kotlin.math.abs

/**
 * Shows a camera of the phone and hands its pictures on. Pictures stay in memory and are gone with the
 * next one. Everything about the camera happens on its own thread, [onPicture] too. [onFailure] is called
 * on the main thread.
 *
 * The camera delivers the size closest to [target] in shape and dots. With [whole] all of the picture is
 * shown, and without it as much as fills the view.
 */
@SuppressLint("MissingPermission")
class Lens(
    private val host: MainActivity, front: Boolean, target: Size, private val whole: Boolean,
    private val onPicture: (Image) -> Unit, private val onFailure: () -> Unit,
) : TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("camera").apply { start() }
    private val worker = Handler(thread.looper)
    private val manager = checkNotNull(host.getSystemService(CameraManager::class.java))
    private var id: String? = null
    private var size = Size(1280, 720)
    private var sensor: Rect? = null
    private var rates: android.util.Range<Int>? = null
    private val front: Boolean

    /** By how many degrees the camera's pictures have to be turned clockwise to stand upright in a phone that does. */
    private var mounted = 90

    /** How far this camera can zoom in; 1 if it can't. */
    var maxZoom = 1f
        private set
    var hasLight = false
        private set
    val view = TextureView(host)

    // On the camera's thread
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var request: CaptureRequest.Builder? = null
    private var reader: ImageReader? = null
    private var preview: Surface? = null

    /** Between asking for the camera and hearing from it. The thread has to live that long. */
    private var opening = false

    @Volatile private var closed = false

    var light = false
        set(on) {
            field = on
            worker.post { repeat() }
        }

    /** From 1 to [maxZoom]. */
    var zoom = 1f
        set(value) {
            field = value.coerceIn(1f, maxZoom)
            worker.post { repeat() }
        }

    init {
        var found: CameraCharacteristics? = null
        try {
            for (c in manager.cameraIdList) {
                val facts = manager.getCameraCharacteristics(c)
                val side = facts.get(CameraCharacteristics.LENS_FACING)
                val sizes = facts.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888)
                if (sizes.isNullOrEmpty() || side == CameraCharacteristics.LENS_FACING_EXTERNAL) continue
                // The first one on the wanted side is the main one. A phone may have only the other side.
                val right = side == if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
                if (found != null && !right) continue
                found = facts
                id = c
                size = best(sizes.toList(), target)
                if (right) break
            }
        } catch (e: CameraAccessException) {
            id = null
        }
        this.front = found?.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        hasLight = found?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        mounted = found?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        sensor = found?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        if (sensor != null) maxZoom = (found?.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f).coerceIn(1f, 10f)
        // 30 pictures a second, and fewer when it is dark rather than a black picture.
        rates = found?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.filter { it.upper == 30 }?.minByOrNull { abs(it.lower - 15) }
        view.surfaceTextureListener = this
        if (id == null) main.post { if (!closed) onFailure() }
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        fit(width, height)
        texture.setDefaultBufferSize(size.width, size.height)
        worker.post { open(texture) }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = fit(width, height)

    /** With every picture, because nothing else tells that the phone was turned from one side right over to the other. */
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        if (held() != fitted) fit(view.width, view.height)
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        close()
        return true
    }

    /** How the phone is held: one of the ROTATION numbers of [Surface]. */
    @Suppress("DEPRECATION")
    private fun held() = checkNotNull(host.getSystemService(WindowManager::class.java)).defaultDisplay.rotation

    /** By how many degrees a picture has to be turned clockwise to stand upright the way the phone is held now. */
    @Volatile var turn = 0
        private set
    private var fitted = -1

    /** Shows the picture without stretching it, whichever way the phone is held. */
    private fun fit(width: Int, height: Int) {
        if (width == 0 || height == 0) return
        val turned = held()
        fitted = turned
        turn = (if (front) mounted + turned * 90 else mounted - turned * 90 + 360) % 360
        val w = width.toFloat()
        val h = height.toFloat()
        // The view gets the picture as it stands when the phone is held the usual way, stretched to its own shape.
        val aside = mounted % 180 != 0
        val across = (if (aside) size.height else size.width).toFloat()
        val down = (if (aside) size.width else size.height).toFloat()
        val byWidth = w / if (turned % 2 == 0) across else down
        val byHeight = h / if (turned % 2 == 0) down else across
        val scale = if (whole) minOf(byWidth, byHeight) else maxOf(byWidth, byHeight)
        val matrix = Matrix()
        matrix.setScale(across * scale / w, down * scale / h, w / 2, h / 2)
        matrix.postRotate(-90f * turned, w / 2, h / 2)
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
            set(CaptureRequest.CONTROL_AF_MODE, if (whole) CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO else CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            rates?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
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
        sensor?.let {
            val w = (it.width() / zoom).toInt()
            val h = (it.height() / zoom).toInt()
            val left = (it.width() - w) / 2
            val top = (it.height() - h) / 2
            wanted.set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + w, top + h))
        }
        guarded { open.setRepeatingRequest(wanted.build(), null, worker) }
    }

    private fun look(source: ImageReader) {
        if (closed) return
        try {
            source.acquireLatestImage()?.use(onPicture)
        } catch (_: IllegalStateException) {
            // The camera was closed while its last picture was looked at.
        }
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

    private companion object {
        /** The shape counts most: a picture of another shape would lose its edges. Too many dots only cost time. */
        fun best(sizes: List<Size>, target: Size): Size {
            val fitting = sizes.filter { it.width <= 1920 && it.height <= 1080 }.ifEmpty { sizes }
            val shape = target.width.toFloat() / target.height
            return fitting.sortedBy { abs(it.width * it.height - target.width * target.height) }.minByOrNull { (abs(it.width.toFloat() / it.height - shape) * 20).toInt() } ?: target
        }
    }
}
