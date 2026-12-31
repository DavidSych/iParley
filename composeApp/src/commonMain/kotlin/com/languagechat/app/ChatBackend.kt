package com.languagechat.app

import kotlinx.coroutines.delay

// One message in the conversation.
// isError: an app error message (e.g. "no internet"); shown, but never sent to the AI or saved.
// hidden: an instruction from the app to the tutor (e.g. "new session, greet the learner");
//         sent to the AI and saved, but shown only as a date line in the chat.
// automated: sent by the app on the learner's behalf (e.g. "Selected answer: be" after a quiz);
//         sent to the AI and saved, but not shown as a bubble (the quiz card shows the answer).
data class ChatMessage(
    val fromUser: Boolean,
    val text: String,
    val isError: Boolean = false,
    val hidden: Boolean = false,
    val automated: Boolean = false,
    val timeMillis: Long = nowMillis()
)

// Anything that can produce the tutor's next reply.
// The rest of the app only knows about this interface, so AI services can be swapped
// (ChatGPT sign-in, API key, and others later) without changing the screens.
interface ChatBackend {
    // notes: the tutor's notes it may read and update during this reply.
    // quizzes: which quiz templates the tutor may use in this chat.
    // onPartialText is called with the reply-so-far while it streams in.
    // Returns the complete reply, or throws BackendException with a readable message.
    suspend fun reply(
        language: Language,
        history: List<ChatMessage>,
        notes: LanguageNotes,
        quizzes: QuizAvailability,
        onPartialText: suspend (String) -> Unit
    ): String
}

// Test backend: waits a moment, then repeats your last message. Handy for testing without
// using any AI allowance. It doesn't touch the notes.
class EchoBackend : ChatBackend {
    override suspend fun reply(
        language: Language,
        history: List<ChatMessage>,
        notes: LanguageNotes,
        quizzes: QuizAvailability,
        onPartialText: suspend (String) -> Unit
    ): String {
        delay(600)
        val lastUserMessage = history.lastOrNull { it.fromUser }?.text.orEmpty()
        return "You said: \"$lastUserMessage\""
    }
}
