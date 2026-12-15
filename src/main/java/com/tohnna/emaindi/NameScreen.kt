package com.tohnna.emaindi

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tohnna.emaindi.ui.theme.EmaindiTheme
import com.tohnna.emaindi.ui.theme.Marigold
import com.tohnna.emaindi.ui.theme.Navy
import com.tohnna.emaindi.ui.theme.Paper

private val ErrorRed = Color(0xFF9B1C1C)

/** Shown once, right after a new account is created. */
@Composable
fun NameScreen(
    saving: Boolean,
    error: String?,
    onSubmit: (name: String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    val ready = name.trim().length >= 2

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
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.Top
        ) {
            Text(
                text = "emaindi",
                color = Navy,
                fontSize = 34.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1).sp
            )

            Spacer(Modifier.height(36.dp))

            Text(
                text = "What should we call you?",
                color = Navy,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "This is the name your friends will see.",
                color = Navy.copy(alpha = 0.8f),
                fontSize = 16.sp
            )

            Spacer(Modifier.height(28.dp))

            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Your name") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { if (ready && !saving) onSubmit(name.trim()) }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Paper,
                    unfocusedContainerColor = Paper,
                    focusedTextColor = Navy,
                    unfocusedTextColor = Navy,
                    focusedBorderColor = Navy,
                    unfocusedBorderColor = Navy.copy(alpha = 0.4f),
                    focusedLabelColor = Navy,
                    unfocusedLabelColor = Navy.copy(alpha = 0.7f),
                    cursorColor = Navy
                )
            )

            if (error != null) {
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Paper, RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text(text = error, color = ErrorRed, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(22.dp))

            Button(
                onClick = { onSubmit(name.trim()) },
                enabled = ready && !saving,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Navy,
                    contentColor = Paper,
                    disabledContainerColor = Navy.copy(alpha = 0.35f),
                    disabledContentColor = Paper
                )
            ) {
                if (saving) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Paper, strokeWidth = 2.dp)
                } else {
                    Text(text = "Continue", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun NameScreenPreview() {
    EmaindiTheme { NameScreen(saving = false, error = null, onSubmit = {}) }
}
