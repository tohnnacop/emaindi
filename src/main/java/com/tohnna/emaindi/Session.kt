package com.tohnna.emaindi

import android.util.Log
import com.google.firebase.auth.FirebaseAuth

/**
 * Keeps the person signed in.
 *
 * Our server sends a Firebase "custom token" whose user id (uid) is the phone number.
 * Firebase stores the signed-in user on the phone and renews it by itself,
 * so the app stays signed in after it is closed, until the person signs out.
 */
object Session {

    /** The signed-in person's phone number (the uid), or null if nobody is signed in. */
    fun currentPhone(): String? = FirebaseAuth.getInstance().currentUser?.uid

    /** Signs in to Firebase with the token from our server. [onDone] gets true on success. */
    fun signIn(customToken: String, onDone: (Boolean) -> Unit) {
        FirebaseAuth.getInstance()
            .signInWithCustomToken(customToken)
            .addOnSuccessListener { onDone(true) }
            .addOnFailureListener { e ->
                Log.w("Session", "Firebase sign-in failed", e)
                onDone(false)
            }
    }

    fun signOut() {
        FirebaseAuth.getInstance().signOut()
    }
}
