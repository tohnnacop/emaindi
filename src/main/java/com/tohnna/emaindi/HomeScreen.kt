package com.tohnna.emaindi

import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tohnna.emaindi.ui.theme.EmaindiTheme
import com.tohnna.emaindi.ui.theme.Marigold
import com.tohnna.emaindi.ui.theme.Navy
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class HomeTab { Chats, Calls }
private enum class HomeFilter(val label: String) { All("All"), Unread("Unread"), Groups("Groups") }

/** What the pop-up after scanning someone's QR code shows. */
private sealed interface ScanState {
    data object Looking : ScanState
    data class Found(val phone: String, val name: String) : ScanState
    data object NotFound : ScanState
    data object Failed : ScanState
}

/** Result of typing a phone number in the search bar. */
private sealed interface NumberSearch {
    data object Idle : NumberSearch
    data object Searching : NumberSearch
    data class Found(val phone: String, val name: String) : NumberSearch
    data object NotFound : NumberSearch
    data object Self : NumberSearch
    data object Failed : NumberSearch
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    name: String,
    phone: String,
    onOpenSettings: () -> Unit,
    onOpenLinkedDevices: () -> Unit,
    onOpenChat: (peerId: String, peerName: String) -> Unit,
    onOpenStarred: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val db = remember { LocalDb.get(context) }
    val dark = isDarkTheme()
    val c = colorsFor(dark)
    val scope = rememberCoroutineScope()

    // Top bar is always navy (light icons). The bottom bar follows light or dark mode.
    SystemBarIcons(darkStatusIcons = false, darkNavIcons = !dark)

    val photo = remember(ProfilePhoto.version) { ProfilePhoto.load(context) }

