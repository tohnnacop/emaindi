package com.tohnna.emaindi

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tohnna.emaindi.ui.theme.EmaindiTheme
import com.tohnna.emaindi.ui.theme.Marigold
import com.tohnna.emaindi.ui.theme.Navy
import com.tohnna.emaindi.ui.theme.Paper

/**
 * Shown once, after the person's name is known. One button asks the phone for everything at once
 * (the phone shows its own pop-ups one after another). Every choice can be changed later in Settings.
 */
@Composable
fun PermissionsScreen(onDone: () -> Unit) {
    val context = LocalContext.current

    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        PermissionPrefs.setOffered(context)
        onDone()
    }

    fun allow() {
        val missing = AppPermissions.missing(context)
        if (missing.isEmpty()) {
            PermissionPrefs.setOffered(context)
            onDone()
        } else {
            request.launch(missing.toTypedArray())
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Marigold)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp)
        ) {
            Text(
                text = "emaindi",
                color = Navy,
                fontSize = 34.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1).sp
            )

            Spacer(Modifier.height(28.dp))

            Text(
                text = "Allow permissions",
                color = Navy,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Your phone will ask once, so nothing interrupts you later. " +
                    "You can change any of these in Settings.",
                color = Navy.copy(alpha = 0.8f),
                fontSize = 16.sp
            )

            Spacer(Modifier.height(20.dp))

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AppPermissions.items().forEach { item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Paper, RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = if (item.comingSoon) "${item.title}  ·  coming soon" else item.title,
                            color = Navy,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(text = item.why, color = Navy.copy(alpha = 0.75f), fontSize = 14.sp)
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            Button(
                onClick = { allow() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Navy, contentColor = Paper)
            ) {
                Text(text = "Allow", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }

            TextButton(
                onClick = {
                    PermissionPrefs.setOffered(context)
                    onDone()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = "Not now", color = Navy, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PermissionsScreenPreview() {
    EmaindiTheme { PermissionsScreen(onDone = {}) }
}
