package com.tohnna.emaindi

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

/** Message text in which web links can be tapped (not while you are selecting messages). */
@Composable
fun LinkText(text: String, color: Color, linkColor: Color, tappable: Boolean) {
    val styled = buildAnnotatedString {
        append(text)
        val style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
        Links.find(text).forEach {
            if (tappable) addLink(LinkAnnotation.Url(it.url, TextLinkStyles(style = style)), it.start, it.end)
            else addStyle(style, it.start, it.end)
        }
    }
    Text(text = styled, color = color, fontSize = 16.sp)
}

/** A call shown in the chat, like WhatsApp. Tap it to call again. */
@Composable
fun CallBubble(call: CallRow, c: AppColors, onClick: () -> Unit) {
    val missed = !call.answered
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        contentAlignment = if (call.outgoing) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(c.surface)
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (call.outgoing) AppIcons.CallMade else AppIcons.CallReceived,
                contentDescription = null,
                tint = if (missed) c.danger else OnlineGreen,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = if (missed && !call.outgoing) "Missed voice call" else "Voice call",
                    color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                )
                val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(call.time))
                val detail = if (call.answered) clock(call.seconds) else if (call.outgoing) "No answer" else "Tap to call back"
                Text(text = "$detail  ·  $time", color = c.soft, fontSize = 12.sp)
            }
        }
    }
}
