package com.languagechat.app

import org.jetbrains.compose.resources.painterResource
import com.languagechat.app.resources.Res
import com.languagechat.app.resources.ic_mic
import com.languagechat.app.resources.ic_stop
import com.languagechat.app.resources.ic_volume_up
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

// What the quiz cards may use from the chat screen: the phone's voice and microphone.
class QuizVoice(
    val canSpeak: Boolean,
    val speak: (String) -> Unit,
    val canListen: Boolean,
    val isListening: Boolean,
    // Starts listening; onText gets the words heard so far, onError a readable problem.
    val listen: (onText: (String) -> Unit, onError: (String) -> Unit) -> Unit,
    val stopListening: () -> Unit
) {
    companion object {
        val None = QuizVoice(false, {}, false, false, { _, _ -> }, {})
    }
}

// Draws any quiz.
// answer: the automatic answer message sent for this quiz (null if not answered yet).
// enabled: whether it can still be answered (only the latest, unanswered quiz).
// onAnswer: called with the answer message to send to the tutor.
@Composable
fun QuizCard(
    quiz: MessagePart.Quiz,
    answer: String?,
    enabled: Boolean,
    voice: QuizVoice,
    onAnswer: (String) -> Unit
) {
    when (quiz) {
        is MessagePart.CompleteSentence -> CompleteSentenceCard(quiz, answer, enabled, onAnswer)
        is MessagePart.MultipleChoice -> MultipleChoiceCard(quiz, answer, enabled, onAnswer)
        is MessagePart.TrueFalse -> TrueFalseCard(quiz, answer, enabled, onAnswer)
        is MessagePart.SpotTheMistake -> SpotTheMistakeCard(quiz, answer, enabled, onAnswer)
        is MessagePart.TypeTranslation -> TypeTranslationCard(quiz, answer, enabled, onAnswer)
        is MessagePart.ConnectPairs -> ConnectPairsCard(quiz, answer, enabled, onAnswer)
        is MessagePart.ArrangeSentence -> ArrangeSentenceCard(quiz, answer, enabled, onAnswer)
        is MessagePart.SortIntoGroups -> SortIntoGroupsCard(quiz, answer, enabled, onAnswer)
        is MessagePart.Flashcards -> FlashcardsCard(quiz, answer, enabled, onAnswer)
        is MessagePart.ListenAndChoose -> ListenAndChooseCard(quiz, answer, enabled, voice, onAnswer)
        is MessagePart.ListenAndRepeat -> ListenAndRepeatCard(quiz, answer, enabled, voice, onAnswer)
        is MessagePart.SayIt -> SayItCard(quiz, answer, enabled, voice, onAnswer)
    }
}

// ---------- Shared pieces ----------

// The rounded box every quiz sits in, with a small title.
@Composable
private fun QuizFrame(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.secondaryContainer,
        contentColor = colors.onSecondaryContainer,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.widthIn(max = 340.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSecondaryContainer.copy(alpha = 0.7f)
            )
            content()
        }
    }
}

@Composable
private fun QuizText(text: String, bold: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = if (bold) FontWeight.Bold else null
    )
}

@Composable
private fun QuizHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f)
    )
}

// A column of full-width answer buttons; the chosen one stays highlighted.
@Composable
private fun OptionList(options: List<String>, selected: String?, enabled: Boolean, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option ->
            if (option == selected) {
                Button(onClick = {}, modifier = Modifier.fillMaxWidth()) { Text(option) }
            } else {
                OutlinedButton(
                    onClick = { onSelect(option) },
                    enabled = enabled && selected == null,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(option) }
            }
        }
    }
}

