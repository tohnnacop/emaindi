package com.tohnna.emaindi

import android.graphics.Color as AndroidColor
import android.widget.Toast
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import com.google.firebase.messaging.FirebaseMessaging
import com.tohnna.emaindi.ui.theme.EmaindiTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SPLASH_MS = 2000L

// FragmentActivity (not plain ComponentActivity): the Truecaller consent sheet needs it.
class MainActivity : FragmentActivity() {

    private lateinit var truecaller: TruecallerAuth

    // set when a notification is tapped: open that chat as soon as the app is ready
    private var chatRequest by mutableStateOf<Pair<String, String>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // See-through system bars: every screen paints its own colour all the way to the edges,
        // so the top and bottom always match the screen (and its light or dark theme).
        val transparent = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparent, navigationBarStyle = transparent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false   // no grey strip behind 3-button navigation
        }

        Notifier.ensureChannel(this)
        readChatRequest(intent)
        readCallIntent(intent)

        ThemeStore.load(this)   // light / dark choice saved on the phone
        truecaller = TruecallerAuth(this)

        setContent {
            EmaindiTheme {
                Box {
                    AppRoot(
                        startTruecaller = truecaller::start,
                        chatRequest = chatRequest,
                        onChatRequestHandled = { chatRequest = null }
                    )
                    CallOverlay()
                }
            }
        }
    }

    // A notification was tapped while the app was already open.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readChatRequest(intent)
        readCallIntent(intent)
    }

    // The incoming-call notification was tapped (or its screen took over the lock screen).
    private fun readCallIntent(intent: Intent?) {
        if (intent == null || !intent.getBooleanExtra(Notifier.EXTRA_CALL, false)) return
        // show the call over the lock screen and wake the screen (undone in onStop)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        val peer = intent.getStringExtra(Notifier.EXTRA_CALL_PEER).orEmpty()
        val sid = intent.getStringExtra(Notifier.EXTRA_CALL_SID).orEmpty()
        // if the app was closed in the meantime, bring the call screen back
        if (peer.isNotEmpty() && sid.isNotEmpty()) CallManager.restore(this, peer, sid)
        if (intent.getBooleanExtra(Notifier.EXTRA_CALL_ANSWER, false)) CallManager.accept()
        // do not answer again if the activity is re-created with the same intent
        intent.removeExtra(Notifier.EXTRA_CALL_ANSWER)
    }

    private fun readChatRequest(intent: Intent?) {
        val peer = intent?.getStringExtra(Notifier.EXTRA_PEER)
        if (!peer.isNullOrEmpty()) {
            chatRequest = peer to intent.getStringExtra(Notifier.EXTRA_NAME).orEmpty()
        }
    }

    // People see you online (green dot) only while the app is on screen.
    override fun onStart() {
        super.onStart()
        ChatClient.setForeground(true)
    }

    override fun onStop() {
        ChatClient.setForeground(false)
        // the chats must never show over the lock screen: that is only for an incoming call
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(false)
            setTurnScreenOn(false)
        }
        super.onStop()
    }
}

// Splash -> (Login) -> Checking -> (Name) -> Home -> Settings / Linked devices
private enum class Screen { Splash, Login, Checking, Name, Home, Settings, LinkedDevices, Chat, Contact, Starred }

