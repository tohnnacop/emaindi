package com.tohnna.emaindi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Handles the "Decline" button of the incoming-call notification, without opening the app. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Notifier.ACTION_DECLINE) return
        val peer = intent.getStringExtra(Notifier.EXTRA_CALL_PEER).orEmpty()
        val sid = intent.getStringExtra(Notifier.EXTRA_CALL_SID).orEmpty()
        Notifier.cancelCall(context)
        if (peer.isEmpty() || sid.isEmpty()) return
        // The app may be closed: it has to connect to the server to tell the caller. Keep this
        // receiver alive until that is done (or gives up).
        val pending = goAsync()
        CallManager.declineFromNotification(context, peer, sid) { pending.finish() }
    }
}
