package com.tohnna.emaindi

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.tohnna.emaindi.ui.theme.Marigold
import com.tohnna.emaindi.ui.theme.Navy
import kotlinx.coroutines.launch

/** The pages inside Settings. MAIN is the menu; the others open from it. */
private enum class SettingsPage(val title: String) {
    MAIN("Settings"),
    PROFILE("Profile"),
    PRIVACY("Privacy"),
    APPEARANCE("Appearance"),
    STORAGE("Storage and backup")
}

// =====================================================================================
//  Settings screen: top bar + whichever page is open
// =====================================================================================

@Composable
fun SettingsScreen(
    name: String,
    phone: String,
    onNameChanged: (String) -> Unit,
    onBack: () -> Unit,
    onOpenLinkedDevices: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val dark = isDarkTheme()
    val c = colorsFor(dark)

    SystemBarIcons(darkStatusIcons = false, darkNavIcons = !dark)

    var page by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
    val photo = remember(ProfilePhoto.version) { ProfilePhoto.load(context) }

    // The phone's back button returns to the menu first.
    BackHandler(enabled = page != SettingsPage.MAIN) { page = SettingsPage.MAIN }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.paper)
    ) {
        ScreenTopBar(
            title = page.title,
            c = c,
            onBack = { if (page == SettingsPage.MAIN) onBack() else page = SettingsPage.MAIN }
        )

        when (page) {
            SettingsPage.MAIN -> PageBody {
                MainMenu(
                    name = name,
                    phone = phone,
                    photo = { size -> Avatar(label = initials(name), seed = phone, size = size.dp, photo = photo) },
                    c = c,
                    onOpen = { page = it },
                    onOpenLinkedDevices = onOpenLinkedDevices,
                    onSignOut = onSignOut
                )
            }

            SettingsPage.PROFILE -> {
                // Created here so the picture picker stays tied to the Profile page.
                val scope = rememberCoroutineScope()
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri != null) {
                        scope.launch {
                            if (!ProfilePhoto.saveFrom(context, uri)) {
                                Toast.makeText(context, "Couldn't use that picture.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                PageBody {
                    ProfilePage(
                        name = name,
                        phone = phone,
                        photo = { size -> Avatar(label = initials(name), seed = phone, size = size.dp, photo = photo) },
                        c = c,
                        dark = dark,
                        onPickPhoto = {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        onNameChanged = onNameChanged
                    )
                }
            }

            SettingsPage.PRIVACY -> PageBody { PrivacyPage(phone, c) }
            SettingsPage.APPEARANCE -> PageBody { AppearancePage(c) }
            SettingsPage.STORAGE -> PageBody { StoragePage(phone, c, dark) }
        }
    }
}

/** Scrollable area under the top bar. Each page gets its own scroll position. */
@Composable
private fun ColumnScope.PageBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(bottom = 24.dp),
        content = content
    )
}

// =====================================================================================
//  Main menu
// =====================================================================================

