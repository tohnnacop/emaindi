package com.tohnna.emaindi

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

/**
 * Places a normal call on the SIM card, straight from the app (the carrier may charge).
 * [direct] = true calls at once (needs the CALL_PHONE permission); false only opens the dialer with the
 * number filled in. If a direct call is not possible it falls back to the dialer.
 */
fun placeNormalCall(context: Context, number: String, direct: Boolean): Boolean {
    val uri = Uri.fromParts("tel", number, null)
    if (direct) {
        try {
            context.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        } catch (e: SecurityException) {
            // no permission after all: use the dialer below
        } catch (e: ActivityNotFoundException) {
            // use the dialer below
        }
    }
    return try {
        context.startActivity(Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No phone app found on this device.", Toast.LENGTH_LONG).show()
        false
    }
}

/**
 * Returns a function that calls a number on the SIM card. The first time it asks for the phone-call
 * permission; if the person refuses, the dialer opens instead so the call can still be made.
 */
@Composable
fun rememberNormalCall(): (String) -> Unit {
    val context = LocalContext.current
    var waiting by remember { mutableStateOf("") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val number = waiting
        waiting = ""
        if (number.isNotEmpty()) placeNormalCall(context, number, direct = granted)
    }
    return { number ->
        if (!number.matches(AccountIds.AccountIdPattern)) {
            Toast.makeText(context, "This chat has no phone number to call.", Toast.LENGTH_LONG).show()
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            placeNormalCall(context, number, direct = true)
        } else {
            waiting = number
            ask.launch(Manifest.permission.CALL_PHONE)
        }
    }
}

/**
 * "How do you want to call?" - an internet call in the app (free, needs internet on both phones),
 * or a normal call on the SIM card. Show it when the person taps a call button.
 */
@Composable
fun CallChoiceDialog(
    c: AppColors,
    name: String,
    peerId: String,
    onInternet: () -> Unit,
    onNormal: () -> Unit,
    onDismiss: () -> Unit
) {
    CardDialog(c = c, onDismiss = onDismiss) {
        Text(
            text = "Call " + name.ifBlank { AccountIds.pretty(peerId) },
            color = c.text,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Internet call is free and uses mobile data or Wi-Fi. A normal call uses your SIM and your carrier may charge.",
            color = c.soft,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        PillButton(text = "Internet call", c = c) { onInternet() }
        PillButton(text = "Normal call (SIM)", c = c, filled = false) { onNormal() }
        PillButton(text = "Cancel", c = c, filled = false, danger = true) { onDismiss() }
    }
}
