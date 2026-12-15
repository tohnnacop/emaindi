package com.tohnna.emaindi

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.webrtc.PeerConnection
import java.util.UUID

enum class CallPhase { Idle, Calling, Ringing, Connecting, Active, Ended }

data class CallUi(
    val phase: CallPhase = CallPhase.Idle,
    val peerId: String = "",
    val name: String = "",
    val note: String = "",
    val muted: Boolean = false,
    val speaker: Boolean = false,
    val startedAt: Long = 0,
    /** The internet call failed: offer to call the same number on the normal phone network instead. */
    val canCallNormally: Boolean = false
)

/**
 * Voice calls, phone to phone over WebRTC. The server only passes the small set-up messages:
 *   caller "call_invite" -> callee "call_accept" -> caller "call_offer" -> callee "call_answer",
 *   "call_ice" both ways, and "call_reject" / "call_busy" / "call_end" to stop.
 */
@SuppressLint("StaticFieldLeak")     // only the application context is kept
object CallManager {
    private val _ui = MutableStateFlow(CallUi())
    val ui: StateFlow<CallUi> = _ui

    // everything below is used on the Rtc thread only
    private var appContext: Context? = null
    private var sid = ""
    private var peer: RtcPeer? = null
    private var ringtone: Ringtone? = null
    private var timeout: Runnable? = null
    private var outgoing = false
    private var begunAt = 0L

    // For a call that came in while the app was closed: the server connection is not up yet when the
    // person taps Answer / Decline, so the reply waits until it is.
    private var acceptWhenOnline = false
    private class Reject(val peerId: String, val sid: String, val done: () -> Unit)
    private val rejects = mutableListOf<Reject>()

    // the last call that finished: a late copy of its push or signal must not make the phone ring again
    private var endedSid = ""

    // Reasons an outgoing call can fail where a normal phone call may still work.
    private val fallbackNotes = setOf(
        "Internet call isn't available right now",
        "They are not online",
        "No answer",
        "Couldn't connect",
        "Connection failed. This network may block direct calls."
    )

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private val phase get() = _ui.value.phase
    private val free get() = phase == CallPhase.Idle || phase == CallPhase.Ended

    fun call(peerId: String, name: String) = Rtc.run {
        if (!free) return@run
        sid = UUID.randomUUID().toString()
        outgoing = true
        begunAt = System.currentTimeMillis()
        _ui.value = CallUi(CallPhase.Calling, peerId, name)
        if (!send("call_invite")) finish("Internet call isn't available right now") else limit(40_000, "No answer")
    }

    fun accept() = Rtc.run {
        if (phase != CallPhase.Ringing) return@run
        stopRinging()
        appContext?.let { Notifier.cancelCall(it) }
        _ui.value = _ui.value.copy(phase = CallPhase.Connecting)
        limit(30_000, "Couldn't connect")
        if (!send("call_accept")) {
            // The app was closed when the call came, so the connection to the server is still starting.
            acceptWhenOnline = true
            appContext?.let { ChatClient.start(it) }
        }
    }

    fun decline() = Rtc.run {
        if (phase != CallPhase.Ringing) return@run
        val peerId = _ui.value.peerId
        val id = sid
        if (!send("call_reject")) {
            rejects += Reject(peerId, id) {}
            appContext?.let { ChatClient.start(it) }
        }
        finish("Call declined")
    }

    /**
     * The "Decline" button of the call notification. The app may be closed, so this connects to the server
     * first if it has to. [done] runs once the caller has been told (or after 10 seconds, giving up).
     */
    fun declineFromNotification(context: Context, peerId: String, id: String, done: () -> Unit) {
        init(context)
        Rtc.run {
            val sent = ChatClient.sendSignal(peerId, "call_reject", id, JSONObject())
            if (id == sid && !free) {
                stopRinging()
                finish("Call declined")
            }
            if (sent) {
                Rtc.handler.postDelayed({ done() }, 500)     // let the frame leave before the process may be stopped
            } else {
                rejects += Reject(peerId, id, done)
                ChatClient.start(context)
                Rtc.handler.postDelayed({ if (rejects.removeAll { it.sid == id }) done() }, 10_000)
            }
        }
    }