// A "▶ Listen" button that reads text aloud with the phone's voice.
@Composable
private fun PlayButton(label: String, voice: QuizVoice, text: String) {
    Button(onClick = { voice.speak(text) }, enabled = voice.canSpeak) {
        Icon(painterResource(Res.drawable.ic_volume_up), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

// ---------- COMPLETE_SENTENCE: tap the option that fills the gap ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompleteSentenceCard(
    quiz: MessagePart.CompleteSentence,
    answer: String?,
    enabled: Boolean,
    onAnswer: (String) -> Unit
) {
    val selected = answer?.let { QuizAnswers.selectedFrom(it) }
    QuizFrame("Complete the sentence") {
        val (before, after) = QuizParser.splitAtGap(quiz.sentence)
        Text(
            buildAnnotatedString {
                append(before)
                if (selected != null) {
                    withStyle(
                        SpanStyle(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)
                    ) { append(selected) }
                } else {
                    append("_____")
                }
                append(after)
            },
            style = MaterialTheme.typography.titleMedium
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            quiz.options.forEach { option ->
                if (option == selected) {
                    Button(onClick = {}) { Text(option) }
                } else {
                    OutlinedButton(
                        onClick = { onAnswer(QuizAnswers.selected(option)) },
                        enabled = enabled && selected == null
                    ) { Text(option) }
                }
            }
        }
    }
}

// ---------- MULTIPLE_CHOICE ----------

@Composable
private fun MultipleChoiceCard(
    quiz: MessagePart.MultipleChoice,
    answer: String?,
    enabled: Boolean,
    onAnswer: (String) -> Unit
) {
    val selected = answer?.let { QuizAnswers.selectedFrom(it) }
    QuizFrame("Choose the answer") {
        QuizText(quiz.question)
        OptionList(quiz.options, selected, enabled) { onAnswer(QuizAnswers.selected(it)) }
    }
}

// ---------- TRUE_FALSE ----------

@Composable
private fun TrueFalseCard(
    quiz: MessagePart.TrueFalse,
    answer: String?,
    enabled: Boolean,
    onAnswer: (String) -> Unit
) {
    val selected = answer?.let { QuizAnswers.selectedFrom(it) }
    QuizFrame("True or false?") {
        QuizText(quiz.statement)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("true" to "True", "false" to "False").forEach { (value, label) ->
                if (value == selected) {
                    Button(onClick = {}, modifier = Modifier.weight(1f)) { Text(label) }
                } else {
                    OutlinedButton(
                        onClick = { onAnswer(QuizAnswers.selected(value)) },
                        enabled = enabled && selected == null,
                        modifier = Modifier.weight(1f)
                    ) { Text(label) }
                }
            }
        }
    }
}

// ---------- SPOT_THE_MISTAKE: tap the wrong word ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpotTheMistakeCard(
    quiz: MessagePart.SpotTheMistake,
    answer: String?,
    enabled: Boolean,
    onAnswer: (String) -> Unit
) {
    val tapped = answer?.let { QuizAnswers.tappedFrom(it) }
    val colors = MaterialTheme.colorScheme
    QuizFrame("Tap the wrong word") {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            quiz.words.forEach { word ->
                if (word == tapped) {
                    Button(
                        onClick = {},
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.error,
                            contentColor = colors.onError
                        )
                    ) { Text(word) }
                } else {
                    OutlinedButton(
                        onClick = { onAnswer(QuizAnswers.tapped(word)) },
                        enabled = enabled && tapped == null
                    ) { Text(word) }
                }
            }
        }
    }
}

// ---------- TYPE_TRANSLATION ----------

@Composable
private fun TypeTranslationCard(
    quiz: MessagePart.TypeTranslation,
    answer: String?,
    enabled: Boolean,
    onAnswer: (String) -> Unit
) {
    val sent = answer?.let { QuizAnswers.typedFrom(it) }
    var typed by remember(quiz) { mutableStateOf("") }
    QuizFrame("Translate") {
        QuizText(quiz.text)
        if (sent != null) {
            QuizHint("Your translation:")
            QuizText(sent, bold = true)
        } else {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                enabled = enabled,
                placeholder = { Text("Your translation") },
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { onAnswer(QuizAnswers.typed(typed)) },
                enabled = enabled && typed.isNotBlank(),
                modifier = Modifier.align(Alignment.End)
            ) { Text("Check") }
        }
    }
}

// ---------- CONNECT_PAIRS: tap a word on each side to pair them ----------

