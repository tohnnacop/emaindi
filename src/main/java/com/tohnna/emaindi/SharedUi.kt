package com.tohnna.emaindi

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.view.WindowCompat

/** A round picture, or a coloured circle with initials when there is no picture. */
@Composable
fun Avatar(label: String, seed: String, size: Dp, photo: ImageBitmap? = null) {
    if (photo != null) {
        Image(
            bitmap = photo,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
        )
        return
    }
    // A steady colour for each person, chosen from their number (same idea as the website).
    val hue = ((seed.hashCode().toLong() and 0x7fffffffL) % 360L).toFloat()
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.hsl(hue, 0.45f, 0.42f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.4f).sp
        )
    }
}

fun initials(name: String): String {
    val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return when {
        words.size >= 2 -> (words[0].first().toString() + words[1].first().toString()).uppercase()
        words.size == 1 -> words[0].first().toString().uppercase()
        else -> "#"
    }
}

/** Navy bar with a back arrow and a title (the same navy as the Home top bar). */
@Composable
fun ScreenTopBar(title: String, c: AppColors, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.top)
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(AppIcons.Back, contentDescription = "Back", tint = Color.White)
        }
        Text(
            text = title,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 4.dp)
        )
    }
}

/** A rounded card in the middle of the screen, used for pop-ups. */
@Composable
fun CardDialog(c: AppColors, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(c.surface)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content
        )
    }
}

/** Big rounded button (filled) or plain text button (ghost) for pop-ups. */
@Composable
fun PillButton(
    text: String,
    c: AppColors,
    filled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    if (filled) {
        Button(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = c.chipOn, contentColor = c.chipOnText)
        ) {
            Text(text, fontWeight = FontWeight.Bold)
        }
    } else {
        TextButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColors(contentColor = if (danger) c.danger else c.text)
        ) {
            Text(text, fontWeight = FontWeight.Bold)
        }
    }
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Sets whether the status bar (top) and navigation bar (bottom) icons are dark or light.
 * The bars themselves are see-through, so each screen's own colour shows to the very edge.
 */
@Composable
fun SystemBarIcons(darkStatusIcons: Boolean, darkNavIcons: Boolean) {
    val view = LocalView.current
    DisposableEffect(darkStatusIcons, darkNavIcons) {
        val window = view.context.findActivity()?.window
        if (window == null) {
            onDispose { }
        } else {
            val controller = WindowCompat.getInsetsController(window, view)
            val oldStatus = controller.isAppearanceLightStatusBars
            val oldNav = controller.isAppearanceLightNavigationBars
            controller.isAppearanceLightStatusBars = darkStatusIcons
            controller.isAppearanceLightNavigationBars = darkNavIcons
            // When this screen leaves, give the icons back to whatever screen is underneath.
            onDispose {
                controller.isAppearanceLightStatusBars = oldStatus
                controller.isAppearanceLightNavigationBars = oldNav
            }
        }
    }
}