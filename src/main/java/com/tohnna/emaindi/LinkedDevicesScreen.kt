package com.tohnna.emaindi

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What the pop-up shows while logging a computer in. */
private sealed interface WebLogin {
    data class Confirm(val sessionId: String) : WebLogin
    data object Working : WebLogin
    data object Done : WebLogin
    data object Expired : WebLogin
    data object Failed : WebLogin
}

/**
 * Linked devices. The scanner here reads the QR code shown on the emaindi website's login page.
 * After the person confirms, the website logs in to this same account automatically.
 */
@Composable
fun LinkedDevicesScreen(name: String, phone: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val dark = isDarkTheme()
    val c = colorsFor(dark)
    var scanning by remember { mutableStateOf(false) }
    var login by remember { mutableStateOf<WebLogin?>(null) }

    SystemBarIcons(darkStatusIcons = false, darkNavIcons = !dark)

    // Back closes the scanner first.
    BackHandler(enabled = scanning) { scanning = false }

    fun onScanned(text: String) {
        val t = text.trim()
        val id = if (t.startsWith(AccountIds.WEB_QR_PREFIX)) t.removePrefix(AccountIds.WEB_QR_PREFIX).trim() else ""
        if (!AccountIds.WebSessionPattern.matches(id)) {
            Toast.makeText(context, "This is not an emaindi website QR code.", Toast.LENGTH_SHORT).show()
            return
        }
        login = WebLogin.Confirm(id)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(c.surface)
        ) {
            ScreenTopBar(title = "Linked devices", c = c, onBack = onBack)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(24.dp))
                Icon(AppIcons.Qr, contentDescription = null, tint = c.text, modifier = Modifier.size(72.dp))
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "Use emaindi on a computer",
                    color = c.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Open the emaindi website on your computer and scan the QR code on its login page with this phone. " +
                        "The website then logs in to your account automatically.",
                    color = c.soft,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(24.dp))
                Button(
                    onClick = { scanning = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = c.chipOn, contentColor = c.chipOnText)
                ) {
                    Text("Scan QR code", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (scanning) {
            ScannerScreen(
                title = "Scan website QR code",
                hint = "Open emaindi on your computer and point the camera at the QR code on its login page.",
                onResult = { text ->
                    scanning = false
                    onScanned(text)
                },
                onClose = { scanning = false }
            )
        }
    }

    login?.let { state ->
        CardDialog(c = c, onDismiss = { if (state != WebLogin.Working) login = null }) {
            when (state) {
                is WebLogin.Confirm -> {
                    Text(text = "Log in on a computer?", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "The emaindi website will log in as ${name.ifBlank { AccountIds.pretty(phone) }}. " +
                            "Only continue if you opened the emaindi website yourself.",
                        color = c.soft,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    PillButton(text = "Log in", c = c) {
                        login = WebLogin.Working
                        ProfileStore.approveWebLogin(state.sessionId) { result ->
                            login = when (result) {
                                ProfileStore.WebLoginResult.Done -> WebLogin.Done
                                ProfileStore.WebLoginResult.Expired -> WebLogin.Expired
                                ProfileStore.WebLoginResult.Failed -> WebLogin.Failed
                            }
                        }
                    }
                    PillButton(text = "Cancel", c = c, filled = false) { login = null }
                }
                WebLogin.Working -> {
                    CircularProgressIndicator(color = c.text)
                    Spacer(Modifier.height(12.dp))
                    Text(text = "Logging in...", color = c.text, fontSize = 16.sp)
                }
                WebLogin.Done -> {
                    Text(text = "You're logged in", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "The website is opening your account now.",
                        color = c.soft,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    PillButton(text = "Done", c = c) { login = null }
                }
                WebLogin.Expired -> {
                    Text(text = "QR code expired", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Refresh the QR code on the website, then scan it again.",
                        color = c.soft,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    PillButton(text = "Close", c = c) { login = null }
                }
                WebLogin.Failed -> {
                    Text(text = "Couldn't log in", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Check your internet connection and try again.",
                        color = c.soft,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    PillButton(text = "Close", c = c) { login = null }
                }
            }
        }
    }
}