package com.tohnna.emaindi

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A group as this phone knows it. */
data class GroupInfo(
    val id: String,
    val name: String,
    val members: List<String>,     // phone numbers, yours included
    val admin: String,
    val left: Boolean = false
)

/** What one group message carries. [type]: msg, info (created or changed), leave, del. */
class GroupEnvelope(
    val type: String,
    val gid: String,
    val name: String,
    val members: List<String>,
    val admin: String,
    val mid: String,
    val text: String,
    val replyId: String,
    val replyFrom: String,
    val replyText: String,
    val forwarded: Boolean
)

/**
 * Groups work with the server as it is: each group message is an ordinary message sent to every member,
 * with the group's details inside. Only the admin can change the members.
 */
object Groups {
    const val PREFIX = "emgroup:"
    const val MAX_MEMBERS = 32

    fun isGroup(chatId: String) = chatId.startsWith("g:")

    private fun me() = FirebaseAuth.getInstance().currentUser?.uid

    private fun encode(
        type: String, g: GroupInfo, mid: String = "", text: String = "",
        reply: MessageRow? = null, forwarded: Boolean = false
    ): String {
        val j = JSONObject().put("type", type).put("gid", g.id).put("name", g.name)
            .put("m", JSONArray(g.members)).put("a", g.admin).put("mid", mid).put("text", text)
        if (reply != null) {
            j.put("rid", reply.id).put("rfrom", reply.sender)
                .put("rtext", if (reply.deleted) "This message was deleted" else Attach.label(reply.body).take(120))
        }
        if (forwarded) j.put("fwd", true)
        return PREFIX + j
    }

    fun parse(body: String): GroupEnvelope? {
        if (!body.startsWith(PREFIX)) return null
        return try {
            val j = JSONObject(body.removePrefix(PREFIX))
            val gid = j.getString("gid")
            val array = j.getJSONArray("m")
            val members = (0 until array.length()).map { array.getString(it) }.distinct()
            if (!gid.startsWith("g:") || !TransferRules.safeId(gid.removePrefix("g:"))) return null
            if (members.size > MAX_MEMBERS || members.any { !AccountIds.AccountIdPattern.matches(it) }) return null
            GroupEnvelope(
                j.getString("type"), gid, j.optString("name").take(60), members, j.optString("a"),
                j.optString("mid"), j.optString("text"), j.optString("rid"), j.optString("rfrom"),
                j.optString("rtext"), j.optBoolean("fwd")
            )
        } catch (e: Exception) {
            null
        }
    }

    // ---- what you do --------------------------------------------------------------------------

    /** Makes a group with you as admin and returns its chat id, or null if you are signed out. */
    suspend fun create(context: Context, name: String, others: List<String>): String? {
        val me = me() ?: return null
        val group = GroupInfo("g:${UUID.randomUUID()}", name.trim().take(60), (listOf(me) + others).distinct(), me)
        val db = LocalDb.get(context)
        db.putGroup(group)
        notice(db, group.id, group.name, "You created this group")
        broadcast(db, group.members - me, encode("info", group))
        return group.id
    }

    suspend fun send(context: Context, gid: String, text: String, reply: MessageRow?, forwarded: Boolean) {
        val me = me() ?: return
        val db = LocalDb.get(context)
        val group = db.group(gid) ?: return
        if (group.left) return
        val mid = UUID.randomUUID().toString()
        val others = group.members - me
        db.saveMessage(
            MessageRow(
                id = mid, chatId = gid, sender = me, body = text, time = System.currentTimeMillis(), mine = true,
                status = if (others.isEmpty()) 2 else 0,
                replyId = reply?.id.orEmpty(),
                replyFrom = reply?.sender.orEmpty(),
                replyText = reply?.let { Attach.label(it.body).take(120) }.orEmpty(),
                forwarded = forwarded
            ),
            chatName = group.name
        )
        broadcast(db, others, encode("msg", group, mid, text, reply, forwarded), mid)
    }