@Composable
private fun ConnectPairsCard(
    quiz: MessagePart.ConnectPairs,
    answer: String?,
    enabled: Boolean,
    onAnswer: (String) -> Unit
) {
    // The right column is shown shuffled, so the order gives nothing away.
    val right = remember(quiz) { QuizParser.shuffledForDisplay(quiz.right, quiz.left.joinToString()) }
    val answered = answer?.let { QuizAnswers.pairsFrom(it) }

    // Pairs made so far: left index -> right index (in the shuffled order), in the order they
    // were made, which gives each pair its number.
    var pairs by remember(quiz) { mutableStateOf(mapOf<Int, Int>()) }
    var pendingLeft by remember(quiz) { mutableStateOf<Int?>(null) }
    var pendingRight by remember(quiz) { mutableStateOf<Int?>(null) }

    fun pairUpIfReady() {
        val l = pendingLeft
        val r = pendingRight
        if (l != null && r != null) {
            pairs = pairs + (l to r)
            pendingLeft = null
            pendingRight = null
        }
    }

    QuizFrame("Connect the pairs") {
        if (answered != null) {
            answered.forEach { (l, r) -> Text("$l  =  $r", style = MaterialTheme.typography.bodyLarge) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    quiz.left.forEachIndexed { i, word ->
                        val number = pairs.keys.indexOf(i).takeIf { it >= 0 }?.plus(1)
                        PairButton(word, number, selected = pendingLeft == i, enabled = enabled) {
                            if (number != null) {
                                pairs = pairs - i // tap a paired word to un-pair it
                            } else {
                                pendingLeft = if (pendingLeft == i) null else i
                                pairUpIfReady()
                            }
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    right.forEachIndexed { j, word ->
                        val pairedLeft = pairs.entries.firstOrNull { it.value == j }?.key
                        val number = pairedLeft?.let { pairs.keys.indexOf(it) + 1 }
                        PairButton(word, number, selected = pendingRight == j, enabled = enabled) {
                            if (pairedLeft != null) {
                                pairs = pairs - pairedLeft
                            } else {
                                pendingRight = if (pendingRight == j) null else j
                                pairUpIfReady()
                            }
                        }
                    }
                }
            }
            Button(
                onClick = {
                    val chosen = quiz.left.indices.map { i -> quiz.left[i] to right[pairs.getValue(i)] }
                    onAnswer(QuizAnswers.pairs(chosen))
                },
                enabled = enabled && pairs.size == quiz.left.size,
                modifier = Modifier.align(Alignment.End)
            ) { Text("Check") }
        }
    }
}

// One word in the pairs quiz: plain, selected (waiting for its partner) or paired (numbered).
@Composable
private fun PairButton(word: String, number: Int?, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val label = if (number != null) "$number · $word" else word
    val modifier = Modifier.fillMaxWidth()
    when {
        selected -> Button(onClick = onClick, enabled = enabled, modifier = modifier) { Text(label) }
        number != null -> Button(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier,
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.tertiaryContainer,
                contentColor = colors.onTertiaryContainer
            )
        ) { Text(label) }
        else -> OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(label) }
    }
}

// ---------- ARRANGE_SENTENCE: build the sentence from a pile of words ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArrangeSentenceCard(
    quiz: MessagePart.ArrangeSentence,
    answer: String?,
    enabled: Boolean,
    onAnswer: (String) -> Unit
) {
    val pile = remember(quiz) { QuizParser.shuffledForDisplay(quiz.words, quiz.words.joinToString()) }
    val answered = answer?.let { QuizAnswers.arrangedFrom(it) }

    // The words chosen so far, as positions in the pile (so a word that appears twice works).
    var chosen by remember(quiz) { mutableStateOf(listOf<Int>()) }

    QuizFrame("Build the sentence") {
        quiz.prompt?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }

        if (answered != null) {
            QuizText(answered, bold = true)
        } else {
            // The sentence being built. Tap a word to put it back on the pile.
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
            ) {
                if (chosen.isEmpty()) {
                    Text(
                        "Tap the words below in the right order",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                } else {
                    FlowRow(
                        modifier = Modifier.padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        chosen.forEachIndexed { position, pileIndex ->
                            Button(
                                onClick = { chosen = chosen.filterIndexed { p, _ -> p != position } },
                                enabled = enabled
                            ) { Text(pile[pileIndex]) }
                        }
                    }
                }
            }

            // The pile. Used words are greyed out (tap them in the sentence to return them).
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                pile.forEachIndexed { i, word ->
                    OutlinedButton(onClick = { chosen = chosen + i }, enabled = enabled && i !in chosen) { Text(word) }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.End)) {
                TextButton(onClick = { chosen = emptyList() }, enabled = enabled && chosen.isNotEmpty()) {
                    Text("Clear")
                }
                Button(
                    onClick = { onAnswer(QuizAnswers.arranged(chosen.map { pile[it] })) },
                    enabled = enabled && chosen.isNotEmpty()
                ) { Text("Done") }
            }
        }
    }
}

