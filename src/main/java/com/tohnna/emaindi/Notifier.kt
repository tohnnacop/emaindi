package com.tohnna.emaindi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.ContextCompat
import kotlinx.coroutines.runBlocking

/** Shows a message notification (like WhatsApp: the sender's name and the message; tap to open that chat). */
object Notifier {
    const val CHANNEL = "messages"
    const val CALL_CHANNEL = "calls"
    const val EXTRA_PEER = "peer_id"
    const val EXTRA_NAME = "peer_name"

    // set on the intents of the incoming-call notification
    const val EXTRA_CALL = "call"                    // the activity was opened by a call
    const val EXTRA_CALL_ANSWER = "call_answer"      // ... and the person tapped "Answer"
    const val EXTRA_CALL_PEER = "call_peer"
    const val EXTRA_CALL_SID = "call_sid"
    const val ACTION_DECLINE = "com.tohnna.emaindi.CALL_DECLINE"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "New messages from your friends"
                }
            )
        }
        if (manager.getNotificationChannel(CALL_CHANNEL) == null) {
            // Its own channel: a call has to RING (the phone's ringtone, repeating, with vibration),
            // and the person can still mute it separately from messages in the phone's settings.
            val ringtone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            manager.createNotificationChannel(
                NotificationChannel(CALL_CHANNEL, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Rings when someone calls you"
                    setSound(ringtone, attributes)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 800, 600, 800, 600)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
        }
    }

    /** Android 14+ may need the person to allow "full screen notifications" for calls on the lock screen. */
    fun canShowCallScreen(context: Context): Boolean =
        Build.VERSION.SDK_INT < 34 ||
            context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    /** Opens the phone setting where the person allows the call screen on the lock screen (Android 14+). */
    fun openCallScreenSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Opens the battery settings: some phones (Xiaomi, Oppo, Vivo, Samsung...) stop pushes for apps that "sleep". */
    fun openBatterySettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun allowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    // Ids of the messages already announced. A message can arrive twice (the push, then the live connection),
    // and it must only make one sound.
    private val announced = object : LinkedHashMap<String, Boolean>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 200
    }

    private fun firstTime(messageId: String): Boolean = synchronized(announced) {
        if (messageId.isEmpty()) true else announced.put(messageId, true) == null
    }

    /** One notification per chat; a newer message from the same person replaces the older one. */
    @SuppressLint("MissingPermission")     // checked in allowed()
    suspend fun showMessage(context: Context, peerId: String, body: String, messageId: String = "") {
        val app = context.applicationContext
        if (!allowed(app)) return
        if (!firstTime(messageId)) return
        val db = LocalDb.get(app)
        // a group message arrives from a member, but belongs to the group's chat
        val envelope = Groups.parse(body)
        if (envelope != null && envelope.type != "msg") return
        val chatId = envelope?.gid ?: peerId
        if (db.isMuted(chatId)) return
        val text = if (envelope == null) Attach.label(body)
        else "${db.chatName(peerId).ifBlank { AccountIds.pretty(peerId) }}: ${envelope.text}"

        ensureChannel(app)
        val name = envelope?.name ?: db.chatName(peerId)
        val title = name.ifBlank { AccountIds.pretty(peerId) }

        val open = Intent(app, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_PEER, chatId)
            putExtra(EXTRA_NAME, name)
        }
        val tap = PendingIntent.getActivity(
            app, chatId.hashCode(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // big picture: the sender's profile picture, or the emaindi logo
        val large = PeerProfiles.photo(app, peerId)?.asAndroidBitmap()
            ?: BitmapFactory.decodeResource(app.resources, R.drawable.ic_logo)

        val notification = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)       // small white bubble in the status bar
            .setLargeIcon(large)
            .setColor(0xFFFFC93C.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .build()

        NotificationManagerCompat.from(app).notify(chatId.hashCode(), notification)
    }

    private const val CALL_ID = 1

    /**
     * An incoming call while the app is not on screen: rings like a phone call, with Answer and Decline
     * buttons, and (where the phone allows it) takes over the lock screen.
     */
    @SuppressLint("MissingPermission")     // checked in allowed()
    fun showCall(context: Context, peerId: String, sid: String) {
        val app = context.applicationContext
        if (ChatClient.isAppVisible() || !allowed(app)) return
        ensureChannel(app)
        val name = runBlocking { LocalDb.get(app).chatName(peerId) }.ifBlank { AccountIds.pretty(peerId) }

        fun openApp(answer: Boolean) = Intent(app, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CALL, true)
            putExtra(EXTRA_CALL_ANSWER, answer)
            putExtra(EXTRA_CALL_PEER, peerId)
            putExtra(EXTRA_CALL_SID, sid)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        // different request codes: PendingIntents are told apart by them, not by their extras
        val tap = PendingIntent.getActivity(app, CALL_ID, openApp(false), flags)
        val answer = PendingIntent.getActivity(app, CALL_ID + 1, openApp(true), flags)
        val decline = PendingIntent.getBroadcast(
            app, CALL_ID + 2,
            Intent(app, CallActionReceiver::class.java).setAction(ACTION_DECLINE)
                .putExtra(EXTRA_CALL_PEER, peerId).putExtra(EXTRA_CALL_SID, sid),
            flags
        )

        val large = PeerProfiles.photo(app, peerId)?.asAndroidBitmap()
            ?: BitmapFactory.decodeResource(app.resources, R.drawable.ic_logo)

        val notification = NotificationCompat.Builder(app, CALL_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(large)
            .setColor(0xFFFFC93C.toInt())
            .setContentTitle(name)
            .setContentText("Incoming voice call")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)                        // cannot be swiped away by accident while it rings
            .setAutoCancel(false)
            .setTimeoutAfter(45_000)                 // a call that was not answered stops ringing
            .setContentIntent(tap)
            .setFullScreenIntent(tap, true)          // the call screen over the lock screen (if allowed)
            .addAction(0, "Decline", decline)
            .addAction(0, "Answer", answer)
            .build()
        // keep ringing until answered, declined or timed out (a normal notification sound plays once)
        notification.flags = notification.flags or Notification.FLAG_INSISTENT

        NotificationManagerCompat.from(app).notify(CALL_ID, notification)
    }

    fun cancelCall(context: Context) {
        NotificationManagerCompat.from(context).cancel(CALL_ID)
    }

    /** Removes the notification of a chat (when its chat is opened). */
    fun cancel(context: Context, peerId: String) {
        NotificationManagerCompat.from(context.applicationContext).cancel(peerId.hashCode())
    }
}
