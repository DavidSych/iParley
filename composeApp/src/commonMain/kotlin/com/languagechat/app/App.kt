package com.languagechat.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay

// The whole app, the same on iPhone and Android. The platforms only start it:
// Android in MainActivity (androidMain), iPhone in MainViewController (iosMain).
@Composable
fun App() {
    AppTheme {
        Box(modifier = Modifier.fillMaxSize()) {
            LanguageChatApp()
            NoticeOverlay()
        }
    }
}

// Decides which screen to show: sign-in, the language menu, or a chat.
@Composable
fun LanguageChatApp(app: AppViewModel = viewModel { AppViewModel() }) {
    val credentials = app.auth.credentials
    val apiKey = app.apiKey
    val connected = credentials != null || apiKey != null

    var showApiKeyScreen by rememberSaveable { mutableStateOf(false) }
    var selectedCode by rememberSaveable { mutableStateOf<String?>(null) }
    var showAccount by remember { mutableStateOf(false) }
    val selectedLanguage = app.startedLanguages
        .firstOrNull { it.language.code == selectedCode }?.language

    fun openLanguage(language: Language) {
        app.startSession()
        selectedCode = language.code
    }

    when {
        // Backup option: connect with an OpenAI API key instead of ChatGPT.
        !connected && showApiKeyScreen -> {
            PlatformBackHandler { showApiKeyScreen = false }
            ApiKeyScreen(
                canCancel = true,
                onKeySaved = { key ->
                    app.saveApiKey(key)
                    showApiKeyScreen = false
                },
                onCancel = { showApiKeyScreen = false }
            )
        }

        // Not connected yet (first launch, or after signing out).
        !connected -> SignInScreen(
            signingIn = app.signingIn,
            error = app.signInError,
            onSignIn = { app.startSignIn() },
            onCancel = { app.cancelSignIn() },
            onUseApiKey = { showApiKeyScreen = true }
        )

        selectedLanguage == null -> LanguageMenuScreen(
            languages = app.startedLanguages,
            onLanguageSelected = { openLanguage(it) },
            onAddLanguage = { language ->
                app.addLanguage(language)
                openLanguage(language)
            },
            onOpenSettings = { showAccount = true }
        )

        // The chat handles going back itself (it ends the session and saves notes).
        else -> ChatScreen(
            language = selectedLanguage,
            sessionKey = "${selectedLanguage.code}-${app.sessionNumber}-" +
                (credentials?.subject ?: "apikey"),
            createChat = { app.createChat(selectedLanguage) },
            readAloud = app.readAloud,
            onToggleReadAloud = { app.toggleReadAloud() },
            onBack = { selectedCode = null }
        )
    }

    if (showAccount && connected) {
        AccountDialog(
            email = credentials?.email,
            usingChatGpt = credentials != null,
            onSignOut = {
                showAccount = false
                selectedCode = null
                app.signOut()
            },
            onDismiss = { showAccount = false }
        )
    }
}

// Shown from the settings button on the main menu.
@Composable
fun AccountDialog(
    email: String?,
    usingChatGpt: Boolean,
    onSignOut: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Account", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (usingChatGpt) {
                        "Signed in with ChatGPT" + (email?.let { " as $it" } ?: "") + ".\n\n" +
                            "Messages count toward your ChatGPT plan's usage (shared with Codex). " +
                            "You can see or limit this app's usage in ChatGPT Settings → Usage."
                    } else {
                        "Connected with an OpenAI API key. Messages are billed by OpenAI's API platform."
                    }
                )
                TextButton(onClick = onSignOut, contentPadding = PaddingValues(0.dp)) {
                    Text(if (usingChatGpt) "Sign out" else "Remove API key")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

// ---------- Short messages (like Android's "toasts", which iPhones don't have) ----------

object Notices {
    var current by mutableStateOf<String?>(null)
        private set
    private var count by mutableStateOf(0)
    val id: Int get() = count

    fun show(message: String) {
        current = message
        count++
    }

    internal fun clear() {
        current = null
    }
}

@Composable
fun NoticeOverlay() {
    val message = Notices.current
    val id = Notices.id
    LaunchedEffect(id) {
        if (message != null) {
            delay(4000)
            Notices.clear()
        }
    }
    if (message != null) {
        Box(
            contentAlignment = Alignment.BottomCenter,
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 96.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 4.dp
            ) {
                Text(message, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
    }
}

// ---------- Colours ----------

// Sea-green colours (like the pirate parrot icon), following the phone's light/dark setting.
private val LightColors = lightColorScheme(
    primary = Color(0xFF00696B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF9CF1F2),
    onPrimaryContainer = Color(0xFF002020),
    secondary = Color(0xFF4A6363),
    secondaryContainer = Color(0xFFCCE8E7),
    onSecondaryContainer = Color(0xFF051F1F),
    tertiary = Color(0xFFB3261E),
    tertiaryContainer = Color(0xFFFFDAD5),
    surface = Color(0xFFF4FBFA),
    surfaceVariant = Color(0xFFDAE5E4),
    onSurfaceVariant = Color(0xFF3F4948)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF80D4D5),
    onPrimary = Color(0xFF003738),
    primaryContainer = Color(0xFF004F51),
    onPrimaryContainer = Color(0xFF9CF1F2),
    secondary = Color(0xFFB0CCCB),
    secondaryContainer = Color(0xFF324B4B),
    onSecondaryContainer = Color(0xFFCCE8E7),
    tertiary = Color(0xFFFFB4AB),
    tertiaryContainer = Color(0xFF8C1D18),
    surface = Color(0xFF0E1515),
    surfaceVariant = Color(0xFF3F4948),
    onSurfaceVariant = Color(0xFFBEC9C8)
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content
    )
}