    // Chats come from the phone database, one small page. It updates only when something changes.
    var chats by remember { mutableStateOf<List<ChatRow>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var calls by remember { mutableStateOf<List<CallRow>>(emptyList()) }
    LaunchedEffect(Unit) {
        calls = db.recentCalls()
        db.changes.collect { calls = db.recentCalls() }
    }
    LaunchedEffect(Unit) {
        chats = db.recentChats()
        loaded = true
        db.changes.collect { chats = db.recentChats() }
    }

    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(HomeFilter.All) }
    var tab by rememberSaveable { mutableStateOf(HomeTab.Chats) }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var newGroup by remember { mutableStateOf(false) }
    var selMenuOpen by remember { mutableStateOf(false) }
    var showMyQr by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var scanState by remember { mutableStateOf<ScanState?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var selectedCalls by remember { mutableStateOf(setOf<String>()) }       // Calls tab: long-pressed calls
    var confirmDeleteCalls by remember { mutableStateOf(false) }
    var confirmClearCalls by remember { mutableStateOf(false) }
    var numberSearch by remember { mutableStateOf<NumberSearch>(NumberSearch.Idle) }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    fun soon(what: String) = toast("$what is coming soon")

    // ---- the search bar finds accounts by number, even without the country code ---------
    val typedIsNumber = query.trim().isNotEmpty() &&
        query.trim().all { it.isDigit() || it == '+' || it == ' ' || it == '-' }
    LaunchedEffect(query) {
        val candidates = if (typedIsNumber) AccountIds.candidates(query) else emptyList()
        if (candidates.isEmpty()) {
            numberSearch = NumberSearch.Idle
            return@LaunchedEffect
        }
        numberSearch = NumberSearch.Searching
        delay(450)   // wait until the person stops typing
        var result: NumberSearch = NumberSearch.NotFound
        for (id in candidates) {
            if (id == phone) {
                result = NumberSearch.Self
                break
            }
            val found = ProfileStore.lookupNow(id)
            if (found is LookupResult.Found) {
                result = NumberSearch.Found(id, found.name)
                break
            }
            if (found is LookupResult.Failed) {
                result = NumberSearch.Failed
                break
            }
        }
        numberSearch = result
    }

    // ---- a QR code was scanned: find out whose it is ---------------------------------------
    fun onScanned(text: String) {
        val t = text.trim()
        val id = if (t.startsWith(AccountIds.QR_PREFIX)) t.removePrefix(AccountIds.QR_PREFIX).trim() else ""
        if (!AccountIds.AccountIdPattern.matches(id)) {
            toast("This is not an emaindi account QR code.")
            return
        }
        if (id == phone) {
            toast("That's your own QR code.")
            return
        }
        scanState = ScanState.Looking
        ProfileStore.lookup(id) { result ->
            scanState = when (result) {
                is LookupResult.Found -> ScanState.Found(id, result.name)
                LookupResult.NotFound -> ScanState.NotFound
                LookupResult.Failed -> ScanState.Failed
            }
        }
    }

    // ---- lists ----------------------------------------------------------------------------------
    val archivedCount = chats.count { it.archived }
    val pinnedCount = chats.count { it.pinned && !it.archived }
    val totalUnread = chats.sumOf { if (it.archived || it.muted) 0 else it.unread }
    val q = query.trim().lowercase()
    val visible = remember(chats, q, filter, showArchived) {
        chats.filter { row ->
            if (row.archived != showArchived) return@filter false
            val passesFilter = when (filter) {
                HomeFilter.All -> true
                HomeFilter.Unread -> row.unread > 0
                HomeFilter.Groups -> Groups.isGroup(row.chatId)
            }
            passesFilter && (q.isEmpty() ||
                row.name.lowercase().contains(q) ||
                row.chatId.lowercase().contains(q) ||
                row.lastMessage.lowercase().contains(q))
        }
    }

    // ---- green dots: follow whether the people in the list are online (the first 15) -----------------
    val onlinePeers by ChatClient.onlinePeers.collectAsState()
    val watchIds = remember(visible) { visible.filter { !Groups.isGroup(it.chatId) }.take(15).map { it.chatId }.toSet() }
    LaunchedEffect(watchIds) { ChatClient.setWatching("home", watchIds) }
    DisposableEffect(Unit) { onDispose { ChatClient.setWatching("home", emptySet()) } }

    // ---- selection (long press) -----------------------------------------------------------------
    val selecting = selected.isNotEmpty()
    val selectedRows = chats.filter { it.chatId in selected }

    fun toggleSelected(id: String) {
        selected = if (id in selected) selected - id else selected + id
    }

    // A chat that disappeared (deleted somewhere else) can't stay selected.
    LaunchedEffect(chats) {
        if (selected.isNotEmpty()) selected = selected.filter { id -> chats.any { it.chatId == id } }.toSet()
    }
    // Leaving an empty archive goes back to the main list.
    LaunchedEffect(archivedCount) {
        if (showArchived && archivedCount == 0) showArchived = false
    }

    // A call that disappeared can't stay selected.
    LaunchedEffect(calls) {
        if (selectedCalls.isNotEmpty()) selectedCalls = selectedCalls.filter { id -> calls.any { it.id == id } }.toSet()
    }
    val selectingCalls = selectedCalls.isNotEmpty()

    BackHandler(enabled = scanning || selecting || selectingCalls || showArchived) {
        when {
            scanning -> scanning = false
            selectingCalls -> selectedCalls = emptySet()
            selecting -> selected = emptySet()
            showArchived -> showArchived = false
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(c.surface)
        ) {
            // ---- top bar --------------------------------------------------------------------
            if (selectingCalls) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.top)
                        .statusBarsPadding()
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { selectedCalls = emptySet() }) {
                        Icon(AppIcons.Close, contentDescription = "Cancel", tint = Color.White)
                    }
                    Text(
                        text = selectedCalls.size.toString(),
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 4.dp)
                    )
                    IconButton(onClick = { confirmDeleteCalls = true }) {
                        Icon(AppIcons.Delete, contentDescription = "Delete", tint = Color.White)
                    }
                }
            } else if (selecting) {
                val allPinned = selectedRows.isNotEmpty() && selectedRows.all { it.pinned }
                val allMuted = selectedRows.isNotEmpty() && selectedRows.all { it.muted }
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
                    if (!showArchived) {
                        IconButton(onClick = {
                            val ids = selected.toList()
                            if (allPinned) {
                                scope.launch { db.setPinned(ids, false); selected = emptySet() }
                            } else if (pinnedCount + selectedRows.count { !it.pinned } > 3) {
                                toast("You can pin up to 3 chats")
                            } else {
                                scope.launch { db.setPinned(ids, true); selected = emptySet() }
                            }
                        }) {
                            Icon(
                                AppIcons.Pin,
                                contentDescription = if (allPinned) "Unpin" else "Pin",
                                tint = if (allPinned) Marigold else Color.White
                            )
                        }
                    }
                    IconButton(onClick = {
                        val ids = selected.toList()
                        scope.launch {
                            db.setMuted(ids, !allMuted)
                            selected = emptySet()
                            toast(if (allMuted) "Unmuted" else "Muted")
                        }
                    }) {
                        Icon(
                            AppIcons.Mute,
                            contentDescription = if (allMuted) "Unmute" else "Mute",
                            tint = if (allMuted) Marigold else Color.White
                        )
                    }
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(AppIcons.Delete, contentDescription = "Delete", tint = Color.White)
                    }
                    IconButton(onClick = {
                        val ids = selected.toList()
                        scope.launch {
                            db.setArchived(ids, !showArchived)
                            selected = emptySet()
                            toast(if (showArchived) "Moved back to chats" else "Archived")
                        }
                    }) {
                        Icon(
                            AppIcons.Archive,
                            contentDescription = if (showArchived) "Unarchive" else "Archive",
                            tint = Color.White
                        )
                    }
                    Box {
                        IconButton(onClick = { selMenuOpen = true }) {
                            Icon(AppIcons.Dots, contentDescription = "More", tint = Color.White)
                        }
                        DropdownMenu(expanded = selMenuOpen, onDismissRequest = { selMenuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Mark as read") },
                                onClick = {
                                    selMenuOpen = false
                                    val ids = selected.toList()
                                    scope.launch { ids.forEach { db.markRead(it) }; selected = emptySet() }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Select all") },
                                onClick = {
                                    selMenuOpen = false
                                    selected = visible.map { it.chatId }.toSet()
                                }
                            )
                        }
                    }
                }
            } else if (showArchived) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.top)
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { showArchived = false }) {
                        Icon(AppIcons.Back, contentDescription = "Back", tint = Color.White)
                    }
                    Text(
                        text = "Archived",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.top)
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { showMyQr = true }) {
                        Avatar(label = initials(name), seed = phone, size = 36.dp, photo = photo)
                    }
                    Text(
                        text = "emaindi",
                        color = Marigold,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.5).sp,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 4.dp)
                    )
                    IconButton(onClick = { scanning = true }) {
                        Icon(AppIcons.Qr, contentDescription = "Scan QR code", tint = Color.White)
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(AppIcons.Dots, contentDescription = "Menu", tint = Color.White)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (tab == HomeTab.Calls) {
                                DropdownMenuItem(
                                    text = { Text("Clear call history") },
                                    enabled = calls.isNotEmpty(),
                                    onClick = { menuOpen = false; confirmClearCalls = true }
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("New group") },
                                    onClick = { menuOpen = false; newGroup = true }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Linked devices") },
                                onClick = { menuOpen = false; onOpenLinkedDevices() }
                            )
                            DropdownMenuItem(
                                text = { Text("Starred messages") },
                                onClick = { menuOpen = false; onOpenStarred() }
                            )
                            if (tab == HomeTab.Chats) {
                                DropdownMenuItem(
                                    text = { Text(if (totalUnread > 0) "Read all ($totalUnread)" else "Read all") },
                                    onClick = {
                                        menuOpen = false
                                        scope.launch { chats.filter { it.unread > 0 }.forEach { db.markRead(it.chatId) } }
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Settings") },
                                onClick = { menuOpen = false; onOpenSettings() }
                            )
                        }
                    }
                }
            }

            if (tab == HomeTab.Chats) {
                // ---- search (finds accounts by number too) ---------------------------------
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(60) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    placeholder = { Text("Search chats or type a phone number", color = c.soft) },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = c.paper,
                        unfocusedContainerColor = c.paper,
                        focusedTextColor = c.text,
                        unfocusedTextColor = c.text,
                        focusedBorderColor = if (dark) Marigold else Navy,
                        unfocusedBorderColor = c.line,
                        cursorColor = c.text
                    )
                )

                // ---- filter chips ----------------------------------------------------------
                if (!showArchived) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HomeFilter.entries.forEach { option ->
                            val on = option == filter
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (on) c.chipOn else Color.Transparent)
                                    .border(1.dp, if (on) c.chipOn else c.line, RoundedCornerShape(50))
                                    .clickable { filter = option }
                                    .padding(horizontal = 15.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = option.label,
                                    color = if (on) c.chipOnText else c.soft,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }

                // ---- chat list -------------------------------------------------------------
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        // result of typing a phone number
                        if (numberSearch != NumberSearch.Idle) {
                            item(key = "number-search") {
                                NumberSearchRow(
                                    state = numberSearch,
                                    typed = query.trim(),
                                    c = c,
                                    onOpen = { id, who -> onOpenChat(id, who) }
                                )
                                HorizontalDivider(color = c.divider)
                            }
                        }

                        if (!showArchived && archivedCount > 0 && q.isEmpty() && filter == HomeFilter.All) {
                            item(key = "archived-row") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showArchived = true }
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(modifier = Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                                        Icon(AppIcons.Archive, contentDescription = null, tint = c.soft)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = "Archived",
                                        color = c.text,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 16.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(text = archivedCount.toString(), color = c.soft, fontSize = 14.sp)
                                }
                                HorizontalDivider(color = c.divider)
                            }
                        }

                        items(visible, key = { it.chatId }) { row ->
                            ChatItem(
                                row = row,
                                c = c,
                                online = row.chatId in onlinePeers,
                                photo = remember(PeerProfiles.version, row.chatId) { PeerProfiles.photo(context, row.chatId) },
                                selected = row.chatId in selected,
                                onClick = {
                                    if (selecting) toggleSelected(row.chatId) else onOpenChat(row.chatId, row.name)
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    toggleSelected(row.chatId)
                                }
                            )
                            HorizontalDivider(color = c.divider)
                        }
                    }

                    if (visible.isEmpty() && numberSearch == NumberSearch.Idle) {
                        EmptyState(
                            title = when {
                                !loaded -> ""
                                showArchived -> "No archived chats"
                                chats.none { !it.archived } -> "No chats yet"
                                else -> "No chats found"
                            },
                            hint = if (loaded && chats.isEmpty()) "Type a phone number in the search bar to find a friend." else "",
                            c = c
                        )
                    }

                    // AI button (same as the website's round "∞" button)
                    if (!selecting) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(16.dp)
                                .shadow(6.dp, CircleShape)
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(c.fab)
                                .clickable { soon("Chat with AI") },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = "∞", color = c.fabText, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (calls.isEmpty()) {
                        EmptyState(title = "No calls yet", hint = "Your call history will show here.", c = c)
                    } else {
                        CallList(
                            calls = calls,
                            c = c,
                            selected = selectedCalls,
                            onToggle = { id -> selectedCalls = if (id in selectedCalls) selectedCalls - id else selectedCalls + id },
                            onLongPress = { id ->
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                selectedCalls = if (id in selectedCalls) selectedCalls - id else selectedCalls + id
                            },
                            onOpenChat = onOpenChat
                        )
                    }
                }
            }

            // ---- bottom tabs -----------------------------------------------------------------
            HorizontalDivider(color = c.line)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .navigationBarsPadding()
            ) {
                TabButton(
                    icon = AppIcons.Chat,
                    description = "Messages",
                    selected = tab == HomeTab.Chats,
                    badge = totalUnread,
                    c = c,
                    modifier = Modifier.weight(1f),
                    onClick = { tab = HomeTab.Chats; selectedCalls = emptySet() }
                )
                TabButton(
                    icon = AppIcons.Call,
                    description = "Calls",
                    selected = tab == HomeTab.Calls,
                    badge = 0,
                    c = c,
                    modifier = Modifier.weight(1f),
                    onClick = { tab = HomeTab.Calls; selected = emptySet() }
                )
            }
        }

        // ---- our own QR scanner on top of Home ------------------------------------------------
        if (scanning) {
            ScannerScreen(
                title = "Scan QR code",
                hint = "Point the camera at a friend's emaindi QR code.",
                onResult = { text ->
                    scanning = false
                    onScanned(text)
                },
                onClose = { scanning = false }
            )
        }
    }

    if (newGroup) {
        NewGroupScreen(c = c, onClose = { newGroup = false }) { id, groupName ->
            newGroup = false
            onOpenChat(id, groupName)
        }
    }

    // ---- delete confirmation -------------------------------------------------------------------
    if (confirmDelete) {
        val count = selected.size
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = c.surface,
            title = {
                Text(
                    text = if (count == 1) "Delete this chat?" else "Delete $count chats?",
                    color = c.text,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text("The messages will be removed from this phone. This can't be undone.", color = c.soft)
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val ids = selected.toList()
                    scope.launch {
                        db.deleteChats(ids)
                        selected = emptySet()
                    }
                }) {
                    Text("Delete", color = c.danger, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Cancel", color = c.text, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // ---- delete the selected calls -------------------------------------------------------------
    if (confirmDeleteCalls) {
        val count = selectedCalls.size
        AlertDialog(
            onDismissRequest = { confirmDeleteCalls = false },
            containerColor = c.surface,
            title = {
                Text(
                    text = if (count == 1) "Delete this call?" else "Delete $count calls?",
                    color = c.text,
                    fontWeight = FontWeight.Bold
                )
            },
            text = { Text("They will be removed from your call history.", color = c.soft) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteCalls = false
                    val ids = selectedCalls.toList()
                    scope.launch {
                        db.deleteCalls(ids)
                        selectedCalls = emptySet()
                    }
                }) {
                    Text("Delete", color = c.danger, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteCalls = false }) {
                    Text("Cancel", color = c.text, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // ---- clear the whole call history ----------------------------------------------------------
    if (confirmClearCalls) {
        AlertDialog(
            onDismissRequest = { confirmClearCalls = false },
            containerColor = c.surface,
            title = { Text(text = "Clear call history?", color = c.text, fontWeight = FontWeight.Bold) },
            text = { Text("All calls will be removed from the Calls tab. Chats are not affected.", color = c.soft) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearCalls = false
                    scope.launch {
                        db.clearCallLog()
                        selectedCalls = emptySet()
                        toast("Call history cleared")
                    }
                }) {
                    Text("Clear", color = c.danger, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCalls = false }) {
                    Text("Cancel", color = c.text, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // ---- my QR code ------------------------------------------------------------------------------
    if (showMyQr) {
        CardDialog(c = c, onDismiss = { showMyQr = false }) {
            Text(text = "My QR code", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Ask a friend to scan this with the scanner on their emaindi home screen.",
                color = c.soft,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .padding(14.dp)
            ) {
                QrCode(text = AccountIds.QR_PREFIX + phone, modifier = Modifier.size(220.dp), color = Navy)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = name.ifBlank { phone },
                color = c.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(12.dp))
            PillButton(text = "View my profile", c = c, filled = false) {
                showMyQr = false
                onOpenSettings()
            }
            PillButton(text = "Close", c = c) { showMyQr = false }
        }
    }

    // ---- result of scanning someone's QR code --------------------------------------------------
    scanState?.let { state ->
        CardDialog(c = c, onDismiss = { if (state != ScanState.Looking) scanState = null }) {
            when (state) {
                ScanState.Looking -> {
                    CircularProgressIndicator(color = c.text)
                    Spacer(Modifier.height(12.dp))
                    Text(text = "Looking for this account...", color = c.text, fontSize = 16.sp)
                }
                is ScanState.Found -> {
                    Text(text = "Account found", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(16.dp))
                    Avatar(label = initials(state.name), seed = state.phone, size = 88.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = state.name.ifBlank { state.phone },
                        color = c.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(text = AccountIds.pretty(state.phone), color = c.soft, fontSize = 14.sp)
                    Spacer(Modifier.height(16.dp))
                    PillButton(text = "Message", c = c) { scanState = null; onOpenChat(state.phone, state.name) }
                    PillButton(text = "Close", c = c, filled = false) { scanState = null }
                }
                ScanState.NotFound -> {
                    Text(text = "Account not found", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "This person hasn't set up emaindi yet.",
                        color = c.soft,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    PillButton(text = "Close", c = c) { scanState = null }
                }
                ScanState.Failed -> {
                    Text(text = "Couldn't look this up", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Check your internet connection and try again.",
                        color = c.soft,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(12.dp))
                    PillButton(text = "Close", c = c) { scanState = null }
                }
            }
        }
    }
}

// ---- pieces ---------------------------------------------------------------------------------

@Composable
private fun NumberSearchRow(state: NumberSearch, typed: String, c: AppColors, onOpen: (String, String) -> Unit) {
    when (state) {
        NumberSearch.Idle -> Unit
        NumberSearch.Searching -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), color = c.soft, strokeWidth = 2.dp)
                Spacer(Modifier.width(14.dp))
                Text(text = "Looking for $typed...", color = c.soft, fontSize = 15.sp)
            }
        }
        is NumberSearch.Found -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(state.phone, state.name) }
                    .padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Avatar(label = initials(state.name), seed = state.phone, size = 48.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.name.ifBlank { AccountIds.pretty(state.phone) },
                        color = c.text,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = AccountIds.pretty(state.phone) + "  ·  on emaindi",
                        color = c.soft,
                        fontSize = 14.sp
                    )
                }
                Text(text = "Message", color = OnlineGreen, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }
        NumberSearch.NotFound -> NoticeRow("No emaindi account for $typed.", c)
        NumberSearch.Self -> NoticeRow("That's your own number.", c)
        NumberSearch.Failed -> NoticeRow("Couldn't search. Check your internet connection.", c)
    }
}

@Composable
private fun NoticeRow(text: String, c: AppColors) {
    Text(
        text = text,
        color = c.soft,
        fontSize = 15.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatItem(
    row: ChatRow,
    c: AppColors,
    online: Boolean,
    photo: ImageBitmap?,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val title = row.name.ifBlank { AccountIds.pretty(row.chatId) }
    val unread = row.unread > 0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) c.paper else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            Avatar(label = initials(row.name), seed = row.chatId, size = 48.dp, photo = photo)
            if (online && !selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(OnlineGreen)
                        .border(2.dp, c.surface, CircleShape)
                )
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(OnlineGreen),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(AppIcons.Check, contentDescription = "Selected", tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    color = c.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatTime(row.lastTime),
                    color = if (unread && !row.muted) OnlineGreen else c.soft,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.lastMessage,
                    color = c.soft,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (row.muted) {
                    Spacer(Modifier.width(6.dp))
                    Icon(AppIcons.Mute, contentDescription = "Muted", tint = c.soft, modifier = Modifier.size(16.dp))
                }
                if (row.pinned) {
                    Spacer(Modifier.width(6.dp))
                    Icon(AppIcons.Pin, contentDescription = "Pinned", tint = c.soft, modifier = Modifier.size(16.dp))
                }
                if (unread) {
                    Spacer(Modifier.width(8.dp))
                    CountBadge(row.unread, muted = row.muted, c = c)
                }
            }
        }
    }
}

@Composable
private fun TabButton(
    icon: ImageVector,
    description: String,
    selected: Boolean,
    badge: Int,
    c: AppColors,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(52.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .width(44.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(bottomStart = 3.dp, bottomEnd = 3.dp))
                    .background(Marigold)
            )
        }
        Box {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = if (selected) c.tabOn else c.soft,
                modifier = Modifier.size(26.dp)
            )
            if (badge > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(start = 14.dp, bottom = 10.dp)
                ) {
                    CountBadge(badge, muted = false, c = c)
                }
            }
        }
    }
}

@Composable
private fun CountBadge(count: Int, muted: Boolean, c: AppColors) {
    Box(
        modifier = Modifier
            .widthIn(min = 22.dp)
            .height(22.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(if (muted) c.soft else OnlineGreen)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun EmptyState(title: String, hint: String, c: AppColors) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "emaindi",
            color = c.text,
            fontSize = 34.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-1).sp
        )
        if (title.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(text = title, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        if (hint.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(text = hint, color = c.soft, fontSize = 15.sp, textAlign = TextAlign.Center)
        }
    }
}

/** Today: the time. Yesterday: the word. Older: dd/mm/yy. */
private fun formatTime(millis: Long): String {
    if (millis <= 0L) return ""
    return when {
        DateUtils.isToday(millis) ->
            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))
        DateUtils.isToday(millis + DateUtils.DAY_IN_MILLIS) -> "Yesterday"
        else -> SimpleDateFormat("dd/MM/yy", Locale.getDefault()).format(Date(millis))
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPreview() {
    EmaindiTheme {
        HomeScreen(name = "Asha Rao", phone = "+919876543210", onOpenSettings = {}, onOpenLinkedDevices = {}, onOpenChat = { _, _ -> }, onOpenStarred = {})
    }
}
