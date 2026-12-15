package com.tohnna.emaindi

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import java.io.File

/** One line in the chat list. */
data class ChatRow(
    val chatId: String,        // the other person's phone number
    val name: String,
    val lastMessage: String,
    val lastTime: Long,        // milliseconds
    val unread: Int,
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val archived: Boolean = false
)

/** One message. status: 0 = sending, 1 = sent, 2 = delivered, 3 = read. */
data class MessageRow(
    val id: String,
    val chatId: String,
    val sender: String,
    val body: String,
    val time: Long,
    val mine: Boolean,
    val status: Int = 0,
    val replyId: String = "",        // the message this one answers (empty = not a reply)
    val replyFrom: String = "",      // who wrote that message
    val replyText: String = "",      // a short copy of it, to show above this one
    val starred: Boolean = false,
    val deleted: Boolean = false,    // "This message was deleted"
    val forwarded: Boolean = false
)

/** The file that belongs to a file message. */
data class FileRow(
    val id: String,          // same as the message id
    val peerId: String,
    val outgoing: Boolean,
    val size: Long,
    val path: String,
    val state: Int,
    val accepted: Boolean    // false: waiting for the person to tap Download
) {
    companion object {
        const val WAITING = 0
        const val DONE = 1
        const val GONE = 2
    }
}

/** One call in the call history. */
data class CallRow(
    val id: String,
    val peerId: String,
    val name: String,
    val outgoing: Boolean,
    val answered: Boolean,
    val time: Long,
    val seconds: Int
)

/** A starred message together with the name of its chat. */
data class StarredRow(val message: MessageRow, val chatName: String)

/**
 * The chat database that lives on the phone (SQLite).
 *
 * Memory rules, like WhatsApp:
 *  - screens read from here, never from the internet, so opening the app costs no download;
 *  - only a small page of rows is read at a time (chat list: 50, messages: 30 per page);
 *  - cursors are always closed, and nothing is kept in a big in-memory list.
 */