@Composable
private fun MainMenu(
    name: String,
    phone: String,
    photo: @Composable (Int) -> Unit,
    c: AppColors,
    onOpen: (SettingsPage) -> Unit,
    onOpenLinkedDevices: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    var confirmSignOut by remember { mutableStateOf(false) }

    // Profile header
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surface)
            .clickable { onOpen(SettingsPage.PROFILE) }
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        photo(64)
        Spacer(Modifier.size(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = name.ifBlank { "Your name" }, color = c.text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(text = phone, color = c.soft, fontSize = 14.sp)
        }
        Text(text = "›", color = c.soft, fontSize = 24.sp)
    }

    SectionTitle("Account", c)
    SettingRow(title = "Privacy", subtitle = "Online status, blue ticks", c = c, arrow = true) {
        onOpen(SettingsPage.PRIVACY)
    }
    SettingRow(title = "Linked devices", subtitle = "Use emaindi on a computer", c = c, arrow = true, onClick = onOpenLinkedDevices)

    SectionTitle("App", c)
    SettingRow(title = "Appearance", subtitle = "Theme", c = c, arrow = true) {
        onOpen(SettingsPage.APPEARANCE)
    }
    NotificationsRow(c)
    CameraAccessRow(c)
    PermissionsRow(c)
    SettingRow(title = "Storage and backup", subtitle = "Chats on this phone, Gmail", c = c, arrow = true) {
        onOpen(SettingsPage.STORAGE)
    }

    Spacer(Modifier.height(24.dp))
    SettingRow(title = "Sign out", c = c, danger = true) { confirmSignOut = true }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = c.surface,
            title = { Text("Sign out?", color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Your chats are stored on this phone only. Signing out removes them from this phone, " +
                        "and they can't be restored yet.",
                    color = c.soft
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmSignOut = false; onSignOut() }) {
                    Text("Sign out", color = c.danger, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) {
                    Text("Cancel", color = c.text, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

// =====================================================================================
//  Profile page: picture, name, phone, about
// =====================================================================================

@Composable
private fun ProfilePage(
    name: String,
    phone: String,
    photo: @Composable (Int) -> Unit,
    c: AppColors,
    dark: Boolean,
    onPickPhoto: () -> Unit,
    onNameChanged: (String) -> Unit
) {
    val context = LocalContext.current
    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    var editingName by remember { mutableStateOf(false) }
    var nameField by remember { mutableStateOf(name) }
    var savingName by remember { mutableStateOf(false) }

    var savedBio by remember { mutableStateOf(ProfileStore.cachedBio(context, phone)) }
    var bioField by remember { mutableStateOf(savedBio) }
    var savingBio by remember { mutableStateOf(false) }
    LaunchedEffect(phone) {
        ProfileStore.loadSettings(context, phone) { bio, _, _ ->
            savedBio = bio
            if (bioField.isBlank()) bioField = bio
        }
    }

    // Picture, name, phone
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surface)
            .padding(vertical = 24.dp, horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.clickable(onClick = onPickPhoto)) {
            photo(104)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Marigold),
                contentAlignment = Alignment.Center
            ) {
                Icon(AppIcons.Camera, contentDescription = "Change picture", tint = Navy, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.height(14.dp))

        if (editingName) {
            OutlinedTextField(
                value = nameField,
                onValueChange = { nameField = it.take(40) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Your name") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done
                ),
                colors = fieldColors(c, dark)
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { editingName = false; nameField = name }) {
                    Text("Cancel", color = c.soft, fontWeight = FontWeight.Bold)
                }
                TextButton(
                    enabled = nameField.trim().length >= 2 && !savingName,
                    onClick = {
                        savingName = true
                        val newName = nameField.trim()
                        ProfileStore.saveName(context, phone, newName) { ok ->
                            savingName = false
                            if (ok) {
                                onNameChanged(newName)
                                editingName = false
                            } else {
                                toast("Couldn't save your name. Check your connection.")
                            }
                        }
                    }
                ) {
                    Text(if (savingName) "Saving..." else "Save", color = c.text, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            Text(text = name.ifBlank { "Your name" }, color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = { nameField = name; editingName = true }) {
                Text("Edit name", color = c.soft, fontWeight = FontWeight.SemiBold)
            }
        }
        Text(text = phone, color = c.soft, fontSize = 15.sp)
    }

    // About
    SectionTitle("About", c)
    SectionCard(c) {
        OutlinedTextField(
            value = bioField,
            onValueChange = { bioField = it.take(140) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Bio") },
            placeholder = { Text("Hey there! I am using emaindi.", color = c.soft) },
            maxLines = 3,
            shape = RoundedCornerShape(14.dp),
            colors = fieldColors(c, dark)
        )
        Spacer(Modifier.height(4.dp))
        Text(text = "${bioField.length}/140", color = c.soft, fontSize = 12.sp)
        if (bioField.trim() != savedBio) {
            Spacer(Modifier.height(8.dp))
            PillButton(text = if (savingBio) "Saving..." else "Save bio", c = c, filled = !savingBio) {
                if (!savingBio) {
                    savingBio = true
                    val newBio = bioField.trim()
                    ProfileStore.saveBio(context, phone, newBio) { ok ->
                        savingBio = false
                        if (ok) {
                            savedBio = newBio
                            bioField = newBio
                        } else {
                            toast("Couldn't save. Check your connection.")
                        }
                    }
                }
            }
        }
    }
}

// =====================================================================================
//  Privacy page: online status, blue ticks
// =====================================================================================

@Composable
private fun PrivacyPage(phone: String, c: AppColors) {
    val context = LocalContext.current
    var showOnline by remember { mutableStateOf(ProfileStore.cachedShowOnline(context)) }
    var readReceipts by remember { mutableStateOf(ProfileStore.cachedReadReceipts(context)) }
    LaunchedEffect(phone) {
        ProfileStore.loadSettings(context, phone) { _, online, receipts ->
            showOnline = online
            readReceipts = receipts
        }
    }

    fun save(online: Boolean, receipts: Boolean) {
        ProfileStore.savePrivacy(context, phone, online, receipts) { ok ->
            if (!ok) Toast.makeText(context, "Couldn't save. Check your connection.", Toast.LENGTH_SHORT).show()
        }
        // The choice is saved on the phone straight away: tell the server now, so the green dot
        // appears or disappears for your friends at once.
        ChatClient.refreshPresence()
    }

    SectionTitle("Who can see what", c)
    SwitchRow(
        title = "Online status",
        subtitle = "Friends see a green dot next to your name when you are online.",
        checked = showOnline,
        c = c,
        onChange = { on ->
            showOnline = on
            save(on, readReceipts)
        }
    )
    SwitchRow(
        title = "Blue ticks",
        subtitle = "Friends see blue ticks when you have read their message.",
        checked = readReceipts,
        c = c,
        onChange = { on ->
            readReceipts = on
            save(showOnline, on)
        }
    )
}

// =====================================================================================
//  Appearance page: theme
// =====================================================================================

@Composable
private fun AppearancePage(c: AppColors) {
    val context = LocalContext.current

    SectionTitle("Theme", c)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surface)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ThemeMode.entries.forEach { option ->
            val on = option == ThemeStore.mode
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (on) c.chipOn else Color.Transparent)
                    .border(1.dp, if (on) c.chipOn else c.line, RoundedCornerShape(50))
                    .clickable { ThemeStore.set(context, option) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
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

// =====================================================================================
//  Storage and backup page: chats on this phone, Gmail
// =====================================================================================

@Composable
private fun StoragePage(phone: String, c: AppColors, dark: Boolean) {
    val context = LocalContext.current

    var chatCount by remember { mutableStateOf(0) }
    var dbBytes by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        val db = LocalDb.get(context)
        chatCount = db.chatCount()
        dbBytes = db.sizeBytes()
    }

    var savedEmail by remember { mutableStateOf(ProfileStore.cachedEmail(context, phone).orEmpty()) }
    var emailField by remember { mutableStateOf(savedEmail) }
    var savingEmail by remember { mutableStateOf(false) }
    var emailMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(phone) {
        ProfileStore.loadEmail(context, phone) { email ->
            if (email != null) {
                savedEmail = email
                if (emailField.isBlank()) emailField = email
            }
        }
    }

    SectionTitle("Storage", c)
    SettingRow(
        title = "Chats on this phone",
        subtitle = "$chatCount ${if (chatCount == 1) "chat" else "chats"}, " +
            Formatter.formatShortFileSize(context, dbBytes),
        c = c
    )

    SectionTitle("Backup account", c)
    SectionCard(c) {
        OutlinedTextField(
            value = emailField,
            onValueChange = { emailField = it.take(100); emailMessage = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Gmail address") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
            colors = fieldColors(c, dark)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Used later to back up your chats to your Google account.",
            color = c.soft,
            fontSize = 13.sp
        )
        val cleaned = emailField.trim().lowercase()
        val validEmail = cleaned.endsWith("@gmail.com") && cleaned.length > "@gmail.com".length
        val changed = cleaned != savedEmail
        if (emailMessage != null) {
            Spacer(Modifier.height(6.dp))
            Text(text = emailMessage.orEmpty(), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        if (changed && cleaned.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            PillButton(
                text = if (savingEmail) "Saving..." else "Save Gmail",
                c = c,
                filled = validEmail && !savingEmail
            ) {
                if (!validEmail) {
                    emailMessage = "Enter a Gmail address that ends with @gmail.com."
                } else if (!savingEmail) {
                    savingEmail = true
                    ProfileStore.saveEmail(context, phone, cleaned) { ok ->
                        savingEmail = false
                        if (ok) {
                            savedEmail = cleaned
                            emailField = cleaned
                            emailMessage = "Saved."
                        } else {
                            emailMessage = "Couldn't save. Check your connection and try again."
                        }
                    }
                }
            }
        }
    }
}

// =====================================================================================
//  Notifications
// =====================================================================================

@Composable
private fun NotificationsRow(c: AppColors) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }

    // Check again when the person comes back from the phone's notification settings.
    val owner = context.findActivity() as? LifecycleOwner
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                enabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    SettingRow(
        title = "Notifications",
        subtitle = if (enabled) "On. Tap to open the phone's notification settings." else "Off. Tap to turn them on.",
        c = c
    ) {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        )
    }
}

// =====================================================================================
//  Camera access: asks the phone for permission, and shows whether it is on
// =====================================================================================

private fun hasCameraAccess(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun openAppSettings(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", context.packageName, null))
    )
}

@Composable
private fun CameraAccessRow(c: AppColors) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasCameraAccess(context)) }

    // Check again when the person comes back from the phone's settings page.
    val owner = context.findActivity() as? LifecycleOwner
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = hasCameraAccess(context)
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        if (!ok) {
            val activity = context.findActivity()
            val canAskAgain = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
            if (canAskAgain) {
                Toast.makeText(context, "Camera access is still off.", Toast.LENGTH_SHORT).show()
            } else {
                // The phone will not ask again, so take the person to the page where it can be turned on.
                Toast.makeText(context, "Turn on Camera in the app's permissions.", Toast.LENGTH_LONG).show()
                openAppSettings(context)
            }
        }
    }

    SwitchRow(
        title = "Camera access",
        subtitle = if (granted) "On. Used only to scan QR codes." else "Off. Turn on to scan QR codes.",
        checked = granted,
        c = c,
        onChange = { turnOn ->
            if (turnOn) {
                // Opens the phone's own permission pop-up.
                request.launch(Manifest.permission.CAMERA)
            } else {
                // An app cannot switch off its own permission: the phone's settings page does that.
                Toast.makeText(context, "Turn off Camera in the app's permissions.", Toast.LENGTH_LONG).show()
                openAppSettings(context)
            }
        }
    )
}

