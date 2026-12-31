package com.languagechat.app

import com.languagechat.app.resources.Res
import kotlin.random.Random

// The quiz template document (composeResources/files/quiz_templates.md), sent to the tutor
// with its instructions so it knows how to write quizzes.
// It is part of the installed app, which can only read it, and the tutor's only writing tool
// (write_notes, see NotesTools.kt) can change nothing but its two notes documents.
// So the tutor can read the templates but never change them.
object QuizTemplates {
    @kotlin.concurrent.Volatile
    var document: String = ""
        private set

    suspend fun load() {
        if (document.isNotEmpty()) return
        document = try {
            Res.readBytes("files/quiz_templates.md").decodeToString()
        } catch (e: Exception) {
            ""
        }
    }
}

// A tutor reply, split into what the app shows: ordinary text and quizzes.
sealed interface MessagePart {
    data class Text(val text: String) : MessagePart

    sealed interface Quiz : MessagePart

    data class CompleteSentence(val sentence: String, val options: List<String>) : Quiz
    data class MultipleChoice(val question: String, val options: List<String>) : Quiz
    data class TrueFalse(val statement: String) : Quiz
    data class SpotTheMistake(val words: List<String>) : Quiz
    data class TypeTranslation(val text: String) : Quiz
    data class ConnectPairs(val left: List<String>, val right: List<String>) : Quiz
    data class ArrangeSentence(val prompt: String?, val words: List<String>) : Quiz
    data class SortIntoGroups(val groups: List<String>, val words: List<String>) : Quiz
    data class Flashcards(val cards: List<Pair<String, String>>) : Quiz
    data class ListenAndChoose(val sentence: String, val options: List<String>) : Quiz
    data class ListenAndRepeat(val sentence: String) : Quiz
    data class SayIt(val sentence: String) : Quiz
}

// Which templates the tutor may use in a chat, and why the others are switched off.
data class QuizAvailability(val available: List<String>, val unavailable: Map<String, String>)

// The automatic answer messages sent to the tutor when the learner answers a quiz,
// and how cards read them back to show what was answered.
object QuizAnswers {
    private const val SELECTED = "Selected answer: "
    private const val PAIRS = "Selected pairs: "
    private const val ARRANGED = "Arranged sentence: "
    private const val TAPPED = "Tapped word: "
    private const val TYPED = "Typed translation: "
    private const val SORTED = "Sorted: "
    private const val FLASHCARDS = "Flashcards: "
    private const val SELF_RATED = "Self-rated: "
    private const val RECOGNISED = "Recognised as: "
    const val SKIPPED_MIC = "Skipped: microphone not available"
    const val SOUNDED_SAME = "sounded the same"
    const val NOT_QUITE = "not quite"

    private fun after(answer: String, prefix: String): String? =
        answer.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.trim()

    fun selected(option: String) = SELECTED + option
    fun selectedFrom(answer: String) = after(answer, SELECTED)

    fun pairs(pairs: List<Pair<String, String>>) =
        PAIRS + pairs.joinToString("; ") { "${it.first} = ${it.second}" }

    fun pairsFrom(answer: String): List<Pair<String, String>>? =
        after(answer, PAIRS)?.split(";")?.mapNotNull { pair ->
            val sides = pair.split("=")
            if (sides.size == 2) sides[0].trim() to sides[1].trim() else null
        }

    fun arranged(words: List<String>) = ARRANGED + words.joinToString(" ")
    fun arrangedFrom(answer: String) = after(answer, ARRANGED)

    fun tapped(word: String) = TAPPED + word
    fun tappedFrom(answer: String) = after(answer, TAPPED)

    fun typed(text: String) = TYPED + text.trim()
    fun typedFrom(answer: String) = after(answer, TYPED)

    // groups: group name -> the words put in it
    fun sorted(groups: List<Pair<String, List<String>>>) =
        SORTED + groups.joinToString("; ") { (group, words) -> "$group: ${words.joinToString(", ")}" }

    fun sortedFrom(answer: String): List<Pair<String, List<String>>>? =
        after(answer, SORTED)?.split(";")?.mapNotNull { part ->
            val group = part.substringBefore(":", "").trim()
            if (group.isEmpty()) return@mapNotNull null
            group to part.substringAfter(":").split(",").map { it.trim() }.filter { it.isNotEmpty() }
        }

