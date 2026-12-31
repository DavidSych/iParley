package com.languagechat.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// Holds the conversation in one language and talks to the backend.
// The conversation is saved, so opening the language again continues where you left off.
class ChatViewModel(
    val language: Language,
    private val backend: ChatBackend,
    private val notes: LanguageNotes,
    private val history: ChatHistoryStore,
    // Lives longer than this chat, so saving and the end-of-session notes update can finish
    // after you leave.
    private val appScope: CoroutineScope
) : ViewModel() {

    // The screen redraws automatically whenever these change.
    val messages = mutableStateListOf<ChatMessage>()
    var isWaitingForReply by mutableStateOf(false)
        private set

    // The tutor's reply while it is still arriving (null when nothing is streaming).
    var streamingText by mutableStateOf<String?>(null)
        private set

    // Which quiz templates work in this chat. Voice templates stay off until the chat screen
    // reports that the phone can speak / recognise this language (see updateVoiceSupport).
    @kotlin.concurrent.Volatile
    private var quizAvailability = QuizParser.availability(language, canSpeak = false, canRecognise = false)

    fun updateVoiceSupport(canSpeak: Boolean, canRecognise: Boolean) {
        quizAvailability = QuizParser.availability(language, canSpeak, canRecognise)
    }

    private var lastUserMessageMillis = 0L
    private var sessionEnded = false

    private val saveMutex = Mutex()
    private var saveVersion = 0
    @kotlin.concurrent.Volatile
    private var savedVersion = 0

    init {
        messages.addAll(history.load(language))

        // Back after a break (or the very first time)? Start a new session: the tutor greets you.
        // But not if the last session never got going: if you haven't written anything since the
        // tutor's last greeting, that greeting is still waiting for you, so don't add another.
        val lastActivity = messages.lastOrNull()?.timeMillis ?: 0L
        val lastSessionStart = messages.indexOfLast { it.hidden }
        val lastLearnerMessage = messages.indexOfLast { it.fromUser && !it.hidden }
        val greetingUnanswered = lastSessionStart >= 0 && lastLearnerMessage < lastSessionStart
        if (!greetingUnanswered && nowMillis() - lastActivity > NEW_SESSION_AFTER_MS) {
            // The first session of the day also carries the daily coaching note.
            val opening = TutorPrompt.openingMessage(language)
            val text = if (dailyNoteNeeded()) TutorPrompt.dailyCoachingNote(language) + "\n\n" + opening else opening
            messages.add(ChatMessage(fromUser = true, text = text, hidden = true))
            requestReply()
        }
    }

    // ---------- The daily coaching note ----------
    // Once a day, the tutor gets a hidden note (TutorPrompt.dailyCoachingNote) reminding it to
    // lead the lesson, follow its plan and use the quizzes. It goes with the first message of the
    // day (the tutor's greeting, or the learner's first message) and is saved with the
    // conversation, so the tutor keeps seeing it for the rest of the day.

    private fun isToday(millis: Long): Boolean =
        localEpochDay(millis) == localEpochDay(nowMillis())

    private fun dailyNoteNeeded(): Boolean =
        messages.none { it.hidden && isToday(it.timeMillis) && it.text.startsWith(TutorPrompt.DAILY_NOTE_START) }

    private fun addDailyNoteIfNeeded() {
        if (dailyNoteNeeded()) {
            messages.add(ChatMessage(fromUser = true, text = TutorPrompt.dailyCoachingNote(language), hidden = true))
        }
    }

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || isWaitingForReply) return

        addDailyNoteIfNeeded()
        messages.add(ChatMessage(fromUser = true, text = trimmed))
        lastUserMessageMillis = nowMillis()
        save()
        requestReply()
    }

    // The learner answered a quiz: send the answer message (e.g. "Selected answer: be")
    // to the tutor automatically.
    fun answerQuiz(answerMessage: String) {
        if (isWaitingForReply) return
        addDailyNoteIfNeeded()
        messages.add(ChatMessage(fromUser = true, text = answerMessage, automated = true))
        lastUserMessageMillis = nowMillis()
        save()
        requestReply()
    }

    // Tapping the red error message: remove it and ask the tutor again. Your message is
    // already in the conversation, so it's sent again without being added twice.
    fun retry() {
        if (isWaitingForReply || messages.lastOrNull()?.isError != true) return
        messages.removeAt(messages.lastIndex)
        requestReply()
    }

    private fun requestReply() {
        isWaitingForReply = true
        streamingText = null
        // Ask the backend in the background so the screen doesn't freeze.
        viewModelScope.launch {
            val reply = try {
                val context = messages.filter { !it.isError }
                ChatMessage(fromUser = false, text = replyWithWorkingQuiz(context))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ChatMessage(
                    fromUser = false,
                    text = e.message ?: "Something went wrong. Try again.",
                    isError = true
                )
            }
            streamingText = null
            messages.add(reply)
            isWaitingForReply = false
            if (!reply.isError) save()
        }
    }

    // Gets the tutor's reply. If it contains a quiz the app can't show (e.g. a typo in the
    // template), the reply is not shown: the problem is quietly sent back to the tutor, which
    // writes the message again. Meanwhile the learner only sees "Thinking…". Neither the broken
    // reply nor the error message is saved in the conversation.
    private suspend fun replyWithWorkingQuiz(context: List<ChatMessage>): String {
        val attempt = context.toMutableList()
        var text = backend.reply(language, attempt, notes, quizAvailability) { partial ->
            withContext(Dispatchers.Main) { streamingText = partial }
        }
        repeat(MAX_QUIZ_REPAIRS) {
            val problem = QuizParser.findProblem(text, quizAvailability) ?: return text
            streamingText = null // back to "Thinking…"
            attempt += ChatMessage(fromUser = false, text = text)
            attempt += ChatMessage(fromUser = true, text = QuizParser.repairMessage(problem), hidden = true)
            text = backend.reply(language, attempt, notes, quizAvailability) { } // not streamed: it may be broken again
        }
        if (QuizParser.findProblem(text, quizAvailability) == null) return text

        // Still broken after several tries: show the message without its quiz.
        val withoutQuiz = QuizParser.withoutBrokenQuiz(text)
        if (withoutQuiz.isBlank()) {
            throw BackendException("The tutor's quiz didn't come through. Try asking for another one.")
        }
        return withoutQuiz
    }

    // Saves the conversation in the background (error messages are left out).
    // The version number makes sure an older snapshot never overwrites a newer one.
    private fun save() {
        val snapshot = messages.toList()
        val version = ++saveVersion
        appScope.launch(Dispatchers.IO) {
            saveMutex.withLock {
                if (version > savedVersion) {
                    try {
                        history.save(language, snapshot)
                        savedVersion = version
                    } catch (e: Exception) {
                        // Not saved this time; the next message will try again.
                    }
                }
            }
        }
    }

    // Called when you leave the chat. If you said something since the tutor last saved its
    // notes for this language, the tutor gets one more (hidden) turn to update them.
    // That turn isn't added to the saved conversation.
    fun endSession() {
        if (sessionEnded) return
        sessionEnded = true
        if (lastUserMessageMillis <= notes.lastLanguageWriteMillis) return

        val context = messages.filter { !it.isError } +
            ChatMessage(fromUser = true, text = TutorPrompt.wrapUpMessage(language), hidden = true)
        appScope.launch {
            try {
                backend.reply(language, context, notes, quizAvailability) { }
            } catch (e: Exception) {
                // Couldn't save the session notes this time; the next session continues from
                // whatever the tutor saved during the chat.
            }
        }
    }

    private companion object {
        // A gap longer than this between messages counts as a new session.
        const val NEW_SESSION_AFTER_MS = 60 * 60 * 1000L

        // How many times the tutor is asked to fix a quiz the app couldn't show.
        const val MAX_QUIZ_REPAIRS = 2
    }
}