    /** The server connection is up (called by ChatClient): send whatever was waiting for it. */
    fun onConnected() = Rtc.run {
        if (acceptWhenOnline) {
            acceptWhenOnline = false
            if (phase == CallPhase.Connecting && !outgoing && !send("call_accept")) finish("Couldn't connect")
        }
        if (rejects.isNotEmpty()) {
            val waiting = rejects.toList()
            rejects.clear()
            waiting.forEach {
                ChatClient.sendSignal(it.peerId, "call_reject", it.sid, JSONObject())
                Rtc.handler.postDelayed({ it.done() }, 500)
            }
        }
    }

    // ---- calls that arrive as a push notification (the app was closed or in the background) -------

    /** A "call" push: someone is calling and the app was not showing. Ring, and connect to the server. */
    fun onPushInvite(context: Context, from: String, id: String) {
        init(context)
        ChatClient.start(context)       // connect right away, so Answer works at once
        Rtc.run {
            if (id == endedSid) return@run              // that call is already over
            if (id == sid && !free) return@run          // the live signal got here first
            if (!free) return@run                       // already in another call
            ring(context, from, id)
        }
    }

    /** A "call_cancel" push: the caller hung up before we answered. */
    fun onPushCancel(id: String) = Rtc.run {
        if (id == sid && phase == CallPhase.Ringing) finish("Missed call")
    }

    /**
     * The person tapped the notification after this process had been closed (the call state is gone):
     * put the incoming-call screen back, without ringing or notifying again.
     */
    fun restore(context: Context, from: String, id: String) {
        init(context)
        ChatClient.start(context)
        Rtc.run {
            if (id == endedSid || id == sid || !free) return@run
            sid = id
            outgoing = false
            begunAt = System.currentTimeMillis()
            _ui.value = CallUi(CallPhase.Ringing, from)
            limit(45_000, "Missed call")
        }
    }

    private fun ring(context: Context, from: String, id: String) {
        sid = id
        outgoing = false
        begunAt = System.currentTimeMillis()
        _ui.value = CallUi(CallPhase.Ringing, from)
        // On screen: ring here. Off screen: the call notification rings (not both at once).
        if (ChatClient.isAppVisible()) startRinging(context)
        Notifier.showCall(context, from, id)
        limit(45_000, "Missed call")
    }

    fun hangUp() = Rtc.run {
        if (free) return@run
        send("call_end")
        finish("Call ended")
    }

    fun toggleMute() = Rtc.run {
        val muted = !_ui.value.muted
        peer?.setMuted(muted)
        _ui.value = _ui.value.copy(muted = muted)
    }

    @Suppress("DEPRECATION")
    fun toggleSpeaker() = Rtc.run {
        val speaker = !_ui.value.speaker
        audio()?.isSpeakerphoneOn = speaker
        _ui.value = _ui.value.copy(speaker = speaker)
    }

    fun onSignal(from: String, kind: String, id: String, data: JSONObject) = Rtc.run {
        val context = appContext ?: return@run
        if (kind == "call_invite") {
            if (id == endedSid || (id == sid && !free)) return@run     // the push for this call came first
            if (!free) {
                ChatClient.sendSignal(from, "call_busy", id, JSONObject())
                record(CallRow(id, from, "", false, false, System.currentTimeMillis(), 0))
                return@run
            }
            ring(context, from, id)
            return@run
        }
        if (id != sid || from != _ui.value.peerId || free) return@run      // an old or foreign call
        when (kind) {
            "call_accept" -> if (phase == CallPhase.Calling) {
                _ui.value = _ui.value.copy(phase = CallPhase.Connecting)
                limit(30_000, "Couldn't connect")
                ChatClient.awaitIceServers { Rtc.run {
                    if (id == sid && phase == CallPhase.Connecting && peer == null) {
                        connect(context).offer { send("call_offer", JSONObject().put("sdp", it)) }
                    }
                } }
            }
            "call_offer" -> if (phase == CallPhase.Connecting && peer == null) {
                val offerSdp = data.optString("sdp")
                ChatClient.awaitIceServers { Rtc.run {
                    if (id == sid && phase == CallPhase.Connecting && peer == null) {
                        connect(context).answer(offerSdp) {
                            send("call_answer", JSONObject().put("sdp", it))
                        }
                    }
                } }
            }
            "call_answer" -> peer?.setAnswer(data.optString("sdp"))
            "call_ice" -> peer?.addIce(data)
            "call_reject" -> finish("Call declined")
            "call_busy" -> finish("They are on another call")
            "call_end" -> finish("Call ended")
        }
    }