@Composable
private fun AppRoot(
    startTruecaller: ((TruecallerResult) -> Unit) -> Unit,
    chatRequest: Pair<String, String>?,
    onChatRequestHandled: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var screen by rememberSaveable { mutableStateOf(Screen.Splash) }
    var phone by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var linkedFrom by rememberSaveable { mutableStateOf(Screen.Home) }
    var chatPeer by rememberSaveable { mutableStateOf("") }
    var chatPeerName by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var nameError by remember { mutableStateOf<String?>(null) }

    // The phone's own permission pop-ups, asked once when Home first opens (no screen of ours in between).
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    LaunchedEffect(screen) {
        if (screen == Screen.Home && !PermissionPrefs.offered(context)) {
            PermissionPrefs.setOffered(context)
            val missing = AppPermissions.missing(context)
            if (missing.isNotEmpty()) permissionRequest.launch(missing.toTypedArray())
        }
    }

    fun goHome() {
        screen = Screen.Home
    }

    // Called once the person is signed in: find out if we already know their name.
    fun enter(signedInPhone: String) {
        phone = signedInPhone
        screen = Screen.Checking
        ProfileStore.checkName(context, signedInPhone) { result ->
            when (result) {
                is NameCheck.Known -> {
                    name = result.name
                    goHome()
                }
                NameCheck.Missing -> screen = Screen.Name   // new account: ask for a name
                NameCheck.Failed -> goHome()                // offline: don't block the person
            }
        }
    }

    fun signOut() {
        ChatClient.stop()
        PushAccount.clear(context)
        FirebaseMessaging.getInstance().deleteToken()   // this phone stops getting this account's notifications
        scope.launch {
            LocalDb.get(context).clearAll()   // chats on this phone belong to this account
        }
        ProfileStore.clear(context)
        ProfilePhoto.remove(context)
        PeerProfiles.clearAll(context)
        Session.signOut()
        name = ""
        phone = ""
        screen = Screen.Login
    }

    // Splash for 2 seconds, then straight in if already signed in, otherwise Login.
    LaunchedEffect(Unit) {
        if (screen == Screen.Splash) {
            delay(SPLASH_MS)
            val savedPhone = Session.currentPhone()
            if (savedPhone != null) enter(savedPhone) else screen = Screen.Login
        }
    }

    // While signed in, keep the live connection to the server open (sending and receiving messages).
    val signedIn = screen == Screen.Home || screen == Screen.Settings ||
        screen == Screen.LinkedDevices || screen == Screen.Chat || screen == Screen.Contact ||
        screen == Screen.Starred
    LaunchedEffect(signedIn) {
        if (signedIn) {
            ChatClient.start(context)
            ProfilePhoto.syncIfNeeded(context)     // make sure friends can see your picture
        } else {
            ChatClient.stop()
        }
    }

    // A notification was tapped: open that chat once we are signed in.
    LaunchedEffect(chatRequest, screen) {
        val request = chatRequest
        if (request != null && signedIn) {
            chatPeer = request.first
            chatPeerName = request.second
            screen = Screen.Chat
            onChatRequestHandled()
        }
    }

    // Phone's back button: these screens go back instead of closing the app.
    BackHandler(
        enabled = screen == Screen.Settings || screen == Screen.LinkedDevices ||
            screen == Screen.Chat || screen == Screen.Contact || screen == Screen.Starred
    ) {
        screen = when (screen) {
            Screen.LinkedDevices -> linkedFrom
            Screen.Contact -> Screen.Chat
            else -> Screen.Home
        }
    }

    // The yellow screens use dark icons in the top and bottom bars.
    if (screen == Screen.Splash || screen == Screen.Checking || screen == Screen.Login || screen == Screen.Name) {
        SystemBarIcons(darkStatusIcons = true, darkNavIcons = true)
    }

    when (screen) {
        Screen.Splash, Screen.Checking -> SplashScreen()

        Screen.Login -> LoginScreen(
            startTruecaller = startTruecaller,
            onLoggedIn = { loggedInPhone -> enter(loggedInPhone) }
        )

        Screen.Name -> NameScreen(
            saving = saving,
            error = nameError,
            onSubmit = { entered ->
                saving = true
                nameError = null
                ProfileStore.saveName(context, phone, entered) { ok ->
                    saving = false
                    if (ok) {
                        name = entered
                        goHome()
                    } else {
                        nameError = "Couldn't save your name. Check your connection and try again."
                    }
                }
            }
        )

        Screen.Home -> HomeScreen(
            name = name,
            phone = phone,
            onOpenSettings = { screen = Screen.Settings },
            onOpenLinkedDevices = {
                linkedFrom = Screen.Home
                screen = Screen.LinkedDevices
            },
            onOpenStarred = { screen = Screen.Starred },
            onOpenChat = { id, who ->
                if (id == phone) {
                    Toast.makeText(context, "You can't message yourself yet.", Toast.LENGTH_SHORT).show()
                } else {
                    chatPeer = id
                    chatPeerName = who
                    screen = Screen.Chat
                }
            }
        )

        Screen.Settings -> SettingsScreen(
            name = name,
            phone = phone,
            onNameChanged = { name = it },
            onBack = { screen = Screen.Home },
            onOpenLinkedDevices = {
                linkedFrom = Screen.Settings
                screen = Screen.LinkedDevices
            },
            onSignOut = { signOut() }
        )

        Screen.LinkedDevices -> LinkedDevicesScreen(name = name, phone = phone, onBack = { screen = linkedFrom })

        Screen.Chat -> ChatScreen(
            peerId = chatPeer,
            peerName = chatPeerName,
            onBack = { screen = Screen.Home },
            onOpenProfile = { screen = Screen.Contact }
        )

        Screen.Starred -> StarredScreen(
            onBack = { screen = Screen.Home },
            onOpenChat = { id, who ->
                chatPeer = id
                chatPeerName = who
                screen = Screen.Chat
            }
        )

        Screen.Contact -> ContactProfileScreen(
            peerId = chatPeer,
            peerName = chatPeerName,
            onBack = { screen = Screen.Chat },
            onMessage = { screen = Screen.Chat },
            onChatDeleted = { screen = Screen.Home }
        )
    }
}