    fun flashcards(knew: List<String>, didNotKnow: List<String>) =
        FLASHCARDS + "knew: " + knew.joinToString(", ").ifEmpty { "none" } +
            "; didn't know: " + didNotKnow.joinToString(", ").ifEmpty { "none" }

    // The fronts of the cards the learner knew, or null if this isn't a flashcards answer.
    fun knewFrom(answer: String): Set<String>? {
        val rest = after(answer, FLASHCARDS) ?: return null
        val knew = rest.substringAfter("knew:", "").substringBefore(";")
        return knew.split(",").map { it.trim() }.filter { it.isNotEmpty() && it != "none" }.toSet()
    }

    fun selfRated(rating: String) = SELF_RATED + rating
    fun selfRatedFrom(answer: String) = after(answer, SELF_RATED)

    fun recognised(text: String) = RECOGNISED + text.trim()
    fun recognisedFrom(answer: String) = after(answer, RECOGNISED)
}

// Finds quiz templates in the tutor's text and turns them into MessageParts, and checks them.
// To add a new template: describe it in quiz_templates.md, add its name to TEMPLATE_NAMES, a
// reader in readTemplate(), an answer format in QuizAnswers, and a card in QuizCard.kt.
object QuizParser {

    const val COMPLETE_SENTENCE = "COMPLETE_SENTENCE"
    const val MULTIPLE_CHOICE = "MULTIPLE_CHOICE"
    const val TRUE_FALSE = "TRUE_FALSE"
    const val SPOT_THE_MISTAKE = "SPOT_THE_MISTAKE"
    const val TYPE_TRANSLATION = "TYPE_TRANSLATION"
    const val CONNECT_PAIRS = "CONNECT_PAIRS"
    const val ARRANGE_SENTENCE = "ARRANGE_SENTENCE"
    const val SORT_INTO_GROUPS = "SORT_INTO_GROUPS"
    const val FLASHCARDS = "FLASHCARDS"
    const val LISTEN_AND_CHOOSE = "LISTEN_AND_CHOOSE"
    const val LISTEN_AND_REPEAT = "LISTEN_AND_REPEAT"
    const val SAY_IT = "SAY_IT"

    private val TEMPLATE_NAMES = listOf(
        COMPLETE_SENTENCE, MULTIPLE_CHOICE, TRUE_FALSE, SPOT_THE_MISTAKE, TYPE_TRANSLATION,
        CONNECT_PAIRS, ARRANGE_SENTENCE, SORT_INTO_GROUPS, FLASHCARDS,
        LISTEN_AND_CHOOSE, LISTEN_AND_REPEAT, SAY_IT
    )

    // Templates that need the phone to speak the language, or to recognise speech in it.
    private val NEEDS_VOICE = setOf(LISTEN_AND_CHOOSE, LISTEN_AND_REPEAT)
    private val NEEDS_SPEECH_RECOGNITION = setOf(SAY_IT)

    // The text of an automatic answer message (e.g. "Selected answer: be"), or null if the
    // message isn't one. Cards read it with the QuizAnswers functions.
    fun answerFrom(message: ChatMessage): String? = message.text.takeIf { message.automated }

    // Which templates work in a chat, given what the phone can do for this language right now.
    fun availability(language: Language, canSpeak: Boolean, canRecognise: Boolean): QuizAvailability {
        val unavailable = mutableMapOf<String, String>()
        if (!canSpeak) {
            NEEDS_VOICE.forEach { unavailable[it] = "the phone has no voice for ${language.name}" }
        }
        if (!canRecognise) {
            NEEDS_SPEECH_RECOGNITION.forEach {
                unavailable[it] = "the phone has no speech recognition for ${language.name}"
            }
        }
        return QuizAvailability(TEMPLATE_NAMES.filter { it !in unavailable }, unavailable)
    }

    // ---------- Turning a reply into text and quiz parts ----------

