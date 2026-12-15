package com.tohnna.emaindi

import android.content.Context
import com.google.firebase.auth.FirebaseAuth

/**
 * Remembers which account is signed in on this phone, so a push that wakes a closed app can still be
 * matched to the right person even if Firebase has not finished loading the signed-in user yet.
 */
object PushAccount {
    private const val PREFS = "push_account"
    private const val KEY = "uid"

    fun save(context: Context, uid: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, uid).apply()
    }

    /** Call when the person signs out. */
    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY).apply()
    }

    /** The signed-in account (phone number), or null if nobody is signed in. */
    fun current(context: Context): String? =
        FirebaseAuth.getInstance().currentUser?.uid
            ?: context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, null)
}
