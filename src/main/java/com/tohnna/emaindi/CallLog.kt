package com.tohnna.emaindi

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

/** The Calls tab: every call, newest first. Tap a row for the chat, or the phone to call back. */
@Composable
fun CallList(calls: List<CallRow>, c: AppColors, onOpenChat: (peerId: String, peerName: String) -> Unit) {
    val context = LocalContext.current
    var target by remember { mutableStateOf<CallRow?>(null) }
    val callBack = rememberWithMic { target?.let { CallManager.call(it.peerId, it.name) } }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(calls, key = { it.id }) { call ->
            val missed = !call.outgoing && !call.answered
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenChat(call.peerId, call.name) }
                    .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Avatar(
                    label = initials(call.name), seed = call.peerId, size = 48.dp,
                    photo = remember(PeerProfiles.version, call.peerId) { PeerProfiles.photo(context, call.peerId) }
                )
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
                IconButton(onClick = {
                    target = call
                    callBack()
                }) {
                    Icon(AppIcons.Call, contentDescription = "Call", tint = c.text)
                }
            }
            HorizontalDivider(color = c.divider)
        }
    }
}
