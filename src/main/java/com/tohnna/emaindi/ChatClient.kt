package com.tohnna.emaindi

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class Connection { Offline, Connecting, Online }

/**
 * The live connection to our server (a WebSocket), used to send and receive messages.
 *
 *  - It signs in with the person's Firebase login token.
 *  - Messages are saved on the phone FIRST, so they show at once; they are sent when the connection is up.
 *  - If the connection drops it reconnects by itself (waiting 1, 2, 4 ... 30 seconds between tries).
 *  - Received messages are saved in the phone database and the server is told they arrived.
 */
object ChatClient {
    private const val TAG = "ChatClient"

    private val _state = MutableStateFlow(Connection.Offline)
    val state: StateFlow<Connection> = _state

    /** Phone numbers of the people you are watching (an open chat) who are online right now. */
    private val _onlinePeers = MutableStateFlow<Set<String>>(emptySet())
    val onlinePeers: StateFlow<Set<String>> = _onlinePeers

    private val http = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)       // keeps the connection alive and notices when it dies
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var socket: WebSocket? = null
    private var wanted = false
    private var attempt = 0
    private var foreground = false
    private val watchLists = HashMap<String, Set<String>>()      // screen name -> people it follows
    private var iceRequestComplete = false
    private val iceWaiters = mutableListOf<(Boolean) -> Unit>()

    // ---- start / stop ---------------------------------------------------------------------------

    /** Call when the person is signed in. Safe to call again. */
    fun start(context: Context) {
        appContext = context.applicationContext
        FirebaseAuth.getInstance().currentUser?.uid?.let { PushAccount.save(context, it) }   // for pushes that wake a closed app
        FileTransfers.init(context)
        CallManager.init(context)
        wanted = true
        main.post { connect() }
    }

    /** Call when the person signs out. */
    fun stop() {
        CallManager.hangUp()
        FileTransfers.closeAll()
        wanted = false
        main.removeCallbacksAndMessages(null)
        socket?.close(1000, "bye")
        socket = null
        attempt = 0
        _state.value = Connection.Offline
        _onlinePeers.value = emptySet()
    }

    private fun wsUrl(): String = AuthApi.BASE_URL.replaceFirst("http", "ws") + "/ws"

    private fun connect() {
        if (!wanted || socket != null) return
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            _state.value = Connection.Offline
            return
        }
        _state.value = Connection.Connecting
        user.getIdToken(false)
            .addOnSuccessListener { result ->
                val token = result.token
                if (!wanted || socket != null || token == null) return@addOnSuccessListener
                socket = http.newWebSocket(Request.Builder().url(wsUrl()).build(), Listener(token))
            }
            .addOnFailureListener {
                Log.w(TAG, "could not get a login token", it)
                scheduleReconnect()
            }
    }

    private fun scheduleReconnect() {
        socket = null
        _state.value = Connection.Offline
        _onlinePeers.value = emptySet()      // we can't know any more, so nobody shows as online
        if (!wanted) return
        val wait = minOf(30_000L, 1_000L shl minOf(attempt, 5))
        attempt++
        main.postDelayed({ connect() }, wait)
    }

    // ---- online status (the green dot) -----------------------------------------------------------

    /** True while the app is on screen. */
    fun isAppVisible(): Boolean = foreground

    /** Asks the server for TURN (relay) servers so calls and files also work on mobile data. Repeated every 6 hours. */
    private val refreshIce = Runnable { requestIce() }

    fun requestIce() {
        sendFrame(JSONObject().put("t", "ice"))
        main.removeCallbacks(refreshIce)
        main.postDelayed(refreshIce, 6 * 60 * 60 * 1000L)
    }

    /** Wait for ICE configuration; fall back to STUN if the server does not reply in time. */
    fun awaitIceServers(timeoutMs: Long = 4_000L, callback: (Boolean) -> Unit) {
        main.post {
            if (iceRequestComplete) {
                callback(true)
            } else {
                val waiter: (Boolean) -> Unit = { callback(it) }
                iceWaiters += waiter
                main.postDelayed({
                    if (iceWaiters.remove(waiter)) callback(false)
                }, timeoutMs)
            }
        }
    }

    /** Gives the server this phone's push address, so it can notify you while the app is closed. */
    fun sendPushToken() {
        FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
            sendFrame(JSONObject().put("t", "push_token").put("token", token))
        }
    }

    /** The app is on screen (true) or not (false). People only see you online while it is on screen. */
    fun setForeground(on: Boolean) {
        foreground = on
        pushPresence()
    }

    /** Call after the "Online status" switch in Settings changes. */
    fun refreshPresence() = pushPresence()

    private fun pushPresence() {
        val ctx = appContext ?: return
        val visible = foreground && ProfileStore.cachedShowOnline(ctx)
        sendFrame(JSONObject().put("t", "presence").put("visible", visible))
    }

    /**
     * Follow whether these people are online. Each screen ("home", "chat", "profile") gives its own list
     * under its own name, and the server is only told about people who were added or dropped.
     * An empty set stops that screen's following.
     */
    @Synchronized
    fun setWatching(owner: String, peers: Set<String>) {
        val before = watchLists.values.flatten().toSet()
        if (peers.isEmpty()) watchLists.remove(owner) else watchLists[owner] = peers
        val after = watchLists.values.flatten().toSet()
        (after - before).forEach { sendFrame(JSONObject().put("t", "watch").put("peer", it)) }
        (before - after).forEach {
            sendFrame(JSONObject().put("t", "unwatch").put("peer", it))
            _onlinePeers.update { current -> current - it }
        }
    }

    @Synchronized
    private fun allWatched(): Set<String> = watchLists.values.flatten().toSet()

    private fun sendFrame(frame: JSONObject) {
        val ws = socket ?: return
        if (_state.value == Connection.Online) ws.send(frame.toString())
    }

    /** Passes a set-up message for a call or file transfer to the other phone (they must be connected). */
    fun sendSignal(to: String, kind: String, sid: String, data: JSONObject): Boolean {
        val ws = socket ?: return false
        if (_state.value != Connection.Online) return false
        return ws.send(
            JSONObject().put("t", "signal").put("to", to).put("kind", kind).put("sid", sid).put("data", data)
                .toString()
        )
    }

    // ---- sending --------------------------------------------------------------------------------

    /** Saves the message on the phone at once, then sends it (now, or as soon as the connection is up). */
    suspend fun sendText(
        to: String,
        toName: String,
        body: String,
        reply: MessageRow? = null,        // the message this one answers
        forwarded: Boolean = false,
        id: String = UUID.randomUUID().toString()
    ) {
        val ctx = appContext ?: return
        val me = FirebaseAuth.getInstance().currentUser?.uid ?: return
        if (Groups.isGroup(to)) {
            Groups.send(ctx, to, body, reply, forwarded)
            return
        }
        val message = MessageRow(
            id = id,
            chatId = to,
            sender = me,
            body = body,
            time = System.currentTimeMillis(),
            mine = true,
            status = 0,
            replyId = reply?.id.orEmpty(),
            replyFrom = reply?.sender.orEmpty(),
            replyText = when {
                reply == null -> ""
                reply.deleted -> "This message was deleted"
                else -> Attach.label(reply.body).take(120)
            },
            forwarded = forwarded
        )
        LocalDb.get(ctx).saveMessage(message, chatName = toName)
        transmit(message)
    }

    private fun transmit(m: MessageRow): Boolean {
        val ws = socket ?: return false
        if (_state.value != Connection.Online) return false
        val frame = JSONObject()
            .put("t", "msg")
            .put("id", m.id)
            .put("to", m.chatId)
            .put("body", m.body)
            .put("ts", m.time)
        if (m.replyId.isNotEmpty()) {
            frame.put("reply_id", m.replyId).put("reply_from", m.replyFrom).put("reply_text", m.replyText)
        }
        if (m.forwarded) frame.put("fwd", true)
        return ws.send(frame.toString())
    }

    /**
     * "Delete for everyone": needs a connection, so the other phone is told right away.
     * Returns false (and changes nothing) when we are offline.
     */
    suspend fun deleteForEveryone(peer: String, messageId: String): Boolean {
        val ctx = appContext ?: return false
        val ws = socket ?: return false
        if (_state.value != Connection.Online) return false
        val sent = ws.send(JSONObject().put("t", "delete").put("to", peer).put("id", messageId).toString())
        if (sent) LocalDb.get(ctx).markDeletedForEveryone(messageId)
        return sent
    }

    /** Sends the group messages that are waiting. */
    fun flushGroupFrames() {
        val ctx = appContext ?: return
        scope.launch {
            LocalDb.get(ctx).pendingFrames().forEach { f ->
                val ws = socket ?: return@launch
                if (_state.value != Connection.Online) return@launch
                ws.send(
                    JSONObject().put("t", "msg").put("id", f.id).put("to", f.peer).put("body", f.body)
                        .put("ts", f.time).toString()
                )
            }
        }
    }

    private fun sendPending() {
        val ctx = appContext ?: return
        scope.launch {
            LocalDb.get(ctx).pendingOutgoing().forEach { transmit(it) }
        }
    }

    /** Tell [peer] that these received messages have been read (only if the Blue ticks switch is on). */
    fun sendRead(peer: String, ids: List<String>) {
        val ctx = appContext ?: return
        if (ids.isEmpty() || Groups.isGroup(peer) || !ProfileStore.cachedReadReceipts(ctx)) return
        val ws = socket ?: return
        if (_state.value != Connection.Online) return
        ws.send(JSONObject().put("t", "read").put("to", peer).put("ids", JSONArray(ids)).toString())
    }

    // ---- receiving ------------------------------------------------------------------------------

    private class Listener(private val token: String) : WebSocketListener() {

        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(JSONObject().put("t", "auth").put("token", token).toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val ctx = appContext ?: return
            val json = try { JSONObject(text) } catch (e: Exception) { return }
            val db = LocalDb.get(ctx)

            when (json.optString("t")) {
                "ready" -> {
                    attempt = 0
                    _state.value = Connection.Online
                    pushPresence()
                    sendPushToken()
                    allWatched().forEach { sendFrame(JSONObject().put("t", "watch").put("peer", it)) }
                    sendPending()
                    flushGroupFrames()
                    iceRequestComplete = false
                    requestIce()
                    main.postDelayed({ FileTransfers.retry() }, 1000)     // after the TURN servers have arrived
                    CallManager.onConnected()      // an Answer / Decline that was waiting for the connection
                }

                "signal" -> {
                    val from = json.optString("from")
                    val kind = json.optString("kind")
                    val sid = json.optString("sid")
                    val data = json.optJSONObject("data") ?: JSONObject()
                    if (from.isEmpty() || sid.isEmpty()) return
                    if (kind.startsWith("call_")) CallManager.onSignal(from, kind, sid, data)
                    else if (kind.startsWith("file_")) FileTransfers.onSignal(from, kind, sid, data)
                }

                "signal_fail" -> CallManager.onSignalFailed(json.optString("sid"))

                "ice" -> {
                    Rtc.setIceServers(json.optJSONArray("servers"))
                    main.post {
                        iceRequestComplete = true
                        val waiting = iceWaiters.toList()
                        iceWaiters.clear()
                        waiting.forEach { it(true) }
                    }
                }

                "presence" -> {
                    val peer = json.optString("peer")
                    val online = json.optBoolean("online")
                    if (peer.isNotEmpty()) _onlinePeers.update { if (online) it + peer else it - peer }
                    if (peer.isNotEmpty() && online) FileTransfers.retry(peer)
                }

                "msg" -> scope.launch {
                    val id = json.optString("id")
                    val from = json.optString("from")
                    if (id.isEmpty() || from.isEmpty()) return@launch

                    val raw = json.optString("body")
                    if (raw.startsWith(Groups.PREFIX)) {
                        val envelope = Groups.parse(raw)
                        val isNew = envelope != null &&
                            Groups.receive(ctx, from, envelope, json.optLong("ts", System.currentTimeMillis()))
                        webSocket.send(JSONObject().put("t", "received").put("id", id).put("from", from).toString())
                        if (isNew && !foreground) Notifier.showMessage(ctx, from, raw, id)
                        return@launch
                    }

                    var name = db.chatName(from)
                    if (name.isBlank()) {
                        name = (ProfileStore.lookupNow(from) as? LookupResult.Found)?.name.orEmpty()
                    }
                    db.saveMessage(
                        MessageRow(
                            id = id,
                            chatId = from,
                            sender = from,
                            body = if (raw.startsWith(Attach.NOTICE)) Attach.plain(raw) else raw,
                            time = json.optLong("ts", System.currentTimeMillis()),
                            mine = false,
                            status = 0,
                            replyId = json.optString("reply_id"),
                            replyFrom = json.optString("reply_from"),
                            replyText = json.optString("reply_text"),
                            forwarded = json.optBoolean("fwd", false)
                        ),
                        chatName = name
                    )
                    FileTransfers.onFileMessage(ctx, id, from, json.optString("body"))
                    // tell the server it arrived (it then tells the sender: second tick)
                    webSocket.send(JSONObject().put("t", "received").put("id", id).put("from", from).toString())

                    // the app is not on screen: show a notification
                    if (!foreground) Notifier.showMessage(ctx, from, json.optString("body"), id)
                }

                "sent" -> scope.launch {
                    val id = json.optString("id")
                    if (!db.frameStatus(id, 1)) db.setMessageStatus(id, 1)
                }

                // the other person deleted one of their messages "for everyone"
                "deleted" -> scope.launch {
                    db.markDeletedForEveryone(json.optString("id"), onlyFromSender = json.optString("from"))
                }

                "status" -> scope.launch {
                    val status = json.optInt("status")
                    json.optString("id").takeIf { it.isNotEmpty() }?.let { if (!db.frameStatus(it, status)) db.setMessageStatus(it, status) }
                    if (status >= 2) FileTransfers.retry()
                    json.optJSONArray("ids")?.let { ids ->
                        for (i in 0 until ids.length()) {
                            if (!db.frameStatus(ids.optString(i), status)) db.setMessageStatus(ids.optString(i), status)
                        }
                    }
                }

                "error" -> {
                    val code = json.optString("code")
                    val id = json.optString("id")
                    Log.w(TAG, "server error: $code")
                    if (id.isNotEmpty() && (code == "no_account" || code == "bad_message")) {
                        scope.launch { if (!db.frameStatus(id, -1)) db.markFailed(id) }
                    }
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            main.post { if (socket === webSocket) scheduleReconnect() }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Log.w(TAG, "connection failed: ${t.message}")
            main.post { if (socket === webSocket || socket == null) scheduleReconnect() }
        }
    }
}
