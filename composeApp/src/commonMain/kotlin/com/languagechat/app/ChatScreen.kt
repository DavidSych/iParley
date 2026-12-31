package com.languagechat.app

import org.jetbrains.compose.resources.painterResource
import com.languagechat.app.resources.Res
import com.languagechat.app.resources.ic_mic
import com.languagechat.app.resources.ic_stop
import com.languagechat.app.resources.ic_volume_off
import com.languagechat.app.resources.ic_volume_up
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

// The chat window: messages on top, a text box with a mic / send button at the bottom.
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    language: Language,
    sessionKey: String,
    createChat: () -> ChatViewModel,
    readAloud: Boolean,
    onToggleReadAloud: () -> Unit,
    onBack: () -> Unit
) {
    // One ViewModel per session: opening a language starts a fresh sitting.
    val chat: ChatViewModel = viewModel(key = sessionKey) { createChat() }

    // ----- Voice: speech recognition (mic) and text-to-speech (speaker) -----
    val voiceInput = remember { VoiceInput() }
    val micAvailable = remember(language.code) { language.supportsSpeechInput && voiceInput.isAvailable() }
    val speaker: ReadAloudVoice? = remember(language.code) {
        if (language.supportsReadAloud) createSpeaker(language.localeTag, language.ttsEngine, language.speechRate) else null
    }
    val canSpeak = speaker?.available == true
    DisposableEffect(speaker) {
        onDispose { speaker?.shutdown() }
    }
    // The speaker button mutes and unmutes right away; muted replies keep playing silently.
    LaunchedEffect(speaker, readAloud) {
        speaker?.setMuted(!readAloud)
    }
    DisposableEffect(language.code) {
        onDispose { voiceInput.release() }
    }

    // Leaving the chat (back arrow or back gesture) ends the session, so the tutor saves notes.
    val leave = {
        voiceInput.release()
        speaker?.stop()
        chat.endSession()
        onBack()
    }
    PlatformBackHandler(onBack = leave)

    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Tell the chat which voice quizzes work here (speaking needs a voice, SAY_IT needs the mic).
    LaunchedEffect(canSpeak, micAvailable) {
        chat.updateVoiceSupport(canSpeak = canSpeak, canRecognise = micAvailable)
    }

    // Listen with the microphone; the words go to onText (the text box, or a SAY_IT quiz).
    fun startListeningFor(onText: (String) -> Unit, onError: (String) -> Unit) {
        speaker?.stop() // don't let the microphone hear the tutor's voice
        voiceInput.start(languageTag = language.localeTag, onText = onText, onError = onError)
    }

    fun startListening() {
        val textBefore = input.trim().let { if (it.isEmpty()) "" else "$it " }
        startListeningFor(
            onText = { heard -> input = textBefore + heard },
            onError = { message -> Notices.show(message) }
        )
    }

    // A SAY_IT quiz waiting for microphone permission (null = the text box asked for it).
    var pendingQuizListen by remember { mutableStateOf<Pair<(String) -> Unit, (String) -> Unit>?>(null) }

    val micPermission = rememberMicPermission { granted ->
        val quizTarget = pendingQuizListen
        pendingQuizListen = null
        val problem = "The mic needs microphone permission."
        when {
            granted && quizTarget != null -> startListeningFor(quizTarget.first, quizTarget.second)
            granted -> startListening()
            quizTarget != null -> quizTarget.second(problem)
            else -> Notices.show(problem)
        }
    }

    fun hasMicPermission() = micPermission.isGranted()

    fun onMicClicked() {
        when {
            voiceInput.isListening -> voiceInput.stop()
            hasMicPermission() -> startListening()
            else -> micPermission.request()
        }
    }

    // What the quiz cards may use: the voice (listening quizzes) and the mic (SAY_IT).
    val quizVoice = QuizVoice(
        canSpeak = canSpeak,
        speak = { text -> speaker?.speak(text, alwaysAudible = true) },
        canListen = micAvailable,
        isListening = voiceInput.isListening,
        listen = { onText, onError ->
            if (hasMicPermission()) {
                startListeningFor(onText, onError)
            } else {
                pendingQuizListen = onText to onError
                micPermission.request()
            }
        },
        stopListening = { voiceInput.stop() }
    )

    // Read each new tutor reply aloud (once). While muted it plays silently, so unmuting
    // lets you hear the rest.
    // Messages loaded from earlier sessions count as already spoken.
    var spokenCount by rememberSaveable(sessionKey) {
        mutableStateOf(chat.messages.count { !it.hidden && !it.isError })
    }
    LaunchedEffect(chat.messages.size) {
        val visibleCount = chat.messages.count { !it.hidden && !it.isError }
        if (visibleCount > spokenCount) {
            spokenCount = visibleCount
            val last = chat.messages.last()
            if (!last.fromUser && !last.isError && !last.hidden) {
                speaker?.speak(QuizParser.spokenText(last.text))
            }
        }
    }

    // Keep the newest message (or the reply that is streaming in) in view.
    // The rows shown in the list: every message except automated ones (e.g. quiz answers),
    // which appear inside their quiz card instead.
    val rows = chat.messages.withIndex().filter { !it.value.automated }
    val itemCount = rows.size + if (chat.isWaitingForReply) 1 else 0
    LaunchedEffect(itemCount, chat.streamingText?.length) {
        if (itemCount > 0) {
            // A large offset scrolls to the bottom of the last item (the list stops at the end).
            listState.scrollToItem(itemCount - 1, scrollOffset = 100_000)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(language.name)
                        if (language.nativeName.isNotEmpty() && language.nativeName != language.name) {
                            Text(
                                language.nativeName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    // Mute/unmute (only if the phone has a voice for this language).
                    if (canSpeak) {
                        IconButton(onClick = {
                            speaker?.setMuted(readAloud) // at once, not after recomposing
                            onToggleReadAloud()
                        }) {
                            Icon(
                                painterResource(if (readAloud) Res.drawable.ic_volume_up else Res.drawable.ic_volume_off),
                                contentDescription = if (readAloud) "Mute" else "Unmute"
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding() // move the text box up when the keyboard opens
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(rows) { (index, message) ->
                    when {
                        // Hidden app messages mark the start of a session: show them as a date line.
                        message.hidden -> SessionDivider(message.timeMillis)
                        // The latest error can be tapped to try again (e.g. after losing the connection).
                        message.isError -> {
                            val canRetry = index == chat.messages.lastIndex && !chat.isWaitingForReply
                            MessageBubble(
                                message,
                                onClick = if (canRetry) ({ chat.retry() }) else null,
                                footer = if (canRetry) "Tap to try again" else null
                            )
                        }
                        message.fromUser -> MessageBubble(message)
                        else -> {
                            // Tap a tutor message to hear it again.
                            val replay: (() -> Unit)? =
                                if (canSpeak) {
                                    { speaker?.speak(QuizParser.spokenText(message.text), alwaysAudible = true) }
                                } else {
                                    null
                                }
                            // A quiz can be answered only if it's the latest message.
                            val answer = chat.messages.getOrNull(index + 1)?.let { QuizParser.answerFrom(it) }
                            val canAnswer = index == chat.messages.lastIndex && !chat.isWaitingForReply
                            TutorMessage(
                                text = message.text,
                                answer = answer,
                                canAnswer = canAnswer,
                                voice = quizVoice,
                                onAnswer = { chat.answerQuiz(it) },
                                onClick = replay
                            )
                        }
                    }
                }
                if (chat.isWaitingForReply) {
                    item {
                        val partial = chat.streamingText
                        val partialParts = partial?.let { QuizParser.parse(it, streaming = true) }
                        if (partial != null && !partialParts.isNullOrEmpty()) {
                            TutorMessage(
                                text = partial,
                                streaming = true,
                                answer = null,
                                canAnswer = false,
                                voice = quizVoice,
                                onAnswer = {},
                                onClick = null
                            )
                        } else {
                            Text(
                                text = "Thinking…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(if (voiceInput.isListening) "Listening…" else "Write a message")
                    },
                    maxLines = 4
                )

                // Empty box: mic button. Something typed or dictated: send button.
                val showMic = micAvailable && (input.isBlank() || voiceInput.isListening)
                if (showMic) {
                    FilledIconButton(
                        onClick = { onMicClicked() },
                        colors = if (voiceInput.isListening) {
                            IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            )
                        } else {
                            IconButtonDefaults.filledIconButtonColors()
                        },
                        modifier = Modifier.padding(start = 6.dp)
                    ) {
                        Icon(
                            painterResource(if (voiceInput.isListening) Res.drawable.ic_stop else Res.drawable.ic_mic),
                            contentDescription = if (voiceInput.isListening) "Stop listening" else "Speak"
                        )
                    }
                } else {
                    IconButton(
                        onClick = {
                            chat.send(input)
                            input = ""
                        },
                        enabled = input.isNotBlank() && !chat.isWaitingForReply
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                    }
                }
            }
        }
    }
}

// A small centred date line where a new session starts, e.g. "Thu, 10 Dec, 21:38".
@Composable
fun SessionDivider(timeMillis: Long) {
    val label = remember(timeMillis) { formatDateTime(timeMillis) }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    )
}

// A tutor reply: ordinary text as speech bubbles, quiz templates as quiz cards.
@Composable
fun TutorMessage(
    text: String,
    answer: String?,
    canAnswer: Boolean,
    voice: QuizVoice,
    onAnswer: (String) -> Unit,
    onClick: (() -> Unit)?,
    streaming: Boolean = false
) {
    val parts = remember(text, streaming) { QuizParser.parse(text, streaming) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEach { part ->
            when (part) {
                is MessagePart.Text ->
                    MessageBubble(ChatMessage(fromUser = false, text = part.text), onClick = onClick)
                is MessagePart.Quiz ->
                    QuizCard(quiz = part, answer = answer, enabled = canAnswer, voice = voice, onAnswer = onAnswer)
            }
        }
    }
}

// A single speech bubble: yours on the right, the tutor's on the left.
// onClick (optional) makes the bubble tappable, e.g. to replay it aloud.
@Composable
fun MessageBubble(message: ChatMessage, onClick: (() -> Unit)? = null, footer: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = when {
                message.isError -> MaterialTheme.colorScheme.errorContainer
                message.fromUser -> MaterialTheme.colorScheme.primaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .widthIn(max = 300.dp)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(text = message.text)
                if (footer != null) {
                    Text(
                        text = footer,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        }
    }
}