// ---------- SORT_INTO_GROUPS: pick a group for each word ----------

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun SortIntoGroupsCard(
    quiz: MessagePart.SortIntoGroups,
    answer: String?,
    enabled: Boolean,
    onAnswer: (String) -> Unit
) {
    val words = remember(quiz) { QuizParser.shuffledForDisplay(quiz.words, quiz.words.joinToString()) }
    val answered = answer?.let { QuizAnswers.sortedFrom(it) }
    var groupOf by remember(quiz) { mutableStateOf(mapOf<Int, Int>()) } // word index -> group index

    QuizFrame("Sort into groups") {
        if (answered != null) {
            answered.forEach { (group, groupWords) ->
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("$group: ") }
                        append(groupWords.joinToString(", "))
                    },
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        } else {
            words.forEachIndexed { w, word ->
                Column {
                    Text(word, style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        quiz.groups.forEachIndexed { g, group ->
                            FilterChip(
                                selected = groupOf[w] == g,
                                onClick = { groupOf = groupOf + (w to g) },
                                label = { Text(group) },
                                enabled = enabled
                            )
                        }
                    }
                }
            }
            Button(
                onClick = {
                    val sorted = quiz.groups.mapIndexed { g, group ->
                        group to words.indices.filter { groupOf[it] == g }.map { words[it] }
                    }
                    onAnswer(QuizAnswers.sorted(sorted))
                },
                enabled = enabled && groupOf.size == words.size,
                modifier = Modifier.align(Alignment.End)
            ) { Text("Check") }
        }
    }
}

// ---------- FLASHCARDS: flip each card, say if you knew it ----------

@Composable
private fun FlashcardsCard(
    quiz: MessagePart.Flashcards,
    answer: String?,
    enabled: Boolean,
    onAnswer: (String) -> Unit
) {
    val knewFromAnswer = answer?.let { QuizAnswers.knewFrom(it) }
    var position by remember(quiz) { mutableStateOf(0) }
    var flipped by remember(quiz) { mutableStateOf(false) }
    var knew by remember(quiz) { mutableStateOf(listOf<Boolean>()) }

    fun record(knewIt: Boolean) {
        val results = knew + knewIt
        knew = results
        flipped = false
        position++
        if (position >= quiz.cards.size) {
            val fronts = quiz.cards.map { it.first }
            onAnswer(
                QuizAnswers.flashcards(
                    knew = fronts.filterIndexed { i, _ -> results[i] },
                    didNotKnow = fronts.filterIndexed { i, _ -> !results[i] }
                )
            )
        }
    }

    QuizFrame("Flashcards") {
        if (knewFromAnswer != null) {
            // Done: list every card, marked known or not.
            quiz.cards.forEach { (front, back) ->
                val mark = if (front in knewFromAnswer) "✓" else "✗"
                Text("$mark  $front  –  $back", style = MaterialTheme.typography.bodyLarge)
            }
        } else if (position < quiz.cards.size) {
            val (front, back) = quiz.cards[position]
            QuizHint("Card ${position + 1} of ${quiz.cards.size}")
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 110.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
                ) {
                    Text(front, style = MaterialTheme.typography.headlineSmall)
                    if (flipped) Text(back, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (!flipped) {
                Button(
                    onClick = { flipped = true },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Show answer") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { record(false) }, enabled = enabled, modifier = Modifier.weight(1f)) {
                        Text("Didn't know")
                    }
                    Button(onClick = { record(true) }, enabled = enabled, modifier = Modifier.weight(1f)) {
                        Text("Knew it")
                    }
                }
            }
        }
    }
}