    // streaming = true while the reply is still arriving: anything from a template header on is
    // hidden until the template is complete (so its raw text never flashes up).
    fun parse(text: String, streaming: Boolean = false): List<MessagePart> {
        val lines = text.lines()
        val parts = mutableListOf<MessagePart>()
        val buffer = StringBuilder()

        fun flushText() {
            val chunk = buffer.toString().trim()
            if (chunk.isNotEmpty()) parts.add(MessagePart.Text(chunk))
            buffer.setLength(0)
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val name = templateName(line)
            if (name != null) {
                val result = readTemplate(name, lines, i + 1)
                if (result is ReadResult.Ok) {
                    flushText()
                    parts.add(result.quiz)
                    i = result.nextLine
                    continue
                }
                if (streaming) {
                    flushText()
                    return parts
                }
            } else if (streaming && (looksLikeHeader(line) || (i == lines.lastIndex && mayBecomeHeader(line)))) {
                // A (possibly misspelled) header, or the start of one still arriving: hide it.
                flushText()
                return parts
            }
            buffer.append(line).append('\n')
            i++
        }
        flushText()
        return parts
    }

    // ---------- Checking a finished reply ----------

    // Returns what's wrong with the quiz in a finished reply, or null if it's fine (or has none).
    fun findProblem(text: String, availability: QuizAvailability): String? {
        val lines = text.lines()
        var quizzes = 0
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (templateName(line) != null || looksLikeHeader(line)) {
                val name = templateName(line)
                    ?: return "the line \"${line.trim()}\" looks like a template name but isn't one. " +
                        "Write the template name exactly, in capitals, alone on its line, " +
                        "e.g. ${closestTemplateName(line)}"
                availability.unavailable[name]?.let { reason ->
                    return "$name can't be used in this chat ($reason). " +
                        "Use one of these instead: ${availability.available.joinToString(", ")}"
                }
                when (val result = readTemplate(name, lines, i + 1)) {
                    is ReadResult.Problem -> return "in the $name quiz, ${result.reason}"
                    is ReadResult.Ok -> {
                        quizzes++
                        i = result.nextLine
                        continue
                    }
                }
            }
            i++
        }
        if (quizzes > 1) return "it contained $quizzes quizzes, but only one quiz per message is allowed"
        return null
    }

    // The hidden message that tells the tutor its quiz couldn't be shown.
    fun repairMessage(problem: String): String =
        "[App: the learner has NOT seen your last message, because its quiz couldn't be shown: " +
            "$problem. Send your whole message again, with the quiz written exactly as described " +
            "in the QUIZ TEMPLATES.]"

    // Last resort: the reply with the broken quiz cut off (from its header onwards).
    fun withoutBrokenQuiz(text: String): String {
        val lines = text.lines()
        val headerAt = lines.indexOfFirst { templateName(it) != null || looksLikeHeader(it) }
        return if (headerAt < 0) text else lines.take(headerAt).joinToString("\n").trim()
    }

    // ---------- Read-aloud and drawing helpers ----------

    // What read-aloud should say for a reply. Quizzes that would give the answer away (or that
    // have their own play button) aren't read out.
    fun spokenText(text: String): String =
        parse(text).mapNotNull { part ->
            when (part) {
                is MessagePart.Text -> part.text
                is MessagePart.CompleteSentence -> part.sentence.replace(GAP, " … ")
                is MessagePart.MultipleChoice -> part.question
                is MessagePart.TrueFalse -> part.statement
                is MessagePart.ArrangeSentence -> part.prompt
                is MessagePart.SpotTheMistake, is MessagePart.TypeTranslation,
                is MessagePart.ConnectPairs, is MessagePart.SortIntoGroups,
                is MessagePart.Flashcards, is MessagePart.ListenAndChoose,
                is MessagePart.ListenAndRepeat, is MessagePart.SayIt -> null
            }
        }.joinToString("\n")

    // The sentence split around its gap, so the card can show a blank or the chosen answer.
    fun splitAtGap(sentence: String): Pair<String, String> {
        val match = GAP.find(sentence) ?: return sentence to ""
        return sentence.substring(0, match.range.first) to sentence.substring(match.range.last + 1)
    }

    // A shuffled copy of the items, always in the same order for the same quiz (so the layout
    // doesn't jump around), and never left in the original order.
    fun shuffledForDisplay(items: List<String>, seedText: String): List<String> {
        if (items.size < 2) return items
        val shuffled = items.shuffled(Random(seedText.hashCode()))
        return if (shuffled == items) items.drop(1) + items.first() else shuffled
    }

    // ---------- Internals ----------

    private val GAP = Regex("_+")

    private sealed interface ReadResult {
        data class Ok(val quiz: MessagePart.Quiz, val nextLine: Int) : ReadResult
        data class Problem(val reason: String) : ReadResult
    }

    // Readers report problems by throwing this; readTemplate turns it into a ReadResult.
    private class TemplateProblem(val reason: String) : Exception(reason)

    private fun fail(reason: String): Nothing = throw TemplateProblem(reason)

    // Walks through the lines of a template, skipping blank lines.
    private class Lines(val lines: List<String>, var next: Int) {
        fun peek(): String? {
            var i = next
            while (i < lines.size && lines[i].isBlank()) i++
            return if (i < lines.size) lines[i].trim() else null
        }

        fun take(): String? {
            while (next < lines.size && lines[next].isBlank()) next++
            return if (next < lines.size) lines[next++].trim() else null
        }
    }

    // A plain text line (sentence, question, ...).
    private fun Lines.textLine(what: String): String {
        val line = take()
        if (line == null || line.startsWith("{")) fail("the $what line is missing")
        return line
    }

    // A "{a, b, c}" line.
    private fun Lines.listLine(what: String, example: String): List<String> {
        val line = take() ?: fail("$what is missing")
        return listItems(line) ?: fail("$what must be on its own line, inside curly braces, like $example")
    }

    private fun listItems(line: String): List<String>? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        return trimmed.removePrefix("{").removeSuffix("}")
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun checkCount(items: List<String>, range: IntRange, what: String) {
        if (items.size !in range) fail("there must be ${range.first} to ${range.last} $what (there were ${items.size})")
    }

    private fun checkDistinct(items: List<String>, what: String) {
        if (items.distinct().size != items.size) fail("the $what must all be different")
    }

    private fun readTemplate(name: String, lines: List<String>, start: Int): ReadResult {
        val l = Lines(lines, start)
        return try {
            val quiz: MessagePart.Quiz = when (name) {
                COMPLETE_SENTENCE -> {
                    val sentence = l.textLine("sentence")
                    val options = l.listLine("the options line", "{can, be, see}")
                    checkCount(options, 2..6, "options")
                    if (!GAP.containsMatchIn(sentence)) fail("the sentence must mark the gap with an underscore _")
                    MessagePart.CompleteSentence(sentence, options)
                }
                MULTIPLE_CHOICE -> {
                    val question = l.textLine("question")
                    val options = l.listLine("the answers line", "{dog, cat, bird}")
                    checkCount(options, 2..6, "answers")
                    MessagePart.MultipleChoice(question, options)
                }
                TRUE_FALSE -> MessagePart.TrueFalse(l.textLine("statement"))
                SPOT_THE_MISTAKE -> {
                    val words = l.textLine("sentence").split(Regex("\\s+")).filter { it.isNotEmpty() }
                    if (words.size < 3) fail("the sentence must have at least 3 words")
                    MessagePart.SpotTheMistake(words)
                }
                TYPE_TRANSLATION -> MessagePart.TypeTranslation(l.textLine("text to translate"))
                CONNECT_PAIRS -> {
                    val left = l.listLine("the first list", "{cat, dog, house}")
                    val right = l.listLine("the second list", "{gato, perro, casa}")
                    if (left.size != right.size) {
                        fail("both lists must have the same number of items (they had ${left.size} and ${right.size})")
                    }
                    checkCount(left, 2..6, "items in each list")
                    checkDistinct(left, "items in the first list")
                    checkDistinct(right, "items in the second list")
                    MessagePart.ConnectPairs(left, right)
                }
                ARRANGE_SENTENCE -> {
                    val next = l.peek() ?: fail("the pile of words is missing")
                    val prompt = if (next.startsWith("{")) null else l.textLine("instruction")
                    val words = l.listLine("the pile of words", "{me, gusta, el, café}")
                    checkCount(words, 2..16, "words in the pile")
                    MessagePart.ArrangeSentence(prompt, words)
                }
                SORT_INTO_GROUPS -> {
                    val groups = l.listLine("the groups line", "{masculine, feminine}")
                    val words = l.listLine("the words line", "{perro, casa, libro, mesa}")
                    checkCount(groups, 2..3, "groups")
                    checkCount(words, 3..12, "words")
                    checkDistinct(groups, "groups")
                    checkDistinct(words, "words")
                    MessagePart.SortIntoGroups(groups, words)
                }
                FLASHCARDS -> {
                    val items = l.listLine("the cards line", "{perro = dog, casa = house}")
                    checkCount(items, 2..10, "cards")
                    val cards = items.map { item ->
                        val sides = item.split("=")
                        if (sides.size != 2 || sides.any { it.isBlank() }) {
                            fail("each card must be written as front = back (\"$item\" isn't)")
                        }
                        sides[0].trim() to sides[1].trim()
                    }
                    checkDistinct(cards.map { it.first }, "card fronts")
                    MessagePart.Flashcards(cards)
                }
                LISTEN_AND_CHOOSE -> {
                    val sentence = l.textLine("sentence to read aloud")
                    val options = l.listLine("the options line", "{Tengo un perro., Tengo un pelo.}")
                    checkCount(options, 2..4, "options")
                    if (options.none { sameWords(it, sentence) }) {
                        fail("one option must be exactly the sentence that is read aloud")
                    }
                    MessagePart.ListenAndChoose(sentence, options)
                }
                LISTEN_AND_REPEAT -> MessagePart.ListenAndRepeat(l.textLine("sentence"))
                SAY_IT -> MessagePart.SayIt(l.textLine("sentence"))
                else -> fail("$name is not a known template")
            }
            ReadResult.Ok(quiz, l.next)
        } catch (e: TemplateProblem) {
            ReadResult.Problem(e.reason)
        }
    }

    // Same words, ignoring capitals and punctuation.
    private fun sameWords(a: String, b: String): Boolean {
        fun simplify(s: String) = s.lowercase().filter { it.isLetterOrDigit() || it == '\'' || it == ' ' }
            .split(' ').filter { it.isNotEmpty() }
        return simplify(a) == simplify(b)
    }

    private fun cleaned(line: String) = line.trim().trim('*', '`', '#', ':', '.', ' ')

    // The exact template name on a line, ignoring stray markdown like **NAME** or `NAME`.
    private fun templateName(line: String): String? = cleaned(line).takeIf { it in TEMPLATE_NAMES }

    // Does this line look like a template header, perhaps with a typo or in lower case?
    // Only lines written like an identifier (with "_" or in capitals) count, so ordinary
    // sentences such as "Complete the sentence:" are never mistaken for one. Short names allow
    // fewer typos, so ordinary words aren't mistaken for them.
    private fun looksLikeHeader(line: String): Boolean {
        val name = cleaned(line)
        if (name.length !in 5..40 || name.none { it.isLetter() }) return false
        val identifierLike = name.contains('_') || name == name.uppercase()
        if (!identifierLike) return false
        val normalized = normalize(name)
        return TEMPLATE_NAMES.any { editDistance(it, normalized) <= maxOf(1, it.length / 5) }
    }

    private fun closestTemplateName(line: String): String {
        val normalized = normalize(cleaned(line))
        return TEMPLATE_NAMES.minByOrNull { editDistance(it, normalized) } ?: COMPLETE_SENTENCE
    }

    // While streaming: could this unfinished last line still turn into a template header?
    private fun mayBecomeHeader(line: String): Boolean {
        val name = cleaned(line)
        if (name.isEmpty() || !(name.contains('_') || name == name.uppercase())) return false
        val normalized = normalize(name)
        return TEMPLATE_NAMES.any { it.startsWith(normalized) }
    }

    private fun normalize(name: String) = name.uppercase().replace(Regex("[\\s-]+"), "_")

    // How many single-letter edits turn a into b (Levenshtein distance).
    private fun editDistance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
            }
            previous = current
        }
        return previous[b.length]
    }
}
