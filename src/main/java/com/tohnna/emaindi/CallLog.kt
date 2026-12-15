package com.tohnna.emaindi

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

/**
 * The Calls tab: every call, newest first.
 * Tap a row for the chat, or the phone to call back.
 * Long press a row to select it (then tap more rows to add them); the top bar then offers Delete.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CallList(
    calls: List<CallRow>,
    c: AppColors,
    selected: Set<String>,
    onToggle: (callId: String) -> Unit,
    onLongPress: (callId: String) -> Unit,
    onOpenChat: (peerId: String, peerName: String) -> Unit
) {
    val context = LocalContext.current
    var target by remember { mutableStateOf<CallRow?>(null) }
    val callBack = rememberWithMic { target?.let { CallManager.call(it.peerId, it.name) } }
    val normalCall = rememberNormalCall()
    var choice by remember { mutableStateOf<CallRow?>(null) }       // the call button was tapped: ask how to call
    choice?.let { row ->
        CallChoiceDialog(
            c = c, name = row.name, peerId = row.peerId,
            onInternet = { target = row; choice = null; callBack() },
            onNormal = { choice = null; normalCall(row.peerId) },
            onDismiss = { choice = null }
        )
    }
    val selecting = selected.isNotEmpty()

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(calls, key = { it.id }) { call ->
            val missed = !call.outgoing && !call.answered
            val isSelected = call.id in selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isSelected) c.paper else Color.Transparent)
                    .combinedClickable(
                        onClick = {
                            if (selecting) onToggle(call.id) else onOpenChat(call.peerId, call.name)
                        },
                        onLongClick = { onLongPress(call.id) }
                    )
                    .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    Avatar(
                        label = initials(call.name), seed = call.peerId, size = 48.dp,
                        photo = remember(PeerProfiles.version, call.peerId) { PeerProfiles.photo(context, call.peerId) }
                    )
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(OnlineGreen),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                AppIcons.Check, contentDescription = "Selected",
                                tint = Color.White, modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = call.name.ifBlank { AccountIds.pretty(call.peerId) },
                        color = if (missed) c.danger else c.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (call.outgoing) AppIcons.CallMade else AppIcons.CallReceived,
                            contentDescription = if (call.outgoing) "Outgoing" else "Incoming",
                            tint = if (call.answered) OnlineGreen else c.danger,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                            .format(Date(call.time))
                        Text(
                            text = if (call.answered) "$time  ·  ${clock(call.seconds)}" else time,
                            color = c.soft,
                            fontSize = 13.sp
                        )
                    }
                }
                if (selecting) {
                    // keep the row the same height while selecting, without a call button that could be hit by mistake
                    Spacer(Modifier.size(48.dp))
                } else {
                    IconButton(onClick = { choice = call }) {
                        Icon(AppIcons.Call, contentDescription = "Call", tint = c.text)
                    }
                }
            }
            HorizontalDivider(color = c.divider)
        }
    }
}
