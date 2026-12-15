package com.tohnna.emaindi

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tohnna.emaindi.ui.theme.EmaindiTheme
import com.tohnna.emaindi.ui.theme.Marigold
import com.tohnna.emaindi.ui.theme.Navy
import com.tohnna.emaindi.ui.theme.Paper
import kotlinx.coroutines.launch

// Shows the phone-number option under the Truecaller button. Set to false before release.
private const val SHOW_PHONE_ENTRY = true

private val ErrorRed = Color(0xFF9B1C1C)

@Composable
fun LoginScreen(
    startTruecaller: ((TruecallerResult) -> Unit) -> Unit,
    onLoggedIn: (phone: String) -> Unit
) {
    var signUp by rememberSaveable { mutableStateOf(false) }
    var phone by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var busyTruecaller by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    fun finish(result: AuthResult) {
        when (result) {
            is AuthResult.Success -> {
                // Keep the spinner on while we sign in to Firebase with the token from our server.
                Session.signIn(result.firebaseToken) { ok ->
                    busy = false
                    busyTruecaller = false
                    if (ok) {
                        onLoggedIn(result.phone)
                    } else {
                        error = "Your number was verified, but we couldn't start your session. Please try again."
                    }
                }
            }
            is AuthResult.Failure -> {
                busy = false
                busyTruecaller = false
                error = result.message
            }
        }
    }

    fun submitTruecaller() {
        if (busy) return
        focus.clearFocus()
        error = null
        busy = true
        busyTruecaller = true
        startTruecaller { result ->
            when (result) {
                is TruecallerResult.Code -> scope.launch {
                    finish(AuthApi.authenticateTruecaller(signUp, result.authorizationCode, result.codeVerifier))
                }
                is TruecallerResult.NotAvailable -> {
                    busy = false
                    busyTruecaller = false
                    error = "Truecaller isn't available on this phone. Install Truecaller, sign in to it, and try again."
                }
                is TruecallerResult.Failed -> {
                    busy = false
                    busyTruecaller = false
                    error = result.message
                }
            }
        }
    }

    fun submitPhone() {
        if (busy) return
        if (phone.count { it.isDigit() } < 10) {
            error = "Enter a valid phone number."
            return
        }
        focus.clearFocus()
        error = null
        busy = true
        scope.launch { finish(AuthApi.authenticateTest(signUp, phone.trim())) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Marigold)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.Top
        ) {
            Text(
                text = "emaindi",
                color = Navy,
                fontSize = 34.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1).sp
            )

            Spacer(Modifier.height(32.dp))

            Text(
                text = if (signUp) "Create your account" else "Welcome back",
                color = Navy,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "We verify your phone number with Truecaller.",
                color = Navy.copy(alpha = 0.8f),
                fontSize = 16.sp
            )

            Spacer(Modifier.height(24.dp))

            ModeToggle(signUp = signUp, onChange = {
                signUp = it
                error = null
            })

            if (error != null) {
                Spacer(Modifier.height(16.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Paper, RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text(text = error.orEmpty(), color = ErrorRed, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(20.dp))

            Button(
                onClick = { submitTruecaller() },
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Navy,
                    contentColor = Paper,
                    disabledContainerColor = Navy.copy(alpha = 0.6f),
                    disabledContentColor = Paper
                )
            ) {
                if (busyTruecaller) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Paper, strokeWidth = 2.dp)
                } else {
                    Text(
                        text = "Continue with Truecaller",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (SHOW_PHONE_ENTRY) {
                Spacer(Modifier.height(20.dp))
                Text(
                    text = "or",
                    color = Navy.copy(alpha = 0.7f),
                    fontSize = 15.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = phone,
                    onValueChange = { new ->
                        phone = new.filter { it.isDigit() || it == '+' || it == ' ' || it == '-' }.take(20)
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Phone number") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Phone,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitPhone() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Paper,
                        unfocusedContainerColor = Paper,
                        focusedTextColor = Navy,
                        unfocusedTextColor = Navy,
                        focusedBorderColor = Navy,
                        unfocusedBorderColor = Navy.copy(alpha = 0.4f),
                        focusedLabelColor = Navy,
                        unfocusedLabelColor = Navy.copy(alpha = 0.7f),
                        cursorColor = Navy
                    )
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { submitPhone() },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    if (busy && !busyTruecaller) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Navy, strokeWidth = 2.dp)
                    } else {
                        Text(
                            text = if (signUp) "Create account" else "Sign in",
                            color = Navy,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeToggle(signUp: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Navy.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
            .padding(4.dp)
    ) {
        ToggleOption("Sign in", selected = !signUp, modifier = Modifier.weight(1f)) { onChange(false) }
        ToggleOption("Sign up", selected = signUp, modifier = Modifier.weight(1f)) { onChange(true) }
    }
}

@Composable
private fun ToggleOption(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .background(if (selected) Navy else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Paper else Navy,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun LoginScreenPreview() {
    EmaindiTheme { LoginScreen(startTruecaller = {}, onLoggedIn = {}) }
}