// =====================================================================================
//  All permissions at once
// =====================================================================================

@Composable
private fun PermissionsRow(c: AppColors) {
    val context = LocalContext.current
    var missing by remember { mutableStateOf(AppPermissions.missing(context)) }

    // Check again when the person comes back from the phone's settings page.
    val owner = context.findActivity() as? LifecycleOwner
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) missing = AppPermissions.missing(context)
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        missing = AppPermissions.missing(context)
        if (missing.isNotEmpty()) {
            val activity = context.findActivity()
            val canAskAgain = activity != null &&
                missing.any { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
            if (!canAskAgain) {
                // The phone will not ask again, so open the page where each one can be turned on.
                Toast.makeText(context, "Turn them on in the app's permissions.", Toast.LENGTH_LONG).show()
                openAppSettings(context)
            }
        }
    }

    val total = AppPermissions.items().size
    val allowed = remember(missing) { AppPermissions.allowedCount(context) }
    val notDeclared = remember { AppPermissions.notDeclared(context) }
    SettingRow(
        title = "Permissions",
        subtitle = if (notDeclared.isNotEmpty()) {
            "This installed version of emaindi doesn't contain the permission for: " +
                notDeclared.joinToString { it.title } +
                ". Update AndroidManifest.xml, then uninstall and install the app again."
        } else if (missing.isEmpty()) {
            "All $total allowed. Tap to review them."
        } else {
            "$allowed of $total allowed. Tap to allow the rest."
        },
        c = c
    ) {
        if (missing.isEmpty()) openAppSettings(context) else request.launch(missing.toTypedArray())
    }
}