    suspend fun deleteForEveryone(context: Context, gid: String, mid: String): Boolean {
        val me = me() ?: return false
        val db = LocalDb.get(context)
        val group = db.group(gid) ?: return false
        if (ChatClient.state.value != Connection.Online) return false
        db.markDeletedForEveryone(mid)
        broadcast(db, group.members - me, encode("del", group, mid))
        return true
    }

    /** Admin only: add or remove people. */
    suspend fun setMembers(context: Context, gid: String, members: List<String>): Boolean {
        val me = me() ?: return false
        val db = LocalDb.get(context)
        val old = db.group(gid) ?: return false
        if (old.admin != me || old.left || members.size > MAX_MEMBERS) return false
        val group = old.copy(members = members.distinct())
        db.putGroup(group)
        notice(db, gid, group.name, "You changed the group members")
        // people who were removed are told too
        broadcast(db, (old.members + group.members).distinct() - me, encode("info", group))
        return true
    }

    suspend fun leave(context: Context, gid: String) {
        val me = me() ?: return
        val db = LocalDb.get(context)
        val group = db.group(gid) ?: return
        if (group.left) return
        db.putGroup(group.copy(members = group.members - me, left = true))
        notice(db, gid, group.name, "You left the group")
        broadcast(db, group.members - me, encode("leave", group))
    }

    private suspend fun broadcast(db: LocalDb, to: List<String>, body: String, mid: String = "") {
        to.forEach { db.queueFrame(UUID.randomUUID().toString(), mid, it, body) }
        ChatClient.flushGroupFrames()
    }

    /** A grey line in the middle of the chat. */
    private suspend fun notice(db: LocalDb, gid: String, name: String, text: String) {
        db.saveMessage(
            MessageRow(
                id = UUID.randomUUID().toString(), chatId = gid, sender = "", body = Attach.NOTICE + text,
                time = System.currentTimeMillis(), mine = true, status = 3
            ),
            chatName = name
        )
    }

    // ---- what arrives ---------------------------------------------------------------------------

    /** Returns true if a new message to read was saved. */
    suspend fun receive(context: Context, from: String, e: GroupEnvelope, time: Long): Boolean {
        val me = me() ?: return false
        val db = LocalDb.get(context)
        var group = db.group(e.gid)
        if (group == null) {
            // first we hear of it: both the sender and you must be in it
            if (from !in e.members || me !in e.members || e.admin !in e.members) return false
            group = GroupInfo(e.gid, e.name, e.members, e.admin)
            db.putGroup(group)
            notice(db, group.id, group.name, "You were added to this group")
        }
        when (e.type) {
            "info" -> if (from == group.admin) {
                val changed = group.members.toSet() != e.members.toSet()
                val next = group.copy(name = e.name, members = e.members, left = me !in e.members)
                db.putGroup(next)
                db.updateChatName(next.id, next.name)
                if (next.left && !group.left) notice(db, next.id, next.name, "You were removed from the group")
                else if (changed) notice(db, next.id, next.name, "The group members changed")
            }
            "leave" -> if (from in group.members) {
                val rest = group.members - from
                // if the admin leaves, the next member takes over (the same on every phone)
                val admin = if (from == group.admin) rest.firstOrNull().orEmpty() else group.admin
                db.putGroup(group.copy(members = rest, admin = admin))
                notice(db, group.id, group.name, "${db.chatName(from).ifBlank { AccountIds.pretty(from) }} left")
            }
            "del" -> db.markDeletedForEveryone(e.mid, onlyFromSender = from)
            "msg" -> if (!group.left && from in group.members && TransferRules.safeId(e.mid)) {
                db.saveMessage(
                    MessageRow(
                        id = e.mid, chatId = group.id, sender = from,
                        // a member's text is always shown as plain text
                        body = Attach.plain(e.text), time = time, mine = false,
                        replyId = e.replyId, replyFrom = e.replyFrom, replyText = e.replyText,
                        forwarded = e.forwarded
                    ),
                    chatName = group.name
                )
                return true
            }
        }
        return false
    }
}