class LocalDb private constructor(private val appContext: Context) :
    SQLiteOpenHelper(appContext, "emaindi.db", null, VERSION) {

    /** Fires after every change, so a screen can re-read the small page it is showing. */
    val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()   // reading and writing at the same time stays smooth
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE chats (
                chat_id TEXT PRIMARY KEY,
                name TEXT NOT NULL DEFAULT '',
                last_message TEXT NOT NULL DEFAULT '',
                last_time INTEGER NOT NULL DEFAULT 0,
                unread INTEGER NOT NULL DEFAULT 0,
                pinned INTEGER NOT NULL DEFAULT 0,
                muted INTEGER NOT NULL DEFAULT 0,
                archived INTEGER NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL(
            """CREATE TABLE messages (
                id TEXT PRIMARY KEY,
                chat_id TEXT NOT NULL,
                sender TEXT NOT NULL,
                body TEXT NOT NULL,
                time INTEGER NOT NULL,
                mine INTEGER NOT NULL,
                status INTEGER NOT NULL DEFAULT 0,
                reply_id TEXT NOT NULL DEFAULT '',
                reply_from TEXT NOT NULL DEFAULT '',
                reply_text TEXT NOT NULL DEFAULT '',
                starred INTEGER NOT NULL DEFAULT 0,
                deleted INTEGER NOT NULL DEFAULT 0,
                forwarded INTEGER NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL("CREATE INDEX idx_messages_chat_time ON messages(chat_id, time DESC)")
        db.execSQL("CREATE INDEX idx_chats_last_time ON chats(last_time DESC)")
        createFiles(db)
        createCalls(db)
        createGroups(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Tables are changed here step by step, so nobody's messages are ever deleted by an update.
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE chats ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE chats ADD COLUMN muted INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE chats ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_id TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_from TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_text TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE messages ADD COLUMN starred INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE messages ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE messages ADD COLUMN forwarded INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 4) createFiles(db)
        if (oldVersion < 5) createCalls(db)
        // createCalls already has in_chat, so only a version 5 database needs the column added
        if (oldVersion == 5) db.execSQL("ALTER TABLE calls ADD COLUMN in_chat INTEGER NOT NULL DEFAULT 1")
        if (oldVersion < 6) createGroups(db)
        // "in_log": the call shows in the Calls tab. createCalls already has it, so only versions 5 and 6 need it added.
        if (oldVersion in 5..6) db.execSQL("ALTER TABLE calls ADD COLUMN in_log INTEGER NOT NULL DEFAULT 1")
    }

    private fun createFiles(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE files (
                msg_id TEXT PRIMARY KEY,
                peer TEXT NOT NULL,
                outgoing INTEGER NOT NULL,
                size INTEGER NOT NULL,
                path TEXT NOT NULL,
                state INTEGER NOT NULL DEFAULT 0,
                accepted INTEGER NOT NULL DEFAULT 0
            )"""
        )
    }

    private fun createCalls(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE calls (
                id TEXT PRIMARY KEY,
                peer TEXT NOT NULL,
                name TEXT NOT NULL DEFAULT '',
                outgoing INTEGER NOT NULL,
                answered INTEGER NOT NULL,
                time INTEGER NOT NULL,
                seconds INTEGER NOT NULL DEFAULT 0,
                in_chat INTEGER NOT NULL DEFAULT 1,
                in_log INTEGER NOT NULL DEFAULT 1
            )"""
        )
    }

    private fun createGroups(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE group_info (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                members TEXT NOT NULL,
                admin TEXT NOT NULL,
                gone INTEGER NOT NULL DEFAULT 0
            )"""
        )
        // one row for each member a group message still has to reach
        db.execSQL(
            """CREATE TABLE frames (
                frame_id TEXT PRIMARY KEY,
                msg_id TEXT NOT NULL,
                peer TEXT NOT NULL,
                body TEXT NOT NULL,
                time INTEGER NOT NULL,
                status INTEGER NOT NULL DEFAULT 0
            )"""
        )
    }

    // ---- groups ------------------------------------------------------------------------------

    class Frame(val id: String, val peer: String, val body: String, val time: Long)

    suspend fun putGroup(g: GroupInfo) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("id", g.id)
            put("name", g.name)
            put("members", g.members.joinToString(","))
            put("admin", g.admin)
            put("gone", if (g.left) 1 else 0)
        }
        writableDatabase.insertWithOnConflict("group_info", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        changes.tryEmit(Unit)
    }

    suspend fun group(id: String): GroupInfo? = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT id, name, members, admin, gone FROM group_info WHERE id = ?", arrayOf(id)
        ).use { c ->
            if (!c.moveToFirst()) null
            else GroupInfo(
                c.getString(0), c.getString(1), c.getString(2).split(",").filter { it.isNotEmpty() },
                c.getString(3), c.getInt(4) == 1
            )
        }
    }

    suspend fun queueFrame(frameId: String, msgId: String, peer: String, body: String) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("frame_id", frameId)
            put("msg_id", msgId)
            put("peer", peer)
            put("body", body)
            put("time", System.currentTimeMillis())
        }
        writableDatabase.insert("frames", null, values)
    }

    suspend fun pendingFrames(): List<Frame> = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT frame_id, peer, body, time FROM frames WHERE status = 0 ORDER BY time LIMIT 500", null
        ).use { c ->
            buildList { while (c.moveToNext()) add(Frame(c.getString(0), c.getString(1), c.getString(2), c.getLong(3))) }
        }
    }

    /** The server said something about one frame. Returns false if the id is not a group frame. */
    suspend fun frameStatus(frameId: String, status: Int): Boolean = withContext(Dispatchers.IO) {
        val db = writableDatabase
        val msgId = db.rawQuery("SELECT msg_id FROM frames WHERE frame_id = ?", arrayOf(frameId)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: return@withContext false
        db.execSQL(
            "UPDATE frames SET status = ? WHERE frame_id = ? AND status >= 0 AND (status < ? OR ? < 0)",
            arrayOf<Any?>(status, frameId, status, status)
        )
        if (msgId.isEmpty()) {
            // a change to the group itself: finished once the server has it
            db.execSQL("DELETE FROM frames WHERE frame_id = ? AND status <> 0", arrayOf<Any?>(frameId))
        } else {
            // the message shows the step that every member has reached
            val lowest = db.rawQuery(
                "SELECT MIN(status) FROM frames WHERE msg_id = ? AND status >= 0", arrayOf(msgId)
            ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else -1 }
            if (lowest > 0) setMessageStatus(msgId, lowest)
            else if (lowest < 0) markFailed(msgId)
        }
        true
    }

    // ---- call history ------------------------------------------------------------------------

    suspend fun addCall(call: CallRow) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("id", call.id)
            put("peer", call.peerId)
            put("name", call.name)
            put("outgoing", if (call.outgoing) 1 else 0)
            put("answered", if (call.answered) 1 else 0)
            put("time", call.time)
            put("seconds", call.seconds)
        }
        writableDatabase.insertWithOnConflict("calls", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        changes.tryEmit(Unit)
    }

    suspend fun recentCalls(limit: Int = 100): List<CallRow> = calls("in_log = 1", emptyArray(), limit)

    /**
     * Removes calls from the Calls tab. A call is also shown inside its chat, so it is only erased for good
     * once it is gone from both places (the same way deleting a chat keeps its calls in the Calls tab).
     */
    suspend fun deleteCalls(ids: Collection<String>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val db = writableDatabase
        db.execSQL("UPDATE calls SET in_log = 0 WHERE id IN (${placeholders(ids)})", arrayOf<Any?>(*ids.toTypedArray()))
        db.execSQL("DELETE FROM calls WHERE in_log = 0 AND in_chat = 0")
        changes.tryEmit(Unit)
    }

    /** "Clear call history": empties the Calls tab (the calls shown inside chats stay). */
    suspend fun clearCallLog() = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.execSQL("UPDATE calls SET in_log = 0")
        db.execSQL("DELETE FROM calls WHERE in_log = 0 AND in_chat = 0")
        changes.tryEmit(Unit)
    }

    /** The calls to show inside one chat. */
    suspend fun chatCalls(peerId: String): List<CallRow> = calls("peer = ? AND in_chat = 1", arrayOf(peerId), 200)

    private suspend fun calls(where: String, args: Array<String>, limit: Int) = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT id, peer, name, outgoing, answered, time, seconds FROM calls WHERE $where ORDER BY time DESC LIMIT $limit",
            args
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        CallRow(
                            c.getString(0), c.getString(1), c.getString(2), c.getInt(3) == 1,
                            c.getInt(4) == 1, c.getLong(5), c.getInt(6)
                        )
                    )
                }
            }
        }
    }

    // ---- files -------------------------------------------------------------------------------

    suspend fun putFile(f: FileRow) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("msg_id", f.id)
            put("peer", f.peerId)
            put("outgoing", if (f.outgoing) 1 else 0)
            put("size", f.size)
            put("path", f.path)
            put("state", f.state)
            put("accepted", if (f.accepted) 1 else 0)
        }
        writableDatabase.insertWithOnConflict("files", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        changes.tryEmit(Unit)
    }

    private fun queryFiles(where: String, args: Array<String>): List<FileRow> =
        readableDatabase.rawQuery(
            "SELECT msg_id, peer, outgoing, size, path, state, accepted FROM files WHERE $where", args
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        FileRow(
                            c.getString(0), c.getString(1), c.getInt(2) == 1, c.getLong(3),
                            c.getString(4), c.getInt(5), c.getInt(6) == 1
                        )
                    )
                }
            }
        }

    suspend fun file(id: String): FileRow? = withContext(Dispatchers.IO) {
        queryFiles("msg_id = ?", arrayOf(id)).firstOrNull()
    }

    suspend fun filesOf(chatId: String): Map<String, FileRow> = withContext(Dispatchers.IO) {
        queryFiles("peer = ?", arrayOf(chatId)).associateBy { it.id }
    }

    suspend fun waitingFiles(peerId: String? = null): List<FileRow> = withContext(Dispatchers.IO) {
        if (peerId == null) queryFiles("state = 0", emptyArray())
        else queryFiles("state = 0 AND peer = ?", arrayOf(peerId))
    }

    suspend fun setFileState(id: String, state: Int) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL("UPDATE files SET state = ? WHERE msg_id = ?", arrayOf<Any?>(state, id))
        changes.tryEmit(Unit)
    }

    suspend fun acceptFile(id: String) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL("UPDATE files SET accepted = 1 WHERE msg_id = ?", arrayOf<Any?>(id))
        changes.tryEmit(Unit)
    }

    /** Have you ever written to this person? */
    suspend fun hasSentTo(chatId: String): Boolean = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT 1 FROM messages WHERE chat_id = ? AND mine = 1 LIMIT 1", arrayOf(chatId)
        ).use { it.moveToFirst() }
    }

    /** Removes the files (from storage too) that match. */
    private fun dropFiles(where: String, args: Array<String> = emptyArray()) {
        queryFiles(where, args).forEach {
            FileTransfers.cancel(it.id)
            File(it.path).parentFile?.deleteRecursively()
        }
        writableDatabase.delete("files", where, args)
    }

    // ---- reading (always a small page) -------------------------------------------------------

    /** Pinned chats first, then the newest. Archived chats are included (the screen separates them). */
    suspend fun recentChats(limit: Int = 100): List<ChatRow> = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT chat_id, name, last_message, last_time, unread, pinned, muted, archived FROM chats " +
                "ORDER BY pinned DESC, last_time DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        ChatRow(
                            chatId = c.getString(0),
                            name = c.getString(1),
                            lastMessage = c.getString(2),
                            lastTime = c.getLong(3),
                            unread = c.getInt(4),
                            pinned = c.getInt(5) == 1,
                            muted = c.getInt(6) == 1,
                            archived = c.getInt(7) == 1
                        )
                    )
                }
            }
        }
    }

    /** Newest first. Pass the time of the oldest message already shown to load the page before it. */
    suspend fun messagesPage(
        chatId: String,
        beforeTime: Long = Long.MAX_VALUE,
        limit: Int = 30
    ): List<MessageRow> = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT $MESSAGE_COLUMNS FROM messages WHERE chat_id = ? AND time < ? ORDER BY time DESC LIMIT ?",
            arrayOf(chatId, beforeTime.toString(), limit.toString())
        ).use { c ->
            buildList { while (c.moveToNext()) add(readMessage(c)) }
        }
    }

    suspend fun chatCount(): Int = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM chats", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    /** How much phone storage the chat database uses (for Settings later). */
    fun sizeBytes(): Long = appContext.getDatabasePath("emaindi.db").length()

    // ---- writing ---------------------------------------------------------------------------

    /** Saves a sent or received message and updates its chat line. Saving the same id twice is harmless. */
    suspend fun saveMessage(message: MessageRow, chatName: String = "") = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("id", message.id)
                put("chat_id", message.chatId)
                put("sender", message.sender)
                put("body", message.body)
                put("time", message.time)
                put("mine", if (message.mine) 1 else 0)
                put("status", message.status)
                put("reply_id", message.replyId)
                put("reply_from", message.replyFrom)
                put("reply_text", message.replyText)
                put("starred", if (message.starred) 1 else 0)
                put("deleted", if (message.deleted) 1 else 0)
                put("forwarded", if (message.forwarded) 1 else 0)
            }
            val inserted =
                db.insertWithOnConflict("messages", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
            if (inserted) {
                db.execSQL(
                    "INSERT OR IGNORE INTO chats(chat_id, name) VALUES(?, ?)",
                    arrayOf<Any?>(message.chatId, chatName)
                )
                if (chatName.isNotBlank()) {
                    db.execSQL(
                        "UPDATE chats SET name = ? WHERE chat_id = ? AND name = ''",
                        arrayOf<Any?>(chatName, message.chatId)
                    )
                }
                db.execSQL(
                    "UPDATE chats SET last_message = ?, last_time = ? WHERE chat_id = ? AND last_time <= ?",
                    arrayOf<Any?>(Attach.label(message.body), message.time, message.chatId, message.time)
                )
                if (!message.mine) {
                    db.execSQL(
                        "UPDATE chats SET unread = unread + 1 WHERE chat_id = ?",
                        arrayOf<Any?>(message.chatId)
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changes.tryEmit(Unit)
    }

    suspend fun markRead(chatId: String) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL("UPDATE chats SET unread = 0 WHERE chat_id = ?", arrayOf<Any?>(chatId))
        changes.tryEmit(Unit)
    }

    /** A message's status only ever goes up (sending -> sent -> delivered -> read). */
    suspend fun setMessageStatus(messageId: String, status: Int) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL(
            "UPDATE messages SET status = ? WHERE id = ? AND mine = 1 AND status >= 0 AND status < ?",
            arrayOf<Any?>(status, messageId, status)
        )
        changes.tryEmit(Unit)
    }

    /** The server refused a message (for example the number has no account). */
    suspend fun markFailed(messageId: String) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL(
            "UPDATE messages SET status = -1 WHERE id = ? AND mine = 1 AND status = 0",
            arrayOf<Any?>(messageId)
        )
        changes.tryEmit(Unit)
    }

    /** Messages written while offline that still have to be sent. */
    suspend fun pendingOutgoing(limit: Int = 200): List<MessageRow> = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT $MESSAGE_COLUMNS FROM messages WHERE mine = 1 AND status = 0 AND deleted = 0 AND chat_id NOT LIKE 'g:%' " +
                "ORDER BY time ASC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            buildList { while (c.moveToNext()) add(readMessage(c)) }
        }
    }

    suspend fun chatName(chatId: String): String = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT name FROM chats WHERE chat_id = ?", arrayOf(chatId)).use { c ->
            if (c.moveToFirst()) c.getString(0) else ""
        }
    }

    /** Ids of received messages that have not been reported as read yet. */
    suspend fun unreadIncomingIds(chatId: String): List<String> = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT id FROM messages WHERE chat_id = ? AND mine = 0 AND status < 3 ORDER BY time ASC LIMIT 200",
            arrayOf(chatId)
        ).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
    }

    suspend fun markIncomingRead(chatId: String) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.execSQL("UPDATE messages SET status = 3 WHERE chat_id = ? AND mine = 0 AND status < 3", arrayOf<Any?>(chatId))
        db.execSQL("UPDATE chats SET unread = 0 WHERE chat_id = ?", arrayOf<Any?>(chatId))
        changes.tryEmit(Unit)
    }

    // ---- actions on messages (long press in a chat) ------------------------------------------

    suspend fun setStarred(ids: Collection<String>, starred: Boolean) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        writableDatabase.execSQL(
            "UPDATE messages SET starred = ? WHERE id IN (${placeholders(ids)})",
            arrayOf<Any?>(if (starred) 1 else 0, *ids.toTypedArray())
        )
        changes.tryEmit(Unit)
    }

    /** "Delete for me": the messages disappear from this phone only. */
    suspend fun deleteMessagesForMe(chatId: String, ids: Collection<String>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val db = writableDatabase
        dropFiles("msg_id IN (${placeholders(ids)})", ids.toTypedArray())
        db.delete("frames", "msg_id IN (${placeholders(ids)})", ids.toTypedArray())
        db.execSQL("DELETE FROM messages WHERE id IN (${placeholders(ids)})", arrayOf<Any?>(*ids.toTypedArray()))
        refreshPreview(db, chatId)
        changes.tryEmit(Unit)
    }

    /**
     * "Delete for everyone": the text is wiped and the bubble shows "This message was deleted".
     * [onlyFromSender]: for a delete that arrived from the other person, only their own messages can be removed.
     */
    suspend fun markDeletedForEveryone(messageId: String, onlyFromSender: String? = null) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        val chatId = db.rawQuery("SELECT chat_id, sender FROM messages WHERE id = ?", arrayOf(messageId)).use { c ->
            if (!c.moveToFirst()) return@withContext
            if (onlyFromSender != null && c.getString(1) != onlyFromSender) return@withContext
            c.getString(0)
        }
        dropFiles("msg_id = ?", arrayOf(messageId))
        db.delete("frames", "msg_id = ?", arrayOf(messageId))   // the queued copies hold the text
        db.execSQL(
            "UPDATE messages SET deleted = 1, body = '', reply_id = '', reply_text = '', starred = 0 WHERE id = ?",
            arrayOf<Any?>(messageId)
        )
        refreshPreview(db, chatId)
        changes.tryEmit(Unit)
    }

    suspend fun starredMessages(limit: Int = 200): List<StarredRow> = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT m.id, m.chat_id, m.sender, m.body, m.time, m.mine, m.status, m.reply_id, m.reply_from, " +
                "m.reply_text, m.starred, m.deleted, m.forwarded, COALESCE(c.name, '') " +
                "FROM messages m LEFT JOIN chats c ON c.chat_id = m.chat_id " +
                "WHERE m.starred = 1 ORDER BY m.time DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            buildList { while (c.moveToNext()) add(StarredRow(readMessage(c), c.getString(13))) }
        }
    }

    /** The chat list line shows the newest message that is still there. */
    private fun refreshPreview(db: SQLiteDatabase, chatId: String) {
        db.rawQuery(
            "SELECT body, time, deleted FROM messages WHERE chat_id = ? ORDER BY time DESC LIMIT 1",
            arrayOf(chatId)
        ).use { c ->
            if (c.moveToFirst()) {
                val text = if (c.getInt(2) == 1) "This message was deleted" else Attach.label(c.getString(0))
                db.execSQL(
                    "UPDATE chats SET last_message = ?, last_time = ? WHERE chat_id = ?",
                    arrayOf<Any?>(text, c.getLong(1), chatId)
                )
            } else {
                db.execSQL("UPDATE chats SET last_message = '' WHERE chat_id = ?", arrayOf<Any?>(chatId))
            }
        }
    }

    private fun readMessage(c: android.database.Cursor) = MessageRow(
        id = c.getString(0),
        chatId = c.getString(1),
        sender = c.getString(2),
        body = c.getString(3),
        time = c.getLong(4),
        mine = c.getInt(5) == 1,
        status = c.getInt(6),
        replyId = c.getString(7),
        replyFrom = c.getString(8),
        replyText = c.getString(9),
        starred = c.getInt(10) == 1,
        deleted = c.getInt(11) == 1,
        forwarded = c.getInt(12) == 1
    )

    // ---- actions on chats (long press on Home) -----------------------------------------------

    private fun placeholders(ids: Collection<String>) = ids.joinToString(",") { "?" }

    suspend fun setPinned(ids: Collection<String>, pinned: Boolean) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        writableDatabase.execSQL(
            "UPDATE chats SET pinned = ? WHERE chat_id IN (${placeholders(ids)})",
            arrayOf<Any?>(if (pinned) 1 else 0, *ids.toTypedArray())
        )
        changes.tryEmit(Unit)
    }

    suspend fun setMuted(ids: Collection<String>, muted: Boolean) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        writableDatabase.execSQL(
            "UPDATE chats SET muted = ? WHERE chat_id IN (${placeholders(ids)})",
            arrayOf<Any?>(if (muted) 1 else 0, *ids.toTypedArray())
        )
        changes.tryEmit(Unit)
    }

    /** Archiving also un-pins the chat. */
    suspend fun setArchived(ids: Collection<String>, archived: Boolean) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        writableDatabase.execSQL(
            "UPDATE chats SET archived = ?, pinned = CASE WHEN ? = 1 THEN 0 ELSE pinned END " +
                "WHERE chat_id IN (${placeholders(ids)})",
            arrayOf<Any?>(if (archived) 1 else 0, if (archived) 1 else 0, *ids.toTypedArray())
        )
        changes.tryEmit(Unit)
    }

    /** Removes the chats and all their messages from this phone. */
    suspend fun deleteChats(ids: Collection<String>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        val db = writableDatabase
        dropFiles("peer IN (${placeholders(ids)})", ids.toTypedArray())
        db.execSQL("UPDATE calls SET in_chat = 0 WHERE peer IN (${placeholders(ids)})", arrayOf<Any?>(*ids.toTypedArray()))
        db.execSQL("DELETE FROM calls WHERE in_log = 0 AND in_chat = 0")
        db.execSQL(
            "DELETE FROM frames WHERE msg_id IN (SELECT id FROM messages WHERE chat_id IN (${placeholders(ids)}))",
            arrayOf<Any?>(*ids.toTypedArray())
        )
        db.beginTransaction()
        try {
            val marks = placeholders(ids)
            val args = arrayOf<Any?>(*ids.toTypedArray())
            db.execSQL("DELETE FROM messages WHERE chat_id IN ($marks)", args)
            db.execSQL("DELETE FROM chats WHERE chat_id IN ($marks)", args)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changes.tryEmit(Unit)
    }

    /** The name from the person's profile changed: show the new one. */
    suspend fun updateChatName(chatId: String, name: String) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL(
            "UPDATE chats SET name = ? WHERE chat_id = ? AND name <> ?",
            arrayOf<Any?>(name, chatId, name)
        )
        changes.tryEmit(Unit)
    }

    suspend fun isMuted(chatId: String): Boolean = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT muted FROM chats WHERE chat_id = ?", arrayOf(chatId)).use { c ->
            c.moveToFirst() && c.getInt(0) == 1
        }
    }

    /** Removes the messages of one chat from this phone but keeps the chat in the list. */
    suspend fun clearMessages(chatId: String) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        dropFiles("peer = ?", arrayOf(chatId))
        db.execSQL("UPDATE calls SET in_chat = 0 WHERE peer = ?", arrayOf<Any?>(chatId))
        db.execSQL("DELETE FROM calls WHERE in_log = 0 AND in_chat = 0")
        db.execSQL("DELETE FROM frames WHERE msg_id IN (SELECT id FROM messages WHERE chat_id = ?)", arrayOf<Any?>(chatId))
        db.execSQL("DELETE FROM messages WHERE chat_id = ?", arrayOf<Any?>(chatId))
        db.execSQL("UPDATE chats SET last_message = '', unread = 0 WHERE chat_id = ?", arrayOf<Any?>(chatId))
        changes.tryEmit(Unit)
    }

    /** Wipes everything on this phone (used when signing out). */
    suspend fun clearAll() = withContext(Dispatchers.IO) {
        val db = writableDatabase
        dropFiles("1")
        db.execSQL("DELETE FROM messages")
        db.execSQL("DELETE FROM calls")
        db.execSQL("DELETE FROM group_info")
        db.execSQL("DELETE FROM frames")
        db.execSQL("DELETE FROM chats")
        changes.tryEmit(Unit)
    }

    companion object {
        private const val MESSAGE_COLUMNS =
            "id, chat_id, sender, body, time, mine, status, reply_id, reply_from, reply_text, starred, deleted, forwarded"
        private const val VERSION = 7

        @Volatile
        private var instance: LocalDb? = null

        fun get(context: Context): LocalDb =
            instance ?: synchronized(this) {
                instance ?: LocalDb(context.applicationContext).also { instance = it }
            }
    }
}
