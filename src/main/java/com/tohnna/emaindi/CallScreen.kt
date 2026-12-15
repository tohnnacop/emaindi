package com.tohnna.emaindi

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import com.tohnna.emaindi.ui.theme.Marigold
import com.tohnna.emaindi.ui.theme.Navy
import kotlinx.coroutines.delay

/** Returns a function that runs [action] once the microphone may be used (asking first if needed). */
@Composable
fun rememberWithMic(action: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) action()
        else Toast.makeText(context, "Allow the microphone in the app's permissions.", Toast.LENGTH_LONG).show()
    }
    return {
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (ok) action() else ask.launch(Manifest.permission.RECORD_AUDIO)
    }
}

/** Covers the whole app while there is a call. */
@Composable
fun CallOverlay() {
    val ui by CallManager.ui.collectAsState()
    if (ui.phase == CallPhase.Idle) return

    val context = LocalContext.current
    var name by remember(ui.peerId) { mutableStateOf(ui.name) }
    LaunchedEffect(ui.peerId) {
        if (name.isBlank()) name = LocalDb.get(context).chatName(ui.peerId)
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(ui.phase) {
        while (ui.phase == CallPhase.Active) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val accept = rememberWithMic { CallManager.accept() }
    // a call is only left with its buttons; the "call ended" screen can also be closed with Back
    BackHandler { if (ui.phase == CallPhase.Ended) CallManager.dismissEnded() }

    // The internet call did not work: open the phone's dialer with this number. The person taps the green
    // button themselves, so nothing is ever dialled (or charged by the carrier) without them choosing it.
    val callNormally = {
        val number = ui.peerId
        CallManager.dismissEnded()
        try {
            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "No phone app found on this device.", Toast.LENGTH_LONG).show()
        }
    }

    val status = when (ui.phase) {
        CallPhase.Calling -> "Calling..."
        CallPhase.Ringing -> "Incoming voice call"
        CallPhase.Connecting -> "Connecting..."
        CallPhase.Active -> clock(((now - ui.startedAt) / 1000).toInt().coerceAtLeast(0))
        else -> if (ui.canCallNormally) {
            ui.note + "\nOr call them on the phone network (your carrier may charge)."
        } else ui.note
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Navy)
            .clickable(enabled = true, onClick = {})     // taps don't reach the screen underneath
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(48.dp))
        Avatar(label = initials(name), seed = ui.peerId, size = 112.dp, photo = PeerProfiles.photo(context, ui.peerId))
        Spacer(Modifier.height(16.dp))
        Text(
            text = name.ifBlank { AccountIds.pretty(ui.peerId) },
            color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(text = status, color = Marigold, fontSize = 16.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            when (ui.phase) {
                CallPhase.Ringing -> {
                    CallButton(AppIcons.CallEnd, "Decline", Red) { CallManager.decline() }
                    CallButton(AppIcons.Call, "Answer", OnlineGreen) { accept() }
                }
                CallPhase.Calling, CallPhase.Connecting, CallPhase.Active -> {
                    CallButton(AppIcons.MicOff, "Mute", if (ui.muted) Marigold else Faint) { CallManager.toggleMute() }
                    CallButton(AppIcons.Speaker, "Speaker", if (ui.speaker) Marigold else Faint) {
                        CallManager.toggleSpeaker()
                    }
                    CallButton(AppIcons.CallEnd, "End", Red) { CallManager.hangUp() }
                }
                CallPhase.Ended -> {
                    if (ui.canCallNormally) {
                        CallButton(AppIcons.CallEnd, "Close", Faint) { CallManager.dismissEnded() }
                        CallButton(AppIcons.Call, "Call normally", OnlineGreen) { callNormally() }
                    }
                }
                else -> Unit
            }
        }
    }
}

private val Red = Color(0xFFE53935)
private val Faint = Color(0x33FFFFFF)

@Composable
private fun CallButton(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(color)
                .clickable(onClick = onClick)
        ) {
            Icon(
                icon, contentDescription = label,
                tint = if (color == Marigold) Navy else Color.White, modifier = Modifier.size(30.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(label, color = Color.White, fontSize = 13.sp)
    }
}

fun clock(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)
