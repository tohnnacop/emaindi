package com.tohnna.emaindi

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking

/**
 * Receives the "push" our server sends through Firebase Cloud Messaging while the app is closed,
 * in the background, or the phone was offline. Three kinds (the "type" field):
 *
 *   msg          a message is waiting: show a notification, then fetch it (and its files) in the background
 *   call         someone is calling: ring (full-screen call notification) and connect to the server
 *   call_cancel  the caller hung up before we answered: stop ringing
 */
class EmaindiMessagingService : FirebaseMessagingService() {

    /** The phone got a new push address: the server learns it the next time the app connects. */
    override fun onNewToken(token: String) {
        ChatClient.sendPushToken()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val type = data["type"] ?: return
        val app = applicationContext

        // A push meant for another account (someone who signed in on this phone before): ignore it.
        val me = PushAccount.current(app) ?: return
        if (me != data["to"]) return

        when (type) {
            "msg" -> {
                // The app is on screen: the message arrives live, no notification needed.
                if (ChatClient.isAppVisible()) return
                val from = data["sender_id"].orEmpty()
                // Push payloads intentionally contain no message text; fetch the message over WebSocket.
                val body = "New message"
                if (from.isEmpty()) return
                runBlocking { Notifier.showMessage(app, from, body, data["id"].orEmpty()) }
                // Do not just announce it: connect now, so the message is saved on this phone and any photo,
                // document or voice note that goes with it starts arriving, without the app being opened.
                ChatClient.start(app)
                SyncService.start(app)
            }

            "call" -> {
                val from = data["sender_id"].orEmpty()
                val sid = data["sid"].orEmpty()
                if (from.isEmpty() || sid.isEmpty()) return
                CallManager.onPushInvite(app, from, sid)
            }

            "call_cancel" -> {
                val sid = data["sid"].orEmpty()
                if (sid.isNotEmpty()) CallManager.onPushCancel(sid)
            }
        }
    }
}
