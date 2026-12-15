package com.tohnna.emaindi

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

/** All messages you starred, from every chat. Tap one to open its chat. */
@Composable
fun StarredScreen(onBack: () -> Unit, onOpenChat: (peerId: String, peerName: String) -> Unit) {
    val context = LocalContext.current
    val db = remember { LocalDb.get(context) }
    val dark = isDarkTheme()
    val c = colorsFor(dark)

    SystemBarIcons(darkStatusIcons = false, darkNavIcons = !dark)

    var rows by remember { mutableStateOf<List<StarredRow>?>(null) }
    LaunchedEffect(Unit) {
        rows = db.starredMessages()
        db.changes.collect { rows = db.starredMessages() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.surface)
    ) {
        ScreenTopBar(title = "Starred messages", c = c, onBack = onBack)

        val list = rows
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            when {
                list == null -> Unit
                list.isEmpty() -> Text(
                    text = "No starred messages yet.\nTouch and hold a message in a chat, then tap the star.",
                    color = c.soft,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(32.dp)
                )
                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(list, key = { it.message.id }) { row ->
                        val m = row.message
                        val who = if (m.mine) "You" else row.chatName.ifBlank { AccountIds.pretty(m.chatId) }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenChat(m.chatId, row.chatName) }
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = "$who  ·  ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(m.time))}",
                                color = c.soft,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = Attach.label(m.body),
                                color = c.text,
                                fontSize = 16.sp,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                fontStyle = FontStyle.Normal
                            )
                        }
                        HorizontalDivider(color = c.divider)
                    }
                }
            }
        }
    }
}
