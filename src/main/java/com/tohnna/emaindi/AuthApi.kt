package com.tohnna.emaindi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

sealed interface AuthResult {
    data class Success(val phone: String, val firebaseToken: String, val status: String) : AuthResult
    data class Failure(val code: String, val message: String) : AuthResult
}

/** Talks to the Erlang backend (POST /auth/signup and /auth/signin). */
object AuthApi {

    // USB link (adb reverse tcp:8080 tcp:8080): "http://127.0.0.1:8080".
    // Emulator: "http://10.0.2.2:8080". Wi-Fi: your laptop's address, e.g. "http://192.168.1.5:8080".
    const val BASE_URL = "https://emaindi-backend.onrender.com"

    /** Real login: the one-time code and PKCE verifier from the Truecaller SDK. */
    suspend fun authenticateTruecaller(signUp: Boolean, code: String, codeVerifier: String): AuthResult =
        post(
            signUp,
            JSONObject()
                .put("method", "truecaller")
                .put("code", code)
                .put("code_verifier", codeVerifier)
        )

    /** Laptop testing only: the server accepts just the numbers in EMAINDI_TEST_NUMBERS. */
    suspend fun authenticateTest(signUp: Boolean, phone: String): AuthResult =
        post(
            signUp,
            JSONObject()
                .put("method", "test")
                .put("phone", phone)
        )

    private suspend fun post(signUp: Boolean, json: JSONObject): AuthResult = withContext(Dispatchers.IO) {
        val path = if (signUp) "/auth/signup" else "/auth/signin"
        try {
            val conn = (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(json.toString().toByteArray()) }

            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()

            if (text.isBlank()) {
                AuthResult.Failure("server_error", "Something went wrong. Please try again.")
            } else {
                val body = JSONObject(text)
                if (body.optBoolean("ok")) {
                    AuthResult.Success(
                        phone = body.optString("phone"),
                        firebaseToken = body.optString("firebase_token"),
                        status = body.optString("status")
                    )
                } else {
                    AuthResult.Failure(
                        code = body.optString("error", "server_error"),
                        message = body.optString("message", "Something went wrong. Please try again.")
                    )
                }
            }
        } catch (e: Exception) {
            AuthResult.Failure("network", "Can't reach the server. Check your connection and try again.")
        }
    }
}
