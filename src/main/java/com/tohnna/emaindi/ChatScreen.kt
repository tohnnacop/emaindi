package com.tohnna.emaindi

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth
import com.tohnna.emaindi.ui.theme.Marigold
import com.tohnna.emaindi.ui.theme.Navy
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val ReadBlue = Color(0xFF34B7F1)
private val FailedRed = Color(0xFFB3261E)
private const val PAGE = 30

/**
 * One chat, like the website's chat.html and WhatsApp.
 *
 * Touch and hold a message to select it. Then the top bar offers: reply, star, copy, forward, delete
 * ("for me" or, for your own messages, "for everyone").
 *
 * Memory: only the newest 30 messages are loaded; older ones are added 30 at a time when you scroll up.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(peerId: String, peerName: String, onBack: () -> Unit, onOpenProfile: () -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val db = remember { LocalDb.get(context) }
    val dark = isDarkTheme()
    val c = colorsFor(dark)
    val scope = rememberCoroutineScope()
    val myUid = remember { FirebaseAuth.getInstance().currentUser?.uid.orEmpty() }

    SystemBarIcons(darkStatusIcons = false, darkNavIcons = !dark)

    val isGroup = Groups.isGroup(peerId)
    var group by remember(peerId) { mutableStateOf<GroupInfo?>(null) }
    var showGroupInfo by remember(peerId) { mutableStateOf(false) }
    var memberNames by remember(peerId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var calls by remember(peerId) { mutableStateOf<List<CallRow>>(emptyList()) }
    LaunchedEffect(peerId) {
        group = db.group(peerId)
        calls = db.chatCalls(peerId)
        db.changes.collect {
            group = db.group(peerId)
            calls = db.chatCalls(peerId)
        }
    }
    LaunchedEffect(group?.members) {
        group?.members?.forEach { phone ->
            var name = db.chatName(phone)
            if (name.isBlank()) name = (ProfileStore.lookupNow(phone) as? LookupResult.Found)?.name.orEmpty()
            if (name.isNotBlank()) memberNames = memberNames + (phone to name)
        }
    }
    fun nameOf(phone: String) = memberNames[phone] ?: AccountIds.pretty(phone)

    // the name can be newer than the one we were given (the person may have changed it)
    var shownName by remember(peerId) { mutableStateOf(peerName) }
    val title = shownName.ifBlank { AccountIds.pretty(peerId) }
    val peerPhoto = remember(PeerProfiles.version, peerId) { PeerProfiles.photo(context, peerId) }
    LaunchedEffect(peerId) { Notifier.cancel(context, peerId) }
    LaunchedEffect(peerId) {
        if (!isGroup) PeerProfiles.refresh(context, peerId)?.let {
            if (it.name.isNotBlank()) {
                shownName = it.name
                db.updateChatName(peerId, it.name)
            }
        }
    }

    // green dot: is the other person online? (only shown if they have not hidden it in their Settings)
    val onlinePeers by ChatClient.onlinePeers.collectAsState()
    val peerOnline = peerId in onlinePeers
    DisposableEffect(peerId) {
        ChatClient.setWatching("chat", if (isGroup) emptySet() else setOf(peerId))
        onDispose { ChatClient.setWatching("chat", emptySet()) }
    }

    // ---- messages: newest first, a small page at a time -------------------------------------
    var loadedCount by remember(peerId) { mutableIntStateOf(PAGE) }
    var messages by remember { mutableStateOf<List<MessageRow>>(emptyList()) }
    LaunchedEffect(peerId, loadedCount) {
        messages = db.messagesPage(peerId, Long.MAX_VALUE, loadedCount)
        db.changes.collect { messages = db.messagesPage(peerId, Long.MAX_VALUE, loadedCount) }
    }

    var files by remember(peerId) { mutableStateOf<Map<String, FileRow>>(emptyMap()) }
    LaunchedEffect(peerId) {
        files = db.filesOf(peerId)
        db.changes.collect { files = db.filesOf(peerId) }
    }
    val progress by FileTransfers.progress.collectAsState()
    LaunchedEffect(peerId) { FileTransfers.retry(peerId) }

    val listState = rememberLazyListState()

    // scrolled near the oldest loaded message: load 30 more
    val lastVisible by remember {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
    }
    LaunchedEffect(lastVisible, messages.size) {
        if (messages.size >= loadedCount && lastVisible >= messages.size - 3) loadedCount += PAGE
    }

    // a new message arrived or was sent: stay at the bottom if you were already there
    val newestId = messages.firstOrNull()?.id
    LaunchedEffect(newestId) {
        if (listState.firstVisibleItemIndex <= 2) listState.animateScrollToItem(0)
    }

    // messages you can see here count as read (and the sender gets blue ticks if your switch is on)
    val newestIncoming = messages.firstOrNull { !it.mine }?.id
    LaunchedEffect(peerId, newestIncoming) {
        val ids = db.unreadIncomingIds(peerId)
        if (ids.isNotEmpty()) ChatClient.sendRead(peerId, ids)
        db.markIncomingRead(peerId)
    }

    // ---- selection, reply, dialogs -------------------------------------------------------------------
    var selected by remember(peerId) { mutableStateOf(setOf<String>()) }       // ids of selected messages
    var replyingTo by remember(peerId) { mutableStateOf<MessageRow?>(null) }
    var confirmDelete by remember(peerId) { mutableStateOf(false) }
    var showForward by remember(peerId) { mutableStateOf(false) }

    val selecting = selected.isNotEmpty()
    val selectedMessages = messages.filter { it.id in selected }

    fun toggle(id: String) {
        selected = if (id in selected) selected - id else selected + id
    }

    // a selected message that disappeared (deleted) can't stay selected
    LaunchedEffect(messages) {
        if (selected.isNotEmpty()) selected = selected.filter { id -> messages.any { it.id == id } }.toSet()
    }

    BackHandler(enabled = selecting || replyingTo != null) {
        if (selecting) selected = emptySet() else replyingTo = null
    }

    var text by remember(peerId) { mutableStateOf("") }
    fun send() {
        val body = Attach.plain(text)
        if (body.isEmpty()) return
        val reply = replyingTo
        text = ""
        replyingTo = null
        scope.launch { ChatClient.sendText(peerId, shownName, body, reply = reply) }
    }

    // ---- attach, voice message, call -------------------------------------------------------------
    var showAttach by remember(peerId) { mutableStateOf(false) }

    fun report(error: String?) {
        if (error != null) Toast.makeText(context, error, Toast.LENGTH_LONG).show()
    }

    fun attach(uris: List<Uri>) {
        val reply = replyingTo
        replyingTo = null
        scope.launch {
            uris.forEachIndexed { i, uri ->
                report(FileTransfers.send(context, peerId, shownName, uri, if (i == 0) reply else null))
            }
        }
    }
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { attach(it) }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { attach(it) }

    val recorder = remember(peerId) { VoiceRecorder(context.applicationContext) }
    var recording by remember(peerId) { mutableStateOf(false) }
    var recordedSeconds by remember(peerId) { mutableIntStateOf(0) }
    DisposableEffect(peerId) {
        onDispose {
            recorder.cancel()
            VoicePlayer.stop()
        }
    }
    LaunchedEffect(recording) {
        recordedSeconds = 0
        while (recording) {
            delay(1000)
            recordedSeconds++
        }
    }
    val startRecording = rememberWithMic {
        VoicePlayer.stop()
        if (CallManager.ui.value.phase == CallPhase.Idle && recorder.start()) recording = true
        else Toast.makeText(context, "Couldn't start recording.", Toast.LENGTH_SHORT).show()
    }
    fun sendRecording() {
        recording = false
        val (file, seconds) = recorder.stop() ?: return
        val reply = replyingTo
        replyingTo = null
        scope.launch {
            val meta = FileMeta("voice.m4a", "audio/mp4", file.length(), "voice", seconds)
            report(FileTransfers.sendCopy(context, peerId, shownName, file, meta, reply = reply))
            file.delete()
        }
    }
    val startInternetCall = rememberWithMic { CallManager.call(peerId, shownName) }
    val startNormalCall = rememberNormalCall()
    var callChoice by remember { mutableStateOf(false) }
    val startCall = { callChoice = true }          // asks: internet call, or normal call on the SIM
    if (callChoice) {
        CallChoiceDialog(
            c = c, name = shownName, peerId = peerId,
            onInternet = { callChoice = false; startInternetCall() },
            onNormal = { callChoice = false; startNormalCall(peerId) },
            onDismiss = { callChoice = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.paper)
            .imePadding()
    ) {
        // ---- header -----------------------------------------------------------------------------
        if (selecting) {
            val usable = selectedMessages.filter { !it.deleted }
            val allStarred = usable.isNotEmpty() && usable.all { it.starred }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.top)
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { selected = emptySet() }) {
                    Icon(AppIcons.Close, contentDescription = "Cancel", tint = Color.White)
                }
                Text(
                    text = selected.size.toString(),
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 4.dp)
                )
                if (selectedMessages.size == 1 && usable.size == 1) {
                    IconButton(onClick = {
                        replyingTo = usable.first()
                        selected = emptySet()
                    }) {
                        Icon(AppIcons.Reply, contentDescription = "Reply", tint = Color.White)
                    }
                }
                if (usable.isNotEmpty()) {
                    IconButton(onClick = {
                        val ids = usable.map { it.id }
                        scope.launch {
                            db.setStarred(ids, !allStarred)
                            selected = emptySet()
                        }
                    }) {
                        Icon(
                            if (allStarred) AppIcons.StarOutline else AppIcons.Star,
                            contentDescription = if (allStarred) "Unstar" else "Star",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = {
                        val copied = usable.sortedBy { it.time }.joinToString("\n") { Attach.label(it.body) }
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("message", copied))
                        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                        selected = emptySet()
                    }) {
                        Icon(AppIcons.Copy, contentDescription = "Copy", tint = Color.White)
                    }
                    IconButton(onClick = { showForward = true }) {
                        Icon(AppIcons.Forward, contentDescription = "Forward", tint = Color.White)
                    }
                }
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(AppIcons.Delete, contentDescription = "Delete", tint = Color.White)
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.top)
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(AppIcons.Back, contentDescription = "Back", tint = Color.White)
                }
                // tapping the picture or the name opens the contact info (like WhatsApp)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { if (isGroup) showGroupInfo = true else onOpenProfile() }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        Avatar(label = initials(shownName), seed = peerId, size = 40.dp, photo = peerPhoto)
                        if (peerOnline) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(13.dp)
                                    .clip(CircleShape)
                                    .background(OnlineGreen)
                                    .border(2.dp, c.top, CircleShape)
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!isGroup) {
                    IconButton(onClick = { startCall() }) {
                        Icon(AppIcons.Call, contentDescription = "Voice call", tint = Color.White)
                    }
                }
            }
        }

        // ---- messages ------------------------------------------------------------------------------
        // older calls wait until the messages around them have been loaded
        val oldestShown = if (messages.size >= loadedCount) messages.last().time else 0L
        val callItems = calls.filter { it.time >= oldestShown }.associateBy { "call:" + it.id }
        val timeline = (messages + callItems.map { (key, call) ->
            MessageRow(id = key, chatId = peerId, sender = "", body = "", time = call.time, mine = call.outgoing)
        }).sortedByDescending { it.time }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                itemsIndexed(timeline, key = { _, m -> m.id }) { index, m ->
                    val older = timeline.getOrNull(index + 1)
                    val showDay = older == null || !sameDay(older.time, m.time)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (showDay) DayChip(dayLabel(m.time), c)
                        val call = callItems[m.id]
                        if (call != null) {
                            CallBubble(call, c) { startCall() }
                        } else if (m.body.startsWith(Attach.NOTICE)) {
                            DayChip(Attach.label(m.body), c)
                        } else Bubble(
                            senderName = if (isGroup && !m.mine) nameOf(m.sender) else "",
                            replyName = if (isGroup) nameOf(m.replyFrom) else title,
                            m = m,
                            c = c,
                            dark = dark,
                            myUid = myUid,
                            file = files[m.id],
                            percent = progress[m.id],
                            selecting = selecting,
                            selected = m.id in selected,
                            onClick = { if (selecting) toggle(m.id) },
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                toggle(m.id)
                            }
                        )
                    }
                }
            }
            if (timeline.isEmpty()) {
                Text(
                    text = "No messages yet. Say hello!",
                    color = c.soft,
                    fontSize = 15.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        }

        // ---- the message being answered ----------------------------------------------------------
        replyingTo?.let { r ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .padding(start = 12.dp, end = 4.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.paper)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (r.sender == myUid) "You" else if (isGroup) nameOf(r.sender) else title,
                        color = ReadBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = Attach.label(r.body).take(120),
                        color = c.soft,
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { replyingTo = null }) {
                    Icon(AppIcons.Close, contentDescription = "Cancel reply", tint = c.soft)
                }
            }
        }

        // ---- message box ---------------------------------------------------------------------------
        if (group?.left == true) {
            Text(
                text = "You are no longer in this group",
                color = c.soft,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)
            )
        } else Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            if (recording) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(c.surface)
                        .padding(start = 18.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "●  ${clock(recordedSeconds)}",
                        color = FailedRed,
                        fontSize = 17.sp,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = {
                        recording = false
                        recorder.cancel()
                    }) {
                        Icon(AppIcons.Delete, contentDescription = "Cancel recording", tint = c.soft)
                    }
                }
            } else OutlinedTextField(
                value = text,
                // typed text must never be read as a file message
                onValueChange = { text = it.take(4000) },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Message", color = c.soft) },
                trailingIcon = if (isGroup) null else {
                    {
                    IconButton(onClick = { showAttach = true }) {
                        Icon(AppIcons.Attach, contentDescription = "Attach", tint = c.soft)
                    }
                    }
                },
                maxLines = 5,
                shape = RoundedCornerShape(24.dp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = c.surface,
                    unfocusedContainerColor = c.surface,
                    focusedTextColor = c.text,
                    unfocusedTextColor = c.text,
                    focusedBorderColor = c.line,
                    unfocusedBorderColor = c.line,
                    cursorColor = c.text
                )
            )
            Spacer(Modifier.width(8.dp))
            val canSendText = text.isNotBlank()
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(c.fab)
                    .clickable {
                        when {
                            recording -> sendRecording()
                            canSendText -> send()
                            !isGroup -> startRecording()
                            else -> Unit
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (recording || canSendText || isGroup) AppIcons.Send else AppIcons.Mic,
                    contentDescription = if (recording || canSendText) "Send" else "Record voice message",
                    tint = c.fabText,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }

    if (showGroupInfo) {
        group?.let { g -> GroupInfoScreen(g, c, ::nameOf) { showGroupInfo = false } }
    }

    if (showAttach) {
        ModalBottomSheet(onDismissRequest = { showAttach = false }, containerColor = c.surface) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 32.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                AttachChoice("Gallery", AppIcons.Image, Color(0xFF7E57C2), c) {
                    showAttach = false
                    pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                }
                AttachChoice("Document", AppIcons.File, Color(0xFF3F7FE0), c) {
                    showAttach = false
                    pickFiles.launch(arrayOf("*/*"))
                }
                AttachChoice("Audio", AppIcons.Mic, Color(0xFFEF6C00), c) {
                    showAttach = false
                    pickFiles.launch(arrayOf("audio/*"))
                }
            }
        }
    }

    // ---- delete: for me / for everyone ---------------------------------------------------------------
    if (confirmDelete) {
        val count = selectedMessages.size
        // "for everyone" works only for your own messages that the server already has
        val canDeleteForEveryone =
            selectedMessages.isNotEmpty() && selectedMessages.all { it.mine && !it.deleted && it.status >= 1 }
        CardDialog(c = c, onDismiss = { confirmDelete = false }) {
            Text(
                text = if (count == 1) "Delete message?" else "Delete $count messages?",
                color = c.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(12.dp))
            PillButton(text = "Delete for me", c = c, filled = false, danger = true) {
                val ids = selectedMessages.map { it.id }
                confirmDelete = false
                selected = emptySet()
                scope.launch { db.deleteMessagesForMe(peerId, ids) }
            }
            if (canDeleteForEveryone) {
                PillButton(text = "Delete for everyone", c = c, filled = false, danger = true) {
                    val ids = selectedMessages.map { it.id }
                    confirmDelete = false
                    selected = emptySet()
                    scope.launch {
                        var failed = false
                        for (id in ids) {
                            val done = if (isGroup) Groups.deleteForEveryone(context, peerId, id)
                            else ChatClient.deleteForEveryone(peerId, id)
                            if (!done) failed = true
                        }
                        if (failed) {
                            Toast.makeText(
                                context,
                                "You need an internet connection to delete for everyone.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
            PillButton(text = "Cancel", c = c, filled = false) { confirmDelete = false }
        }
    }

    // ---- forward ------------------------------------------------------------------------------------------
    if (showForward) {
        ForwardDialog(
            c = c,
            onDismiss = { showForward = false },
            onPick = { targetId, targetName ->
                showForward = false
                val picked = selectedMessages.filter { !it.deleted }.sortedBy { it.time }
                val known = files
                selected = emptySet()
                scope.launch {
                    var error: String? = null
                    picked.forEach { m ->
                        val meta = Attach.parse(m.body)
                        if (meta == null) {
                            ChatClient.sendText(targetId, targetName, m.body, forwarded = true)
                        } else {
                            val row = known[m.id]
                            val source = row?.takeIf { it.outgoing || it.state == FileRow.DONE }?.path
                            error = if (source == null) "A file that has not arrived yet can't be forwarded."
                            else FileTransfers.sendCopy(
                                context, targetId, targetName, File(source), meta, forwarded = true
                            ) ?: error
                        }
                    }
                    Toast.makeText(context, error ?: "Forwarded", Toast.LENGTH_LONG).show()
                }
            }
        )
    }
}

// ---- pieces ---------------------------------------------------------------------------------

@Composable
private fun ForwardDialog(c: AppColors, onDismiss: () -> Unit, onPick: (peerId: String, peerName: String) -> Unit) {
    val context = LocalContext.current
    var chats by remember { mutableStateOf<List<ChatRow>>(emptyList()) }
    LaunchedEffect(Unit) { chats = LocalDb.get(context).recentChats().filter { !it.archived } }

    CardDialog(c = c, onDismiss = onDismiss) {
        Text(text = "Forward to...", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        if (chats.isEmpty()) {
            Text(text = "You have no other chats yet.", color = c.soft, fontSize = 15.sp)
        } else {
            LazyColumn(modifier = Modifier.heightIn(max = 340.dp)) {
                items(chats, key = { it.chatId }) { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(row.chatId, row.name) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(
                            label = initials(row.name),
                            seed = row.chatId,
                            size = 40.dp,
                            photo = PeerProfiles.photo(context, row.chatId)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = row.name.ifBlank { AccountIds.pretty(row.chatId) },
                            color = c.text,
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        PillButton(text = "Cancel", c = c, filled = false, onClick = onDismiss)
    }
}

@Composable
private fun AttachChoice(label: String, icon: ImageVector, color: Color, c: AppColors, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(60.dp).clip(CircleShape).background(color)
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(label, color = c.text, fontSize = 13.sp)
    }
}

@Composable
private fun DayChip(label: String, c: AppColors) {
    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(
            text = label,
            color = c.text,
            fontSize = 12.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(c.line)
                .padding(horizontal = 12.dp, vertical = 3.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    m: MessageRow,
    c: AppColors,
    dark: Boolean,
    myUid: String,
    file: FileRow?,
    percent: Int?,
    selecting: Boolean,
    selected: Boolean,
    senderName: String,
    replyName: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val bg = if (m.mine) Marigold else if (dark) Color(0xFF1F2B4A) else Color.White
    val fg = if (m.mine) Navy else c.text
    val shape = if (m.mine) {
        RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomEnd = 4.dp, bottomStart = 16.dp)
    } else {
        RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 4.dp)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) ReadBlue.copy(alpha = 0.20f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 2.dp),
        contentAlignment = if (m.mine) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(shape)
                .background(bg)
                .padding(start = 12.dp, end = 12.dp, top = 7.dp, bottom = 5.dp)
        ) {
            if (m.deleted) {
                Text(
                    text = if (m.mine) "You deleted this message" else "This message was deleted",
                    color = fg.copy(alpha = 0.6f),
                    fontSize = 15.sp,
                    fontStyle = FontStyle.Italic
                )
            } else {
                if (senderName.isNotEmpty()) {
                    Text(text = senderName, color = ReadBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                if (m.forwarded) {
                    Text(
                        text = "↪ Forwarded",
                        color = fg.copy(alpha = 0.6f),
                        fontSize = 11.sp,
                        fontStyle = FontStyle.Italic
                    )
                }
                if (m.replyId.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(fg.copy(alpha = 0.10f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (m.replyFrom == myUid) "You" else replyName,
                            color = if (m.mine) Navy.copy(alpha = 0.8f) else ReadBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = m.replyText,
                            color = fg.copy(alpha = 0.8f),
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val meta = Attach.parse(m.body)
                if (meta != null) {
                    FileContent(m, meta, file, percent, fg, selecting, onSelect = onClick, onLongPress = onLongClick)
                } else {
                    LinkText(m.body, fg, if (m.mine) Navy else ReadBlue, tappable = !selecting)
                }
            }
            Row(
                modifier = Modifier.align(Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (m.starred) {
                    Text(text = "★", color = fg.copy(alpha = 0.7f), fontSize = 11.sp)
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(m.time)),
                    color = fg.copy(alpha = 0.6f),
                    fontSize = 11.sp
                )
                if (m.mine && !m.deleted) {
                    Spacer(Modifier.width(4.dp))
                    if (m.status >= 0 && file != null && file.state != FileRow.DONE) {
                        Icon(
                            AppIcons.Clock, contentDescription = "Waiting",
                            tint = fg.copy(alpha = 0.6f), modifier = Modifier.size(12.dp)
                        )
                    } else {
                        Ticks(m.status, fg)
                    }
                }
            }
        }
    }
}

/** ... sending, ✓ sent, ✓✓ delivered, blue ✓✓ read, ! failed. */
@Composable
private fun Ticks(status: Int, base: Color) {
    when (status) {
        -1 -> Text("!", color = FailedRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        0 -> Text("...", color = base.copy(alpha = 0.6f), fontSize = 11.sp)
        1 -> Text("✓", color = base.copy(alpha = 0.6f), fontSize = 12.sp)
        2 -> Text("✓✓", color = base.copy(alpha = 0.6f), fontSize = 12.sp)
        else -> Text("✓✓", color = ReadBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

private fun sameDay(a: Long, b: Long): Boolean {
    val x = Calendar.getInstance().apply { timeInMillis = a }
    val y = Calendar.getInstance().apply { timeInMillis = b }
    return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR)
}

private fun dayLabel(millis: Long): String {
    val now = System.currentTimeMillis()
    return when {
        sameDay(millis, now) -> "Today"
        sameDay(millis, now - 24L * 60 * 60 * 1000) -> "Yesterday"
        else -> SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(millis))
    }
}
