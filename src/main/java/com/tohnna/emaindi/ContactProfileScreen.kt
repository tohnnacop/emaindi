package com.tohnna.emaindi

import android.widget.Toast
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch

/**
 * Contact info, like WhatsApp: opened by tapping the name in a chat.
 * Picture (tap to enlarge), name, number, about, online dot, message and call buttons,
 * mute, and clearing or deleting the chat from this phone.
 */
@Composable
fun ContactProfileScreen(
    peerId: String,
    peerName: String,
    onBack: () -> Unit,
    onMessage: () -> Unit,
    onChatDeleted: () -> Unit
) {
    val context = LocalContext.current
    val db = remember { LocalDb.get(context) }
    val scope = rememberCoroutineScope()
    val dark = isDarkTheme()
    val c = colorsFor(dark)

    SystemBarIcons(darkStatusIcons = false, darkNavIcons = !dark)

    // name and about: what we know now, refreshed from the internet
    var name by remember(peerId) { mutableStateOf(peerName) }
    var bio by remember(peerId) { mutableStateOf(PeerProfiles.cachedBio(peerId)) }
    var refreshed by remember(peerId) { mutableStateOf(false) }
    LaunchedEffect(peerId) {
        PeerProfiles.refresh(context, peerId)?.let {
            if (it.name.isNotBlank()) {
                name = it.name
                db.updateChatName(peerId, it.name)
            }
            bio = it.bio
        }
        refreshed = true
    }

    val photo = remember(PeerProfiles.version, peerId) { PeerProfiles.photo(context, peerId) }

    // green dot / "Online" (only if they have not hidden it in their Settings)
    DisposableEffect(peerId) {
        ChatClient.setWatching("profile", setOf(peerId))
        onDispose { ChatClient.setWatching("profile", emptySet()) }
    }
    val onlinePeers by ChatClient.onlinePeers.collectAsState()
    val online = peerId in onlinePeers

    var muted by remember(peerId) { mutableStateOf(false) }
    LaunchedEffect(peerId) { muted = db.isMuted(peerId) }

    var showPhoto by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val startInternetCall = rememberWithMic { CallManager.call(peerId, peerName) }
    val startNormalCall = rememberNormalCall()
    var callChoice by remember { mutableStateOf(false) }
    val startCall = { callChoice = true }          // asks: internet call, or normal call on the SIM
    if (callChoice) {
        CallChoiceDialog(
            c = c, name = peerName, peerId = peerId,
            onInternet = { callChoice = false; startInternetCall() },
            onNormal = { callChoice = false; startNormalCall(peerId) },
            onDismiss = { callChoice = false }
        )
    }

    fun soon(what: String) = Toast.makeText(context, "$what is coming soon", Toast.LENGTH_SHORT).show()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.paper)
    ) {
        ScreenTopBar(title = "Contact info", c = c, onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 24.dp)
        ) {
            // ---- picture, name, number -----------------------------------------------------------
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .padding(vertical = 24.dp, horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier.clickable(enabled = photo != null) { showPhoto = true }
                ) {
                    Avatar(label = initials(name), seed = peerId, size = 140.dp, photo = photo)
                    if (online) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(OnlineGreen)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = name.ifBlank { AccountIds.pretty(peerId) },
                    color = c.text,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(text = AccountIds.pretty(peerId), color = c.soft, fontSize = 16.sp)
                if (online) {
                    Text(text = "Online", color = OnlineGreen, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }

                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = onMessage,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(containerColor = c.chipOn, contentColor = c.chipOnText)
                    ) {
                        Text("Message", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { startCall() }, shape = RoundedCornerShape(50)) {
                        Text("Call", color = c.text, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // ---- about ----------------------------------------------------------------------------
            Section("About", c)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .padding(16.dp)
            ) {
                Text(
                    text = bio.ifBlank { if (refreshed) "Hey there! I am using emaindi." else "..." },
                    color = c.text,
                    fontSize = 16.sp
                )
            }

            // ---- this chat --------------------------------------------------------------------------
            Section("This chat", c)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Mute notifications", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(text = "Messages arrive quietly, with a grey badge.", color = c.soft, fontSize = 14.sp)
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = muted,
                    onCheckedChange = { on ->
                        muted = on
                        scope.launch { db.setMuted(listOf(peerId), on) }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = OnlineGreen,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = c.soft
                    )
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .clickable { soon("Media, links and docs") }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Text(text = "Media, links and docs", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }

            // ---- danger ---------------------------------------------------------------------------------
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .clickable { confirmClear = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Text(text = "Clear chat", color = c.danger, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .clickable { confirmDelete = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Text(text = "Delete chat", color = c.danger, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .clickable { soon("Blocking") }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Text(text = "Block", color = c.danger, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    // ---- enlarged picture -----------------------------------------------------------------------------
    if (showPhoto && photo != null) {
        Dialog(onDismissRequest = { showPhoto = false }) {
            Image(
                bitmap = photo,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .clickable { showPhoto = false }
            )
        }
    }

    // ---- confirmations -------------------------------------------------------------------------------------
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = c.surface,
            title = { Text("Clear this chat?", color = c.text, fontWeight = FontWeight.Bold) },
            text = { Text("All messages are removed from this phone. This can't be undone.", color = c.soft) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch { db.clearMessages(peerId) }
                }) { Text("Clear", color = c.danger, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = c.text, fontWeight = FontWeight.Bold) }
            }
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = c.surface,
            title = { Text("Delete this chat?", color = c.text, fontWeight = FontWeight.Bold) },
            text = { Text("The chat and its messages are removed from this phone. This can't be undone.", color = c.soft) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        db.deleteChats(listOf(peerId))
                        onChatDeleted()
                    }
                }) { Text("Delete", color = c.danger, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel", color = c.text, fontWeight = FontWeight.Bold) }
            }
        )
    }
}

@Composable
private fun Section(text: String, c: AppColors) {
    Text(
        text = text.uppercase(),
        color = c.soft,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp)
    )
}
