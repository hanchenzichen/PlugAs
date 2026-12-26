// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import app.plugas.ui.MainActivity
import app.plugas.ui.Texts

/**
 * Keeps the app alive while the phone poses as something else, and always offers the way back. If
 * Android ends the app all the same, the root helper notices and restores USB by itself, and Android
 * itself ends Bluetooth.
 */
class PlugService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = this
    }

    override fun onDestroy() {
        running = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = checkNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, Texts.NOTIFICATION_CHANNEL, NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        // Through the app, so that it can remind the user to eject a drive first.
        val unplug = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_UNPLUG), PendingIntent.FLAG_IMMUTABLE,
        )
        val way = Engine.way
        val sign = when (way) {
            Way.USB -> R.drawable.ic_usb
            Way.BLUETOOTH -> R.drawable.ic_bluetooth
            Way.DIRECT -> R.drawable.ic_tv
            Way.NFC -> R.drawable.ic_contactless
        }
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(sign)
            .setContentTitle(Texts.notificationTitle(way))
            .setContentText(if (way == Way.USB) Texts.NOTIFICATION_TEXT else Texts.NOTIFICATION_WIRELESS_TEXT)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, sign), if (way == Way.USB) Texts.UNPLUG else Texts.DISCONNECT, unplug).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ID, notification)
        }
        // Unplugged again before Android got round to starting this.
        if (Engine.phase != Phase.PLUGGED) stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "plugged"
        private const val ID = 1
        private const val ASKING = "asking"
        private const val ASKS = 2
        private var running: PlugService? = null

        /** The computer has a question and the app is out of sight. Null once that is over. */
        fun call(context: Context, ask: KeySafe.Ask?) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (ask == null) return manager.cancel(ASKS)
            manager.createNotificationChannel(NotificationChannel(ASKING, Texts.KEY_CHANNEL, NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            manager.notify(ASKS, Notification.Builder(context, ASKING)
                .setSmallIcon(R.drawable.ic_key).setContentTitle(Texts.keyAsk(ask.why)).setContentText(ask.site)
                .setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build())
        }

        /** Not Context.stopService: Android punishes stopping a service before its notification is up. */
        fun stop() {
            running?.stopSelf()
        }
    }
}
