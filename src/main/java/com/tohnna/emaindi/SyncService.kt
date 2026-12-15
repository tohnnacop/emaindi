package com.tohnna.emaindi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Keeps the app alive for a little while after a push woke it, so that messages, photos, documents and
 * voice notes are really received while the app is closed, not only announced by a notification.
 *
 * A push from the server wakes the app for only a few seconds. A file moves directly from the other phone
 * and can take longer, so for that time this runs as a "foreground service" (Android shows a small quiet
 * notification while it works). It stops by itself when nothing has been moving for a few seconds, when
 * the app is opened, or after at most [MAX_MS].
 */
class SyncService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var firstStart = 0L
    private var quietSince = 0L

    private val check = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (FileTransfers.progress.value.isNotEmpty()) quietSince = now      // a file is moving
            val running = now - firstStart
            val quiet = now - quietSince
            if (ChatClient.isAppVisible() || running > MAX_MS || (running > MIN_MS && quiet > QUIET_MS)) {
                stopSelf()
                return
            }
            handler.postDelayed(this, CHECK_MS)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val now = SystemClock.elapsedRealtime()
        val first = firstStart == 0L
        if (first) firstStart = now
        quietSince = now                      // a new push: wait for it, too
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (first) handler.postDelayed(check, CHECK_MS)
        return START_NOT_STICKY
    }

    private fun goForeground(): Boolean {
        return try {
            val manager = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Receiving messages", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Shown for a moment while messages and files arrive in the background"
                        setShowBadge(false)
                    }
                )
            }
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("emaindi")
                .setContentText("Receiving messages and files…")
                .setOngoing(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            true
        } catch (e: Exception) {
            Log.w(TAG, "could not run in the foreground", e)
            false
        }
    }

    /** Android 15 stops a data-sync service after 6 hours a day: stop at once when told to. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "SyncService"
        private const val CHANNEL = "sync"
        private const val NOTIFICATION_ID = 7
        private const val CHECK_MS = 2_000L
        private const val MIN_MS = 25_000L          // always give the connection and the first file this long
        private const val QUIET_MS = 10_000L        // then stop after this long with nothing moving
        private const val MAX_MS = 10 * 60_000L     // never longer than this

        /** Call from the push handler (allowed there even when the app is closed). */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context.applicationContext, Intent(context.applicationContext, SyncService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "could not start", e)
            }
        }
    }
}
