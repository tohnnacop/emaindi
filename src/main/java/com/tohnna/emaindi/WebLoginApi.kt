package com.tohnna.emaindi

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Approves a website QR login through the same Render session store used by /link/start and /link/claim. */
object WebLoginApi {
    private const val TAG = "WebLoginApi"

    fun approve(sessionId: String, onDone: (ProfileStore.WebLoginResult) -> Unit) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            onDone(ProfileStore.WebLoginResult.Failed)
            return
        }

        user.getIdToken(false)
            .addOnSuccessListener { tokenResult ->
                val idToken = tokenResult.token
                if (idToken.isNullOrBlank()) {
                    onDone(ProfileStore.WebLoginResult.Failed)
                    return@addOnSuccessListener
                }

                Thread {
                    var result: ProfileStore.WebLoginResult = ProfileStore.WebLoginResult.Failed
                    var connection: HttpURLConnection? = null
                    try {
                        connection = (URL(AuthApi.BASE_URL + "/link/approve").openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            connectTimeout = 10_000
                            readTimeout = 15_000
                            doOutput = true
                            setRequestProperty("Content-Type", "application/json")
                        }

                        val body = JSONObject()
                            .put("session", sessionId)
                            .put("id_token", idToken)
                            .toString()
                        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

                        val status = connection.responseCode
                        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                        val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                        val json = if (response.isNotBlank()) JSONObject(response) else JSONObject()

                        result = when {
                            status == 200 && json.optBoolean("ok") -> ProfileStore.WebLoginResult.Done
                            status == 404 || status == 410 -> ProfileStore.WebLoginResult.Expired
                            else -> {
                                Log.w(TAG, "QR approval rejected: HTTP $status, ${json.optString("error")}")
                                ProfileStore.WebLoginResult.Failed
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not approve website login", e)
                    } finally {
                        connection?.disconnect()
                    }

                    Handler(Looper.getMainLooper()).post { onDone(result) }
                }.start()
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Could not get Firebase ID token", e)
                onDone(ProfileStore.WebLoginResult.Failed)
            }
    }
}
