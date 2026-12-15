package com.tohnna.emaindi

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class PeerInfo(val name: String, val bio: String)

/**
 * Other people's profile pictures and bios.
 *
 * Memory rules: a picture is only about 10 KB on disk; at most 30 are kept in memory at once
 * (the least recently used one is dropped first); nothing is downloaded just by opening the app.
 * A person's profile is refreshed only when you open their chat or contact info.
 */
object PeerProfiles {

    /** Changes whenever a picture changes, so screens redraw it. */
    var version by mutableIntStateOf(0)
        private set

    private val memory = LruCache<String, ImageBitmap>(30)
    private val bios = ConcurrentHashMap<String, String>()

    private fun file(context: Context, peerId: String): File {
        val dir = File(context.filesDir, "peer_photos").apply { mkdirs() }
        return File(dir, peerId.filter { it.isDigit() } + ".jpg")
    }

    /** The saved picture of this person, or null (then the coloured initials are shown). */
    fun photo(context: Context, peerId: String): ImageBitmap? {
        if (Groups.isGroup(peerId)) return null
        memory.get(peerId)?.let { return it }
        val f = file(context, peerId)
        if (!f.exists()) return null
        val bitmap = BitmapFactory.decodeFile(f.path)?.asImageBitmap() ?: return null
        memory.put(peerId, bitmap)
        return bitmap
    }

    /** The last bio we read for this person (empty if we have not read it yet). */
    fun cachedBio(peerId: String): String = bios[peerId].orEmpty()

    /** Reads the person's public profile, saves the picture and returns their name and bio. Null when offline. */
    suspend fun refresh(context: Context, peerId: String): PeerInfo? {
        val remote = ProfileStore.fetchProfile(peerId) ?: return null
        withContext(Dispatchers.IO) { storePhoto(context, peerId, remote.photo) }
        bios[peerId] = remote.bio
        version++
        return PeerInfo(remote.name, remote.bio)
    }

    private fun storePhoto(context: Context, peerId: String, base64: String) {
        val f = file(context, peerId)
        if (base64.isEmpty()) {
            f.delete()                      // they removed their picture
            memory.remove(peerId)
            return
        }
        try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            f.writeBytes(bytes)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { memory.put(peerId, it.asImageBitmap()) }
        } catch (e: Exception) {
            // a damaged picture is simply not shown
        }
    }

    /** Removes everything (when signing out). */
    fun clearAll(context: Context) {
        File(context.filesDir, "peer_photos").deleteRecursively()
        memory.evictAll()
        bios.clear()
        version++
    }
}
