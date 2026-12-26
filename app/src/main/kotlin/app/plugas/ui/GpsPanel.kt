// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.altitude.AltitudeConverter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import app.plugas.Engine
import app.plugas.R
import app.plugas.core.DeviceKind
import app.plugas.core.Fix
import app.plugas.core.Nmea
import java.util.Locale

/**
 * Tells the computer once a second where the phone is. It asks the phone's own receiver and no network,
 * only while this page is on the screen, and what it learns goes through the cable and nowhere else.
 */
class GpsPanel(host: MainActivity, kit: Kit) : Panel(host, kit) {
    private val manager = host.getSystemService(LocationManager::class.java)
    private val sign = kit.icon(R.drawable.ic_satellite, kit.color.text, 56)
    private val title = kit.text("", 26f, bold = true).apply {
        gravity = Gravity.CENTER
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val detail = kit.text("", 15f, kit.color.faint).apply { gravity = Gravity.CENTER }
    private val action = LinearLayout(host).apply { gravity = Gravity.CENTER }
    private var shown = ""
    override val view: View = with(kit) {
        ScrollView(host).apply {
            isFillViewport = true
            addView(column(
                column(sign, title, detail, action, gap = 14).pad(22, 28).apply {
                    gravity = Gravity.CENTER
                    background = shape(color.card)
                }.at(fill()),
                text(Texts.GPS_NOTE, 13f, color.faint).pad(4, 0),
                gap = 10,
            ).pad(Kit.EDGE, 8))
        }
    }

    private enum class State { ASK, ROUGH, OFF, NONE, SEARCHING, FOUND }

    private val main = Handler(Looper.getMainLooper())
    private var worker: HandlerThread? = null
    @Volatile private var fix: Fix? = null
    @Volatile private var since = 0L
    private var satellites = 0

    private val places = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            fix = read(l)
            since = SystemClock.elapsedRealtime()
        }

        // Android before 11 calls these without asking whether they are there.
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
        @Deprecated("Android 9 still calls it")
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private val sky = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: GnssStatus) {
            satellites = (0 until s.satelliteCount).count { s.usedInFix(it) }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (worker == null) return
            Engine.send(DeviceKind.GPS, Nmea.of(current(), System.currentTimeMillis()))
            show()
            main.postDelayed(this, 1000)
        }
    }

    /** What is older than that is not where the phone is now. */
    private fun current() = fix?.takeIf { SystemClock.elapsedRealtime() - since < OLD_MS }

    private fun allowed(what: String) = host.checkSelfPermission(what) == PackageManager.PERMISSION_GRANTED

    private fun state() = when {
        manager == null || LocationManager.GPS_PROVIDER !in manager.allProviders -> State.NONE
        !allowed(Manifest.permission.ACCESS_FINE_LOCATION) -> if (allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) State.ROUGH else State.ASK
        !manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> State.OFF
        current() == null -> State.SEARCHING
        else -> State.FOUND
    }

    override fun refresh() {
        if (state() >= State.SEARCHING) start() else stop()
        show()
    }

    @SuppressLint("MissingPermission")
    private fun start() {
        if (worker != null || manager == null) return
        val t = HandlerThread("place").apply { start() }
        worker = t
        try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0f, places, t.looper)
            manager.registerGnssStatusCallback(sky, main)
        } catch (e: SecurityException) {
            return stop()
        }
        main.post(tick)
    }

    private fun stop() {
        val t = worker ?: return
        worker = null
        main.removeCallbacks(tick)
        manager?.removeUpdates(places)
        manager?.unregisterGnssStatusCallback(sky)
        t.quit()
        fix = null
        satellites = 0
        // So that the computer doesn't go on believing in the last place.
        Engine.send(DeviceKind.GPS, Nmea.of(null, System.currentTimeMillis()))
    }

    private val heights: Any? by lazy { if (Build.VERSION.SDK_INT >= 34) converter() else null }

    @SinceApi(34)
    private fun converter(): Any = AltitudeConverter()

    /** Receivers tell the height above the sea, and Android knows it only from version 14 on. Better none than one that is 40 metres off. */
    private fun read(l: Location): Fix {
        val sea = if (Build.VERSION.SDK_INT >= 34 && l.hasAltitude()) aboveSea(l) else null
        return Fix(
            l.latitude, l.longitude, l.time, sea, if (sea != null) l.altitude - sea else null,
            if (l.hasSpeed()) l.speed.toDouble() else null, if (l.hasBearing()) l.bearing.toDouble() else null,
            if (l.hasAccuracy()) l.accuracy.toDouble() else null, satellites,
        )
    }

    @SinceApi(34)
    private fun aboveSea(l: Location): Double? = try {
        if (!l.hasMslAltitude()) (heights as AltitudeConverter).addMslAltitudeToLocation(host, l)
        if (l.hasMslAltitude()) l.mslAltitudeMeters else null
    } catch (_: Exception) {
        null
    }

    private fun show() {
        val s = state()
        val f = if (s == State.FOUND) current() else null
        title.text = when (s) {
            State.ASK -> Texts.GPS_ASK
            State.ROUGH -> Texts.GPS_ROUGH
            State.OFF -> Texts.GPS_OFF
            State.NONE -> Texts.GPS_NONE
            State.SEARCHING -> Texts.GPS_SEARCHING
            State.FOUND -> f?.let { String.format(Locale.ROOT, "%.5f, %.5f", it.latitude, it.longitude) } ?: Texts.GPS_SEARCHING
        }
        detail.text = when (s) {
            State.ASK -> Texts.GPS_ASK_BODY
            State.ROUGH -> Texts.GPS_ROUGH_BODY
            State.SEARCHING -> Texts.gpsSearching(satellites)
            State.FOUND -> f?.let { Texts.gpsFound(it.accuracy?.toInt(), it.satellites) }.orEmpty()
            else -> ""
        }
        detail.visibility = if (detail.text.isEmpty()) View.GONE else View.VISIBLE
        if (shown == s.name) return
        shown = s.name
        action.removeAllViews()
        val (label, go) = when (s) {
            State.ASK, State.ROUGH -> Texts.GPS_ALLOW to ::ask
            State.OFF -> Texts.OPEN_SETTINGS to { host.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            else -> return
        }
        action.addView(kit.button(label, Kit.Look.MAIN) { go() })
    }

    private fun ask() {
        val what = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        // After a second no Android stops asking, and then only its settings help.
        if (host.store.askedPlace && !host.shouldShowRequestPermissionRationale(what[0])) {
            host.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", host.packageName, null)))
        } else {
            host.store.askedPlace = true
            host.requestPermissions(what, 6)
        }
    }

    override fun release() = stop()

    private companion object {
        const val OLD_MS = 5000L
    }
}
