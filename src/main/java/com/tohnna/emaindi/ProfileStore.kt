package com.tohnna.emaindi

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

sealed interface NameCheck {
    data class Known(val name: String) : NameCheck
    data object Missing : NameCheck      // new account: ask for a name
    data object Failed : NameCheck       // could not check (for example no internet)
}

/** Everything public about a person (their profile in Firestore). [photo] is a small picture as text, or "". */
class RemoteProfile(val name: String, val bio: String, val photo: String)

sealed interface LookupResult {
    data class Found(val name: String) : LookupResult
    data object NotFound : LookupResult
    data object Failed : LookupResult
}

/**
 * Two small records per person in Firestore:
 *  - profiles/{phone}: the public name (anyone signed in can look up one person by their number);
 *  - users/{phone}: the private account (created by our server) where the Gmail address is kept.
 * A copy of the name and Gmail is also kept on the phone, so the app never has to ask again.
 */
object ProfileStore {
    private const val PREFS = "profile"
    private const val KEY_NAME = "name"
    private const val KEY_PHONE = "phone"
    private const val KEY_EMAIL = "email"
    private const val KEY_BIO = "bio"
    private const val KEY_SHOW_ONLINE = "show_online"
    private const val KEY_READ_RECEIPTS = "read_receipts"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The saved name, only if it belongs to this phone number. */
    fun cachedName(context: Context, phone: String): String? {
        val p = prefs(context)
        if (p.getString(KEY_PHONE, null) != phone) return null
        return p.getString(KEY_NAME, null)?.takeIf { it.isNotBlank() }
    }

    fun cachedEmail(context: Context, phone: String): String? {
        val p = prefs(context)
        if (p.getString(KEY_PHONE, null) != phone) return null
        return p.getString(KEY_EMAIL, null)?.takeIf { it.isNotBlank() }
    }

    private fun cacheName(context: Context, phone: String, name: String) {
        prefs(context).edit().putString(KEY_PHONE, phone).putString(KEY_NAME, name).apply()
    }

    private fun cacheEmail(context: Context, phone: String, email: String) {
        prefs(context).edit().putString(KEY_PHONE, phone).putString(KEY_EMAIL, email).apply()
    }

