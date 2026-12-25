// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import app.plugas.R

/** Where a camera's picture stands. Asks for the camera first, and says so when it can't be had. */
class CameraStage(private val host: MainActivity, private val kit: Kit, private val why: () -> String, private val make: (fail: () -> Unit) -> Lens) {
    var lens: Lens? = null
        private set

    /** Set when opening failed, so that it isn't tried again and again by itself. */
    private var failed = false
    val view = FrameLayout(host).apply {
        background = kit.shape(kit.color.card, 36)
        clipToOutline = true
    }

    fun refresh() {
        if (lens != null || failed) return
        view.removeAllViews()
        if (host.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) open() else askPermission()
    }

    private fun open() {
        val fresh = make { fail() }
        lens = fresh
        view.addView(fresh.view)
    }

    /** Puts a round button into a corner of the picture. */
    fun corner(icon: Int, label: String, gravity: Int, onTap: () -> Unit): View {
        val b = kit.iconButton(icon, label, 0xFF111318.toInt(), fill = -1, onClick = onTap)
        view.addView(b, FrameLayout.LayoutParams(kit.dp(48), kit.dp(48), gravity).apply { kit.dp(14).let { setMargins(it, it, it, it) } })
        return b
    }

    private fun askPermission() = card(why(), Texts.CAMERA_ALLOW) {
        // After a second no Android stops asking, and then only its settings help.
        if (host.store.askedCamera && !host.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            host.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", host.packageName, null)))
        } else {
            host.store.askedCamera = true
            host.requestPermissions(arrayOf(Manifest.permission.CAMERA), 2)
        }
    }

    private fun fail() {
        close()
        failed = true
        card(Texts.CAMERA_FAILED, Texts.CAMERA_RETRY) {
            failed = false
            refresh()
        }
    }

    private fun card(body: String, label: String, onTap: () -> Unit) = with(kit) {
        view.removeAllViews()
        view.addView(
            column(text(body, 16f).apply { gravity = Gravity.CENTER }, button(label, Kit.Look.MAIN, onClick = onTap), gap = 16).pad(28, 20),
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
    }

    /** Lets go of the camera. [refresh] opens it again. */
    fun close() {
        lens?.close()
        lens = null
        view.removeAllViews()
        failed = false
    }
}
