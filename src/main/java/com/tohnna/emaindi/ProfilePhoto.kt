package com.tohnna.emaindi

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import java.io.ByteArrayOutputStream
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The person's profile picture, kept on this phone as a small 256 x 256 picture (about 20 KB),
 * so it never uses much memory or storage. (Sharing it with friends comes in a later step.)
 */
object ProfilePhoto {
    private const val FILE = "profile.jpg"
    private const val SIZE = 256

    /** Changes every time the picture changes, so screens redraw it. */
    var version by mutableIntStateOf(0)
        private set

    fun load(context: Context): ImageBitmap? {
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return null
        return BitmapFactory.decodeFile(file.path)?.asImageBitmap()
    }

    /** Reads the picked picture, crops it to a square, shrinks it and saves it. */
    suspend fun saveFrom(context: Context, uri: Uri): Boolean {
        val ok = withContext(Dispatchers.IO) {
            try {
                val resolver = context.contentResolver

                // First only measure the picture, so a huge photo is never fully loaded into memory.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                val shortSide = minOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (shortSide / (sample * 2) >= SIZE * 2) sample *= 2

                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                    ?: return@withContext false

                val side = minOf(decoded.width, decoded.height)
                val square = Bitmap.createBitmap(decoded, (decoded.width - side) / 2, (decoded.height - side) / 2, side, side)
                val small = Bitmap.createScaledBitmap(square, SIZE, SIZE, true)
                File(context.filesDir, FILE).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                shareWithOthers(context, small)
                true
            } catch (e: Exception) {
                Log.w("ProfilePhoto", "could not save the picture", e)
                false
            }
        }
        if (ok) version++
        return ok
    }

    fun remove(context: Context) {
        File(context.filesDir, FILE).delete()
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().remove("photo_shared").apply()
        version++
    }

    /** Uploads a small copy (192 x 192, about 10 KB) to the person's public profile so friends can see it. */
    private fun shareWithOthers(context: Context, source: Bitmap) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val thumb = Bitmap.createScaledBitmap(source, 192, 192, true)
        var quality = 78
        var bytes: ByteArray
        do {
            val out = ByteArrayOutputStream()
            thumb.compress(Bitmap.CompressFormat.JPEG, quality, out)
            bytes = out.toByteArray()
            quality -= 12
        } while (bytes.size * 4 / 3 > 36_000 && quality > 20)

        val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("photo_shared", false).apply()
        ProfileStore.savePhoto(uid, Base64.encodeToString(bytes, Base64.NO_WRAP)) { ok ->
            if (ok) prefs.edit().putBoolean("photo_shared", true).apply()
        }
    }

    /** A picture chosen before sharing existed (or an upload that failed) is uploaded now. */
    fun syncIfNeeded(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (prefs.getBoolean("photo_shared", false)) return
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return
        val bitmap = BitmapFactory.decodeFile(file.path) ?: return
        shareWithOthers(context, bitmap)
    }
}
