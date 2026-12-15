package com.tohnna.emaindi

import org.json.JSONObject

/** What a file message says about its file. [kind]: image, video, voice or file. */
data class FileMeta(val name: String, val mime: String, val size: Long, val kind: String, val seconds: Int = 0)

/**
 * A file message is an ordinary text message with a short description of the file inside, so the server
 * stores, delivers, deletes and notifies it like any other message. The file itself never goes to the
 * server: it travels phone to phone (see FileTransfers).
 */
object Attach {
    private const val PREFIX = "emfile:"

    fun encode(m: FileMeta): String = PREFIX + JSONObject()
        .put("name", m.name).put("mime", m.mime).put("size", m.size)
        .put("kind", m.kind).put("sec", m.seconds)

    /** A grey line in a group chat ("You left the group"). Only this phone writes these. */
    const val NOTICE = "emsys:"

    /** Text typed by a person can never pass as one of the app's own special messages. */
    fun plain(text: String): String {
        var t = text.trim()
        while (t.startsWith(PREFIX) || t.startsWith(NOTICE) || t.startsWith(Groups.PREFIX)) {
            t = t.substringAfter(':').trim()
        }
        return t
    }

    fun isFile(body: String): Boolean = body.startsWith(PREFIX)

    fun parse(body: String): FileMeta? {
        if (!isFile(body)) return null
        return try {
            val j = JSONObject(body.removePrefix(PREFIX))
            FileMeta(
                name = TransferRules.safeName(j.getString("name")),
                mime = j.optString("mime", "application/octet-stream"),
                size = j.getLong("size"),
                kind = j.optString("kind", "file"),
                seconds = j.optInt("sec")
            ).takeIf { it.size > 0 && it.size <= TransferRules.ONLINE_LIMIT }
        } catch (e: Exception) {
            null
        }
    }

    /** The words to show in the chat list, notifications, replies and copies. */
    fun label(body: String): String {
        if (body.startsWith(NOTICE)) return body.removePrefix(NOTICE)
        if (body.startsWith(Groups.PREFIX)) return Groups.parse(body)?.text ?: "Group message"
        if (!isFile(body)) return body
        val m = parse(body) ?: return "📎 File"
        return when (m.kind) {
            "image" -> "📷 Photo"
            "video" -> "🎥 Video"
            "voice" -> "🎤 Voice message"
            else -> "📎 ${m.name}"
        }
    }
}
