package com.languagechat.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// App-wide state: how you're connected to OpenAI (ChatGPT sign-in or API key).
// Lives as long as the app is open, so a sign-in in progress survives screen changes.
class AppViewModel : ViewModel() {

    private val secureStore = SecureStore()
    private val apiKeyStore = ApiKeyStore(secureStore)

    val auth = ChatGptAuth(secureStore)
    private val notes = NotesRepository()
    private val chatHistory = ChatHistoryStore()

    init {
        viewModelScope.launch { QuizTemplates.load() }
    }

    // Languages you have started (one notes file each), most recent first.
    var startedLanguages by mutableStateOf(notes.startedLanguages())
        private set

    // Simple settings (not secret).
    private val settings = Settings()

    // Read the tutor's replies aloud (speaker button in the chat). Remembered between sessions.
    var readAloud by mutableStateOf(settings.getBoolean(KEY_READ_ALOUD, true))
        private set

    fun toggleReadAloud() {
        readAloud = !readAloud
        settings.putBoolean(KEY_READ_ALOUD, readAloud)
    }

    // Counts chat sessions, so each time you open a language a fresh session starts.
    var sessionNumber by mutableStateOf(0)
        private set

    var apiKey by mutableStateOf(apiKeyStore.load())
        private set
    var signingIn by mutableStateOf(false)
        private set
    var signInError by mutableStateOf<String?>(null)
        private set

    private var signInJob: Job? = null

    fun startSignIn() {
        if (signingIn) return
        signInError = null
        signingIn = true
        signInJob = viewModelScope.launch {
            try {
                auth.signIn(openBrowser = ::openSignInPage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackendException) {
                signInError = e.message
            } catch (e: Exception) {
                signInError = "Sign-in failed: ${e.message}"
            } finally {
                signingIn = false
            }
        }
    }

    // "+" on the home screen: creates the language's notes file.
    fun addLanguage(language: Language) {
        notes.addLanguage(language)
        startedLanguages = notes.startedLanguages()
    }

    fun startSession() {
        sessionNumber++
    }

    // Everything a new chat session needs.
    fun createChat(language: Language): ChatViewModel {
        val backend: ChatBackend = if (auth.credentials != null) {
            ChatGptBackend(auth)
        } else {
            OpenAiBackend(apiKey ?: throw IllegalStateException("Not connected"))
        }
        val languageNotes = LanguageNotes(notes, language, onChanged = ::refreshLanguages)
        return ChatViewModel(language, backend, languageNotes, chatHistory, appScope = viewModelScope)
    }

    // Re-reads the language list (e.g. after the tutor saved notes, to update "last practised").
    private fun refreshLanguages() {
        viewModelScope.launch {
            startedLanguages = withContext(Dispatchers.IO) { notes.startedLanguages() }
        }
    }

    fun cancelSignIn() {
        signInJob?.cancel()
        signingIn = false
        closeSignInPage()
    }

    fun saveApiKey(key: String) {
        apiKeyStore.save(key)
        apiKey = key
    }

    fun signOut() {
        apiKeyStore.clear()
        apiKey = null
        viewModelScope.launch { auth.signOut() }
    }

    private companion object {
        const val KEY_READ_ALOUD = "read_aloud"
    }
}