// =====================================================================================
//  Shared pieces
// =====================================================================================

@Composable
private fun SectionTitle(text: String, c: AppColors) {
    Text(
        text = text.uppercase(),
        color = c.soft,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp)
    )
}

@Composable
private fun SectionCard(c: AppColors, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surface)
            .padding(16.dp),
        content = content
    )
}

@Composable
private fun SettingRow(
    title: String,
    c: AppColors,
    subtitle: String? = null,
    danger: Boolean = false,
    arrow: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surface)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (danger) c.danger else c.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (subtitle != null) {
                Text(text = subtitle, color = c.soft, fontSize = 14.sp)
            }
        }
        if (arrow) {
            Text(text = "›", color = c.soft, fontSize = 24.sp)
        }
    }
}

@Composable
private fun fieldColors(c: AppColors, dark: Boolean) = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = c.paper,
    unfocusedContainerColor = c.paper,
    focusedTextColor = c.text,
    unfocusedTextColor = c.text,
    focusedBorderColor = if (dark) Marigold else Navy,
    unfocusedBorderColor = c.line,
    focusedLabelColor = c.text,
    unfocusedLabelColor = c.soft,
    cursorColor = c.text
)

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    c: AppColors,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(text = subtitle, color = c.soft, fontSize = 14.sp)
        }
        Spacer(Modifier.size(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = OnlineGreen,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = c.soft
            )
        )
    }
}