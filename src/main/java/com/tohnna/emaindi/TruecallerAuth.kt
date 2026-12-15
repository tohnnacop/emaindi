package com.tohnna.emaindi

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import com.truecaller.android.sdk.oAuth.CodeVerifierUtil
import com.truecaller.android.sdk.oAuth.TcOAuthCallback
import com.truecaller.android.sdk.oAuth.TcOAuthData
import com.truecaller.android.sdk.oAuth.TcOAuthError
import com.truecaller.android.sdk.oAuth.TcSdk
import com.truecaller.android.sdk.oAuth.TcSdkOptions
import java.util.UUID

sealed interface TruecallerResult {
    /** The user agreed in Truecaller. Send these two values to our backend. */
    data class Code(val authorizationCode: String, val codeVerifier: String) : TruecallerResult

    /** Truecaller app missing / not logged in on this phone. */
    data object NotAvailable : TruecallerResult

    data class Failed(val message: String) : TruecallerResult
}

/**
 * Wraps the Truecaller OAuth SDK 3.3 (one-tap flow for people who have the Truecaller app).
 * Create it once in MainActivity.onCreate, then call start().
 *
 * How this SDK version works:
 *  1. TcSdk.initAsync(options) starts the SDK in the background.
 *  2. onSdkReady() says it can be used (onFailure() says it can't, e.g. no Truecaller app).
 *  3. getAuthorizationCode(activity, launcher) opens Truecaller's consent screen.
 *  4. The answer comes back to our launcher, and we MUST hand it to onActivityResultObtained(),
 *     which then calls onSuccess() / onFailure().
 */
class TruecallerAuth(private val activity: FragmentActivity) : TcOAuthCallback {

    private enum class SdkState { Initializing, Ready, Unavailable }

    private var sdkState = SdkState.Initializing
    private var waitingForSdk = false

    private var codeVerifier: String? = null
    private var state: String? = null
    private var onResult: ((TruecallerResult) -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable {
        Log.w(TAG, "no answer from Truecaller after 40 seconds")
        finish(
            TruecallerResult.Failed(
                "Truecaller didn't respond. Make sure the Truecaller app is installed and you are signed in to it, then try again."
            )
        )
    }

    private val launcher: ActivityResultLauncher<Intent> =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            Log.d(TAG, "Truecaller returned resultCode=${result.resultCode}")
            try {
                val handled = TcSdk.getInstance()
                    .onActivityResultObtained(activity, result.resultCode, result.data)
                Log.d(TAG, "onActivityResultObtained handled=$handled")
                if (!handled) {
                    // Closed or cancelled in Truecaller: nothing more will come.
                    finish(TruecallerResult.Failed("Verification was cancelled."))
                }
            } catch (e: Exception) {
                Log.e(TAG, "could not read the Truecaller answer", e)
                finish(TruecallerResult.Failed("Verification failed. Please try again."))
            }
        }

    private val options: TcSdkOptions = TcSdkOptions.Builder(activity, this)
        .ctaText(TcSdkOptions.CTA_TEXT_CONTINUE)
        .footerType(TcSdkOptions.FOOTER_TYPE_SKIP)
        .build()

    init {
        TcSdk.initAsync(options)
        Log.d(TAG, "TcSdk.initAsync called")
    }

    /** Opens Truecaller's consent screen. The answer arrives in [callback]. */
    fun start(callback: (TruecallerResult) -> Unit) {
        clear()
        onResult = callback
        handler.postDelayed(timeout, 40_000)
        Log.d(TAG, "start: sdkState=$sdkState")

        when (sdkState) {
            SdkState.Ready -> begin()
            SdkState.Initializing -> waitingForSdk = true
            SdkState.Unavailable -> {
                // Try again: the person may have installed or opened Truecaller since last time.
                waitingForSdk = true
                sdkState = SdkState.Initializing
                TcSdk.clear()
                TcSdk.initAsync(options)
            }
        }
    }

    private fun begin() {
        try {
            val sdk = TcSdk.getInstance()
            if (!sdk.isOAuthFlowUsable) {
                finish(TruecallerResult.NotAvailable)
                return
            }

            // PKCE: a random secret (verifier) stays on the phone; only its hash (challenge) goes to Truecaller.
            val verifier = CodeVerifierUtil.generateRandomCodeVerifier()
            val challenge = CodeVerifierUtil.getCodeChallenge(verifier)
            if (challenge == null) {
                finish(TruecallerResult.Failed("This phone can't run Truecaller verification."))
                return
            }
            val newState = UUID.randomUUID().toString()

            codeVerifier = verifier
            state = newState

            sdk.setOAuthState(newState)
            sdk.setOAuthScopes(SCOPES)
            sdk.setCodeChallenge(challenge)
            sdk.getAuthorizationCode(activity, launcher)
            Log.d(TAG, "getAuthorizationCode called")
        } catch (e: Exception) {
            Log.e(TAG, "could not start Truecaller", e)
            finish(TruecallerResult.Failed("Could not start Truecaller. Please try again."))
        }
    }

    // ---- Truecaller callbacks (all arrive on the main thread) -------------------------------

    override fun onSdkReady() {
        Log.d(TAG, "onSdkReady")
        sdkState = SdkState.Ready
        if (waitingForSdk) {
            waitingForSdk = false
            begin()
        }
    }

    override fun onSuccess(tcOAuthData: TcOAuthData) {
        Log.d(TAG, "onSuccess: got authorization code")
        // Read these BEFORE clear(), which wipes them.
        val verifier = codeVerifier
        val expectedState = state
        val callback = onResult
        clear()
        when {
            callback == null || verifier == null -> Unit
            tcOAuthData.state != expectedState ->
                callback(TruecallerResult.Failed("Verification failed. Please try again."))
            else ->
                callback(TruecallerResult.Code(tcOAuthData.authorizationCode, verifier))
        }
    }

    override fun onFailure(tcOAuthError: TcOAuthError) {
        Log.w(TAG, "failure ${tcOAuthError.errorCode}: ${tcOAuthError.errorMessage}")
        if (sdkState != SdkState.Ready) {
            // The SDK itself could not start, for example the Truecaller app is missing.
            sdkState = SdkState.Unavailable
            waitingForSdk = false
            finish(TruecallerResult.NotAvailable)
        } else {
            finish(TruecallerResult.Failed("Verification failed. Please try again."))
        }
    }

    // Truecaller says this user can't use one-tap (for example no Truecaller account).
    // The OTP / missed-call fallback for these users is added in a later step.
    override fun onVerificationRequired(tcOAuthError: TcOAuthError?) {
        Log.w(TAG, "verification required: ${tcOAuthError?.errorCode} ${tcOAuthError?.errorMessage}")
        finish(TruecallerResult.NotAvailable)
    }

    private fun finish(result: TruecallerResult) {
        val callback = onResult
        clear()
        callback?.invoke(result)
    }

    private fun clear() {
        handler.removeCallbacks(timeout)
        codeVerifier = null
        state = null
        onResult = null
        waitingForSdk = false
    }

    private companion object {
        const val TAG = "TruecallerAuth"

        // Only the phone number is needed. Every scope here must also be enabled for your
        // project in the Truecaller developer portal, or Truecaller answers
        // "Scopes not enabled for project".
        val SCOPES = arrayOf("phone")
    }
}