    /** Forget everything saved for this person (when signing out). */
    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }

    // ---- name ---------------------------------------------------------------------------------

    fun checkName(context: Context, phone: String, onDone: (NameCheck) -> Unit) {
        cachedName(context, phone)?.let {
            onDone(NameCheck.Known(it))
            return
        }
        FirebaseFirestore.getInstance().collection("profiles").document(phone).get()
            .addOnSuccessListener { doc ->
                val name = doc.getString("name")?.trim().orEmpty()
                if (name.isNotEmpty()) {
                    cacheName(context, phone, name)
                    onDone(NameCheck.Known(name))
                } else {
                    onDone(NameCheck.Missing)
                }
            }
            .addOnFailureListener { e ->
                Log.w("ProfileStore", "could not read name", e)
                onDone(NameCheck.Failed)
            }
    }

    fun saveName(context: Context, phone: String, name: String, onDone: (Boolean) -> Unit) {
        FirebaseFirestore.getInstance().collection("profiles").document(phone)
            .set(mapOf("name" to name), SetOptions.merge())
            .addOnSuccessListener {
                cacheName(context, phone, name)
                onDone(true)
            }
            .addOnFailureListener { e ->
                Log.w("ProfileStore", "could not save name", e)
                onDone(false)
            }
    }

    /** Looks up someone else by phone number (used after scanning their QR code). */
    fun lookup(phone: String, onDone: (LookupResult) -> Unit) {
        FirebaseFirestore.getInstance().collection("profiles").document(phone).get()
            .addOnSuccessListener { doc ->
                val name = doc.getString("name")?.trim().orEmpty()
                onDone(if (doc.exists()) LookupResult.Found(name) else LookupResult.NotFound)
            }
            .addOnFailureListener { e ->
                Log.w("ProfileStore", "lookup failed", e)
                onDone(LookupResult.Failed)
            }
    }

    /** Same as [lookup], for use inside a coroutine. */
    suspend fun lookupNow(phone: String): LookupResult = suspendCancellableCoroutine { cont ->
        lookup(phone) { result -> if (cont.isActive) cont.resume(result) }
    }

    /** The whole public profile of another person, or null if they have none (or we are offline). */
    suspend fun fetchProfile(phone: String): RemoteProfile? = suspendCancellableCoroutine { cont ->
        FirebaseFirestore.getInstance().collection("profiles").document(phone).get()
            .addOnSuccessListener { doc ->
                val profile = if (doc.exists()) {
                    RemoteProfile(
                        name = doc.getString("name")?.trim().orEmpty(),
                        bio = doc.getString("bio")?.trim().orEmpty(),
                        photo = doc.getString("photo").orEmpty()
                    )
                } else null
                if (cont.isActive) cont.resume(profile)
            }
            .addOnFailureListener { e ->
                Log.w("ProfileStore", "could not read profile", e)
                if (cont.isActive) cont.resume(null)
            }
    }

    /** Uploads the small profile picture (as text) so other people can see it. */
    fun savePhoto(phone: String, photoBase64: String, onDone: (Boolean) -> Unit) {
        FirebaseFirestore.getInstance().collection("profiles").document(phone)
            .set(mapOf("photo" to photoBase64), SetOptions.merge())
            .addOnSuccessListener { onDone(true) }
            .addOnFailureListener { e ->
                Log.w("ProfileStore", "could not save the picture", e)
                onDone(false)
            }
    }

    // ---- about (bio) and privacy switches -----------------------------------------------------

    fun cachedBio(context: Context, phone: String): String =
        if (prefs(context).getString(KEY_PHONE, null) == phone) prefs(context).getString(KEY_BIO, "").orEmpty() else ""

    fun cachedShowOnline(context: Context): Boolean = prefs(context).getBoolean(KEY_SHOW_ONLINE, true)

    fun cachedReadReceipts(context: Context): Boolean = prefs(context).getBoolean(KEY_READ_RECEIPTS, true)

    /** Reads the bio and the two switches from the public profile. [onDone] gets (bio, showOnline, readReceipts). */
    fun loadSettings(context: Context, phone: String, onDone: (String, Boolean, Boolean) -> Unit) {
        FirebaseFirestore.getInstance().collection("profiles").document(phone).get()
            .addOnSuccessListener { doc ->
                val bio = doc.getString("bio").orEmpty()
                val showOnline = doc.getBoolean("showOnline") ?: true
                val readReceipts = doc.getBoolean("readReceipts") ?: true
                prefs(context).edit()
                    .putString(KEY_PHONE, phone)
                    .putString(KEY_BIO, bio)
                    .putBoolean(KEY_SHOW_ONLINE, showOnline)
                    .putBoolean(KEY_READ_RECEIPTS, readReceipts)
                    .apply()
                onDone(bio, showOnline, readReceipts)
            }
            .addOnFailureListener { e -> Log.w("ProfileStore", "could not read settings", e) }
    }

    fun saveBio(context: Context, phone: String, bio: String, onDone: (Boolean) -> Unit) {
        FirebaseFirestore.getInstance().collection("profiles").document(phone)
            .set(mapOf("bio" to bio), SetOptions.merge())
            .addOnSuccessListener {
                prefs(context).edit().putString(KEY_PHONE, phone).putString(KEY_BIO, bio).apply()
                onDone(true)
            }
            .addOnFailureListener { e ->
                Log.w("ProfileStore", "could not save bio", e)
                onDone(false)
            }
    }

    /** The two privacy switches: green online dot and blue ticks (read receipts). */
    fun savePrivacy(context: Context, phone: String, showOnline: Boolean, readReceipts: Boolean, onDone: (Boolean) -> Unit) {
        prefs(context).edit()
            .putBoolean(KEY_SHOW_ONLINE, showOnline)
            .putBoolean(KEY_READ_RECEIPTS, readReceipts)
            .apply()
        FirebaseFirestore.getInstance().collection("profiles").document(phone)
            .set(mapOf("showOnline" to showOnline, "readReceipts" to readReceipts), SetOptions.merge())
            .addOnSuccessListener { onDone(true) }
            .addOnFailureListener { e ->
                Log.w("ProfileStore", "could not save privacy settings", e)
                onDone(false)
            }
    }

    // ---- log in the website by scanning its QR code -------------------------------------------

    sealed interface WebLoginResult {
        data object Done : WebLoginResult
        data object Expired : WebLoginResult
        data object Failed : WebLoginResult
    }

    /**
     * Approves a website login session. The website then asks our server for a sign-in token for THIS account.
     * Firestore only accepts this if the session is still pending and the approver is the signed-in person.
     */
    fun approveWebLogin(sessionId: String, onDone: (WebLoginResult) -> Unit) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid == null) {
            onDone(WebLoginResult.Failed)
            return
        }
        FirebaseFirestore.getInstance().collection("linkSessions").document(sessionId)
            .update(mapOf("status" to "approved", "approvedBy" to uid))
            .addOnSuccessListener { onDone(WebLoginResult.Done) }
            .addOnFailureListener { e ->
                Log.w("ProfileStore", "could not approve web login", e)
                val code = (e as? com.google.firebase.firestore.FirebaseFirestoreException)?.code
                onDone(
                    if (code == com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND ||
                        code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) WebLoginResult.Expired else WebLoginResult.Failed
                )
            }
    }

    // ---- Gmail (for chat backup later) ----------------------------------------------------

    /** Reads the saved Gmail from the account. [onDone] gets the address, or null if none is saved. */
    fun loadEmail(context: Context, phone: String, onDone: (String?) -> Unit) {
        FirebaseFirestore.getInstance().collection("users").document(phone).get()
            .addOnSuccessListener { doc ->
                val email = doc.getString("email")?.trim().orEmpty()
                if (email.isNotEmpty()) cacheEmail(context, phone, email)
                onDone(email.ifEmpty { null })
            }
            .addOnFailureListener { e ->
                Log.w("ProfileStore", "could not read email", e)
                onDone(null)
            }
    }

    fun saveEmail(context: Context, phone: String, email: String, onDone: (Boolean) -> Unit) {
        FirebaseFirestore.getInstance().collection("users").document(phone)
            .update("email", email)
            .addOnSuccessListener {
                cacheEmail(context, phone, email)
                onDone(true)
            }
            .addOnFailureListener { e ->
                Log.w("ProfileStore", "could not save email", e)
                onDone(false)
            }
    }
}