    /** The server could not pass our message on: the other phone is not connected. */
    fun onSignalFailed(id: String) = Rtc.run {
        if (id == sid && !free) finish("They are not online")
    }

    private fun connect(context: Context): RtcPeer {
        audio()?.mode = AudioManager.MODE_IN_COMMUNICATION
        val created = RtcPeer(
            context,
            onIce = { send("call_ice", it) },
            onState = { state ->
                when (state) {
                    PeerConnection.PeerConnectionState.CONNECTED -> {
                        stopTimeout()
                        if (phase != CallPhase.Active) {
                            _ui.value = _ui.value.copy(
                                phase = CallPhase.Active, startedAt = System.currentTimeMillis()
                            )
                        }
                    }
                    PeerConnection.PeerConnectionState.FAILED -> {
                        send("call_end")
                        finish("Connection failed. This network may block direct calls.")
                    }
                    else -> Unit
                }
            }
        )
        created.addMicrophone()
        peer = created
        return created
    }

    private fun send(kind: String, data: JSONObject = JSONObject()): Boolean =
        ChatClient.sendSignal(_ui.value.peerId, kind, sid, data)

    @Suppress("DEPRECATION")
    private fun finish(note: String) {
        stopTimeout()
        stopRinging()
        acceptWhenOnline = false
        endedSid = sid
        val call = _ui.value
        val answered = call.startedAt > 0
        val seconds = if (answered) ((System.currentTimeMillis() - call.startedAt) / 1000).toInt() else 0
        record(CallRow(sid, call.peerId, call.name, outgoing, answered, begunAt, seconds))
        peer?.close()
        peer = null
        audio()?.let {
            it.isSpeakerphoneOn = false
            it.mode = AudioManager.MODE_NORMAL
        }
        appContext?.let { Notifier.cancelCall(it) }
        val ended = sid
        // an unanswered call that failed: keep the screen a little longer so "Call normally" can be tapped
        val offer = outgoing && !answered && note in fallbackNotes && call.peerId.matches(AccountIds.AccountIdPattern)
        _ui.value = _ui.value.copy(phase = CallPhase.Ended, note = note, canCallNormally = offer)
        Rtc.handler.postDelayed({
            if (sid == ended && phase == CallPhase.Ended) _ui.value = CallUi()
        }, if (offer) 30_000L else 2_000L)
    }

    /** Closes the "call ended" screen (the Close button, or Back). */
    fun dismissEnded() = Rtc.run {
        if (phase == CallPhase.Ended) _ui.value = CallUi()
    }

    /** Saves the call for the Calls tab. */
    private fun record(call: CallRow) {
        val context = appContext ?: return
        runBlocking {
            val db = LocalDb.get(context)
            db.addCall(call.copy(name = call.name.ifBlank { db.chatName(call.peerId) }))
        }
    }

    private fun limit(ms: Long, note: String) {
        stopTimeout()
        timeout = Runnable {
            send("call_end")
            finish(note)
        }.also { Rtc.handler.postDelayed(it, ms) }
    }

    private fun stopTimeout() {
        timeout?.let { Rtc.handler.removeCallbacks(it) }
        timeout = null
    }

    private fun startRinging(context: Context) {
        ringtone = RingtoneManager.getRingtone(
            context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        )?.apply { play() }
    }

    private fun stopRinging() {
        ringtone?.stop()
        ringtone = null
    }

    private fun audio() = appContext?.getSystemService(AudioManager::class.java)
}
