package com.tohnna.emaindi

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.PeerConnection
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Moves files directly between two phones.
 *
 * The sender keeps a copy on their phone and sends only a small "file message". The file itself moves
 * when both people are connected:
 *   receiver -> "file_want" (with how much it already has)
 *   sender   -> "file_offer", then the two connect and the bytes flow over a WebRTC data channel
 *   receiver -> "file_done"
 * The sender says "file_have" when it connects, so it does not matter who comes online first.
 * A broken transfer continues from where it stopped.
 */
@SuppressLint("StaticFieldLeak")     // only the application context is kept
object FileTransfers {
    private const val TAG = "FileTransfers"
    private const val CHUNK = 16 * 1024
    private const val MAX_BUFFERED = 1024L * 1024
    private const val MAX_SENDING = 3
    private const val STALL_MS = 30_000L

    /** Percent done (0..100) of the transfers running now, by message id. */
    private val _progress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val progress: StateFlow<Map<String, Int>> = _progress

    private var appContext: Context? = null

    private class Session(val id: String, val peerId: String, val outgoing: Boolean) {
        var peer: RtcPeer? = null
        var channel: DataChannel? = null
        var out: RandomAccessFile? = null
        var received = 0L

        @Volatile var closed = false
        @Volatile var lastActive = System.currentTimeMillis()
    }

    private val sessions = HashMap<String, Session>()      // Rtc thread only

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun folder(context: Context, id: String) = File(context.filesDir, "media/$id").apply { mkdirs() }

    // ---- choosing what to send ------------------------------------------------------------------

    private fun peerOnline(peerId: String) =
        ChatClient.state.value == Connection.Online && peerId in ChatClient.onlinePeers.value

    private fun tooBig(size: Long, online: Boolean): String = when {
        size <= 0 -> "That file is empty."
        online -> "Files can be up to 2 GB."
        else -> "Only files up to 25 MB can be sent right now."
    }

