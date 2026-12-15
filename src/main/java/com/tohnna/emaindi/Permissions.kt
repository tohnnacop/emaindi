package com.tohnna.emaindi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** The things emaindi asks the phone for, in one list. */
object AppPermissions {

    class Item(
        val title: String,
        val why: String,
        val comingSoon: Boolean,
        val permissions: List<String>      // empty = nothing to ask on this phone
    )

    fun items(): List<Item> = listOf(
        Item(
            title = "Notifications",
            why = "Get an alert when a message arrives.",
            comingSoon = true,
            permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                listOf(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                emptyList()       // older phones allow notifications without asking
            }
        ),
        Item(
            title = "Camera",
            why = "Scan QR codes to add friends and to log in on a computer.",
            comingSoon = false,
            permissions = listOf(Manifest.permission.CAMERA)
        ),
        Item(
            title = "Microphone",
            why = "Record voice messages and make calls.",
            comingSoon = true,
            permissions = listOf(Manifest.permission.RECORD_AUDIO)
        ),
        Item(
            title = "Contacts",
            why = "Find friends who already use emaindi.",
            comingSoon = true,
            permissions = listOf(Manifest.permission.READ_CONTACTS)
        ),
        Item(
            title = "Location",
            why = "Share where you are in a chat.",
            comingSoon = true,
            permissions = listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        ),
        Item(
            title = "Music and audio",
            why = "Send audio files from your phone.",
            comingSoon = true,
            permissions = listOf(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.READ_MEDIA_AUDIO
                } else {
                    Manifest.permission.READ_EXTERNAL_STORAGE
                }
            )
        )
    )

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** Location counts as allowed if either exact or approximate is allowed. */
    fun isAllowed(context: Context, item: Item): Boolean =
        item.permissions.isEmpty() || item.permissions.any { granted(context, it) }

    /** Permissions this installed build does not contain at all (the manifest was not updated or not reinstalled). */
    fun notDeclared(context: Context): List<Item> {
        val pm = context.packageManager
        val info = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            }
        } catch (e: Exception) {
            return emptyList()
        }
        val declared = info.requestedPermissions?.toSet().orEmpty()
        return items().filter { item -> item.permissions.isNotEmpty() && item.permissions.none { it in declared } }
    }

    /** Everything still to be asked, for one single request. */
    fun missing(context: Context): List<String> =
        items().filterNot { isAllowed(context, it) }.flatMap { it.permissions }.distinct()

    fun allowedCount(context: Context): Int = items().count { isAllowed(context, it) }
}

/** Remembers that the "Allow permissions" screen has been shown, so it appears only once. */
object PermissionPrefs {
    private const val PREFS = "settings"
    private const val KEY = "permissions_offered"

    fun offered(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setOffered(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY, true).apply()
    }
}