// ---------- LISTEN_AND_CHOOSE: hear a sentence, pick what you heard ----------

@Composable
private fun ListenAndChooseCard(
    quiz: MessagePart.ListenAndChoose,
    answer: String?,
    enabled: Boolean,
    voice: QuizVoice,
    onAnswer: (String) -> Unit
) {
    val selected = answer?.let { QuizAnswers.selectedFrom(it) }
    QuizFrame("Listen and choose") {
        PlayButton("Listen", voice, quiz.sentence)
        if (selected != null) {
            QuizHint("The sentence was:")
            QuizText(quiz.sentence, bold = true)
        } else {
            QuizHint("Which one did you hear?")
        }
        OptionList(quiz.options, selected, enabled) { onAnswer(QuizAnswers.selected(it)) }
    }
}

// ---------- LISTEN_AND_REPEAT: say it, listen, compare, rate yourself ----------

@Composable
private fun ListenAndRepeatCard(
    quiz: MessagePart.ListenAndRepeat,
    answer: String?,
    enabled: Boolean,
    voice: QuizVoice,
    onAnswer: (String) -> Unit
) {
    val rating = answer?.let { QuizAnswers.selfRatedFrom(it) }
    QuizFrame("Listen and repeat") {
        QuizText(quiz.sentence)
        QuizHint("Say it out loud, then listen and compare.")
        PlayButton("Listen", voice, quiz.sentence)
        if (rating != null) {
            QuizHint("You rated it: $rating")
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onAnswer(QuizAnswers.selfRated(QuizAnswers.NOT_QUITE)) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f)
                ) { Text("Not quite") }
                Button(
                    onClick = { onAnswer(QuizAnswers.selfRated(QuizAnswers.SOUNDED_SAME)) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f)
                ) { Text("Sounded the same") }
            }
        }
    }
}

// ---------- SAY_IT: read the sentence into the mic ----------

@Composable
private fun SayItCard(
    quiz: MessagePart.SayIt,
    answer: String?,
    enabled: Boolean,
    voice: QuizVoice,
    onAnswer: (String) -> Unit
) {
    val recognised = answer?.let { QuizAnswers.recognisedFrom(it) }
    var heard by remember(quiz) { mutableStateOf<String?>(null) }
    var error by remember(quiz) { mutableStateOf<String?>(null) }
    var listeningHere by remember(quiz) { mutableStateOf(false) }
    val isListening = listeningHere && voice.isListening

    QuizFrame("Say it") {
        QuizText(quiz.sentence)
        when {
            recognised != null -> {
                QuizHint("The phone heard:")
                QuizText(recognised, bold = true)
            }
            answer != null -> QuizHint("Skipped")
            else -> {
                QuizHint(
                    when {
                        isListening -> "Listening…"
                        heard != null -> "The phone heard:"
                        else -> "Tap the mic and read the sentence aloud."
                    }
                )
                heard?.let { QuizText(it, bold = true) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledIconButton(
                        onClick = {
                            if (isListening) {
                                voice.stopListening()
                            } else {
                                error = null
                                heard = null
                                listeningHere = true
                                voice.listen(
                                    { text -> heard = text },
                                    { message ->
                                        error = message
                                        listeningHere = false
                                    }
                                )
                            }
                        },
                        enabled = enabled && voice.canListen,
                        colors = if (isListening) {
                            IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            )
                        } else {
                            IconButtonDefaults.filledIconButtonColors()
                        }
                    ) {
                        Icon(
                            painterResource(if (isListening) Res.drawable.ic_stop else Res.drawable.ic_mic),
                            contentDescription = if (isListening) "Stop" else "Speak"
                        )
                    }
                    Button(
                        onClick = { onAnswer(QuizAnswers.recognised(heard.orEmpty())) },
                        enabled = enabled && heard != null && !isListening
                    ) { Text("Send") }
                    TextButton(onClick = { onAnswer(QuizAnswers.SKIPPED_MIC) }, enabled = enabled) {
                        Text("Skip")
                    }
                }
            }
        }
    }
}