    /** Copies a picked file into the app and sends its file message. Returns an error to show, or null. */
    suspend fun send(context: Context, peerId: String, peerName: String, uri: Uri, reply: MessageRow?): String? =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            var name = "file"
            var declared = -1L
            val id = UUID.randomUUID().toString()
            val dir = folder(context, id)
            try {
                resolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val s = c.getColumnIndex(OpenableColumns.SIZE)
                        if (n >= 0) name = c.getString(n) ?: name
                        if (s >= 0 && !c.isNull(s)) declared = c.getLong(s)
                    }
                }
                val online = peerOnline(peerId)
                if (declared > 0 && !TransferRules.allowed(declared, online)) {
                    dir.deleteRecursively()
                    return@withContext tooBig(declared, online)
                }
                val file = File(dir, TransferRules.safeName(name))
                val input = resolver.openInputStream(uri) ?: error("cannot open $uri")
                input.use { from -> file.outputStream().use { to -> from.copyTo(to) } }
                if (!TransferRules.allowed(file.length(), online)) {
                    val message = tooBig(file.length(), online)
                    dir.deleteRecursively()
                    return@withContext message
                }
                val kind = when {
                    mime.startsWith("image/") -> "image"
                    mime.startsWith("video/") -> "video"
                    else -> "file"
                }
                publish(context, id, peerId, peerName, file, FileMeta(file.name, mime, file.length(), kind), reply, false)
                null
            } catch (e: Exception) {
                Log.w(TAG, "could not prepare the file", e)
                dir.deleteRecursively()
                "Couldn't read that file. Check that the phone has enough free space."
            }
        }

    /** Sends a recording made in the app, or forwards a file already on this phone. */
    suspend fun sendCopy(
        context: Context,
        peerId: String,
        peerName: String,
        source: File,
        meta: FileMeta,
        reply: MessageRow? = null,
        forwarded: Boolean = false
    ): String? = withContext(Dispatchers.IO) {
        if (Groups.isGroup(peerId)) return@withContext "Files can't be sent to groups yet."
        if (!source.exists()) return@withContext "This file is not on your phone yet."
        val online = peerOnline(peerId)
        if (!TransferRules.allowed(source.length(), online)) return@withContext tooBig(source.length(), online)
        val id = UUID.randomUUID().toString()
        val file = File(folder(context, id), TransferRules.safeName(meta.name))
        try {
            source.copyTo(file)
        } catch (e: Exception) {
            file.parentFile?.deleteRecursively()
            return@withContext "Couldn't copy the file. Check that the phone has enough free space."
        }
        publish(context, id, peerId, peerName, file, meta.copy(name = file.name, size = file.length()), reply, forwarded)
        null
    }

    private suspend fun publish(
        context: Context,
        id: String,
        peerId: String,
        peerName: String,
        file: File,
        meta: FileMeta,
        reply: MessageRow?,
        forwarded: Boolean
    ) {
        LocalDb.get(context).putFile(FileRow(id, peerId, true, meta.size, file.path, FileRow.WAITING, true))
        ChatClient.sendText(peerId, peerName, Attach.encode(meta), reply = reply, forwarded = forwarded, id = id)
    }

    // ---- receiving a file message ----------------------------------------------------------------

    /** A file message arrived. Call after the message is saved. */
    suspend fun onFileMessage(context: Context, id: String, from: String, body: String) {
        val meta = Attach.parse(body) ?: return
        if (!TransferRules.safeId(id)) return
        val db = LocalDb.get(context)
        if (db.file(id) != null) return
        // A direct connection shows your network address to the other phone, so files from people
        // you have never written to wait until you tap Download.
        val trusted = db.hasSentTo(from)
        val path = File(folder(context, id), meta.name).path
        db.putFile(FileRow(id, from, false, meta.size, path, FileRow.WAITING, trusted))
        if (trusted) retry(from)
    }

    /** The person tapped Download. */
    suspend fun accept(context: Context, id: String) {
        val db = LocalDb.get(context)
        db.acceptFile(id)
        db.file(id)?.let { retry(it.peerId) }
    }

    /** Tries every waiting file again (for one person, or for everyone). */
    fun retry(peerId: String? = null) = Rtc.run {
        val context = appContext ?: return@run
        runBlocking { LocalDb.get(context).waitingFiles(peerId) }.forEach { row ->
            if (sessions.containsKey(row.id)) return@forEach
            if (row.outgoing) signal(row.peerId, "file_have", row.id)
            else if (row.accepted) want(row)
        }
    }

    private fun want(row: FileRow) {
        val part = File(row.path + ".part")
        signal(row.peerId, "file_want", row.id, JSONObject().put("offset", part.length()))
    }

    private fun signal(to: String, kind: String, id: String, data: JSONObject = JSONObject()) {
        ChatClient.sendSignal(to, kind, id, data)
    }

    // ---- signals from the other phone --------------------------------------------------------------

    fun onSignal(from: String, kind: String, id: String, data: JSONObject) = Rtc.run {
        val context = appContext ?: return@run
        if (!TransferRules.safeId(id)) return@run
        val row = runBlocking { LocalDb.get(context).file(id) }
        // Only the person this file belongs to may ask for it or send it.
        if (row != null && row.peerId != from) return@run
        if (row == null) {
            if (kind == "file_want") signal(from, "file_gone", id)
            return@run
        }
        val session = sessions[id]
        when (kind) {
            "file_have" -> if (!row.outgoing) {
                if (row.state == FileRow.DONE) signal(from, "file_done", id)
                else if (row.accepted && session == null) want(row)
            }
            "file_want" -> if (row.outgoing) startSending(context, row, data.optLong("offset"))
            "file_offer" -> if (!row.outgoing && row.accepted && row.state != FileRow.DONE) {
                startReceiving(context, row, data.optString("sdp"), data.optLong("offset"))
            }
            "file_answer" -> if (row.outgoing) session?.peer?.setAnswer(data.optString("sdp"))
            "file_ice" -> session?.peer?.addIce(data)
            "file_done" -> if (row.outgoing) {
                runBlocking { LocalDb.get(context).setFileState(id, FileRow.DONE) }
                session?.let { close(it) }
                retry()
            }
            "file_gone" -> if (!row.outgoing) runBlocking { LocalDb.get(context).setFileState(id, FileRow.GONE) }
        }
    }

    private fun newSession(context: Context, row: FileRow): Session {
        val session = Session(row.id, row.peerId, row.outgoing)
        session.peer = RtcPeer(
            context,
            onIce = { signal(row.peerId, "file_ice", row.id, it) },
            onState = { state ->
                if (state == PeerConnection.PeerConnectionState.FAILED) close(session)
            },
            onChannel = { listen(context, session, row, it) }
        )
        sessions[row.id] = session
        return session
    }

    private fun startSending(context: Context, row: FileRow, offset: Long) {
        val file = File(row.path)
        if (!file.exists()) {
            signal(row.peerId, "file_gone", row.id)
            return
        }
        if (offset < 0 || offset >= file.length()) return
        sessions[row.id]?.let {
            if (System.currentTimeMillis() - it.lastActive < STALL_MS / 2) return
            close(it)
        }
        if (sessions.values.count { it.outgoing } >= MAX_SENDING) return      // retried when one finishes
        val session = newSession(context, row)
        val peer = session.peer ?: return
        val channel = peer.createChannel("file")
        session.channel = channel
        var started = false
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previous: Long) {}
            override fun onMessage(buffer: DataChannel.Buffer) {}
            override fun onStateChange() = Rtc.run {
                if (!session.closed && !started && channel.state() == DataChannel.State.OPEN) {
                    started = true
                    stream(session, channel, file, offset)
                }
            }
        })
        peer.offer { sdp ->
            signal(row.peerId, "file_offer", row.id, JSONObject().put("sdp", sdp).put("offset", offset))
        }
        watch(session)
    }

    private fun stream(session: Session, channel: DataChannel, file: File, offset: Long) {
        thread(name = "file-send") {
            try {
                RandomAccessFile(file, "r").use { input ->
                    input.seek(offset)
                    val bytes = ByteArray(CHUNK)
                    var sent = offset
                    val size = input.length()
                    while (sent < size) {
                        // wait while the connection is still busy with earlier pieces
                        while (true) {
                            val busy = synchronized(session) {
                                if (session.closed) return@thread
                                channel.bufferedAmount() > MAX_BUFFERED
                            }
                            if (!busy) break
                            Thread.sleep(10)
                        }
                        val n = input.read(bytes)
                        if (n <= 0) break
                        synchronized(session) {
                            if (session.closed) return@thread
                            if (!channel.send(DataChannel.Buffer(ByteBuffer.wrap(bytes.copyOf(n)), true))) return@thread
                        }
                        sent += n
                        session.lastActive = System.currentTimeMillis()
                        report(session.id, sent, size)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "sending stopped", e)
            }
        }
    }

    private fun startReceiving(context: Context, row: FileRow, sdp: String, offset: Long) {
        sessions[row.id]?.let { close(it) }
        val part = File(row.path + ".part")
        part.parentFile?.mkdirs()
        if (offset < 0 || offset > part.length() || offset >= row.size) return
        val session = newSession(context, row)
        session.out = RandomAccessFile(part, "rw").apply {
            setLength(offset)
            seek(offset)
        }
        session.received = offset
        session.peer?.answer(sdp) { answer ->
            signal(row.peerId, "file_answer", row.id, JSONObject().put("sdp", answer))
        }
        watch(session)
    }

    private fun listen(context: Context, session: Session, row: FileRow, channel: DataChannel) {
        session.channel = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previous: Long) {}
            override fun onStateChange() {}

            override fun onMessage(buffer: DataChannel.Buffer) {
                // copy now: WebRTC reuses the buffer after this function returns
                val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
                Rtc.run { write(context, session, row, bytes) }
            }
        })
    }

    private fun write(context: Context, session: Session, row: FileRow, bytes: ByteArray) {
        val out = session.out ?: return
        if (session.closed) return
        try {
            if (session.received + bytes.size > row.size) {
                close(session)          // more than was promised: stop
                return
            }
            out.write(bytes)
            session.received += bytes.size
            session.lastActive = System.currentTimeMillis()
            report(row.id, session.received, row.size)
            if (session.received == row.size) {
                out.close()
                session.out = null
                if (File(row.path + ".part").renameTo(File(row.path))) {
                    runBlocking { LocalDb.get(context).setFileState(row.id, FileRow.DONE) }
                    signal(row.peerId, "file_done", row.id)
                }
                close(session)
                retry(row.peerId)
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not save the file", e)
            close(session)
        }
    }

    private fun report(id: String, done: Long, size: Long) {
        val percent = (done * 100 / size).toInt()
        synchronized(_progress) {
            if (_progress.value[id] != percent) _progress.value = _progress.value + (id to percent)
        }
    }

    /** Gives up on a transfer that has not moved for a while. It is tried again later. */
    private fun watch(session: Session) {
        Rtc.handler.postDelayed({
            if (!session.closed) {
                if (System.currentTimeMillis() - session.lastActive > STALL_MS) close(session) else watch(session)
            }
        }, STALL_MS / 2)
    }

    private fun close(session: Session) {
        synchronized(session) {
            if (session.closed) return
            session.closed = true
            session.channel?.let {
                it.unregisterObserver()
                it.close()
                it.dispose()
            }
            session.peer?.close()
        }
        try {
            session.out?.close()
        } catch (e: Exception) {
            // already closed
        }
        if (sessions[session.id] === session) sessions.remove(session.id)
        synchronized(_progress) { _progress.value = _progress.value - session.id }
    }

    /** The message was deleted. */
    fun cancel(id: String) = Rtc.run { sessions[id]?.let { close(it) } }

    fun closeAll() = Rtc.run { sessions.values.toList().forEach { close(it) } }
}
