package com.languagechat.app

// Turns written Klingon into the sound symbols the Kokoro voice reads.
//
// Klingon spelling is exactly phonetic (each letter or letter group always makes the same
// sound), so simple rules are enough. Kokoro has no real "tlh" sound, so it becomes "tl".
// Stress follows a simplified version of the rules in The Klingon Dictionary: the root
// syllable is stressed (after a pronoun prefix like jI- or vI-), and so are the endings
// -be' and -Qo' (not).
object KlingonPhonemes {

    // Longest letter groups first, so "tlh" wins over "t", and "ch" over "c".
    private val letters = listOf(
        "tlh" to "tl", "ch" to "ʧ", "gh" to "ɣ", "ng" to "ŋ",
        "a" to "ɑ", "b" to "b", "D" to "ɖ", "e" to "ɛ", "H" to "x", "I" to "ɪ", "j" to "ʤ",
        "l" to "l", "m" to "m", "n" to "n", "o" to "o", "p" to "p", "q" to "q", "Q" to "qχ",
        "r" to "r", "S" to "ʂ", "t" to "t", "u" to "u", "v" to "v", "w" to "w", "y" to "j",
        "'" to "ʔ", "’" to "ʔ", "‘" to "ʔ",
        // Common slips: letters that don't exist in Klingon, read as the nearest one.
        "d" to "ɖ", "h" to "x", "i" to "ɪ", "s" to "ʂ", "k" to "q", "c" to "ʧ",
        "f" to "f", "g" to "ɡ", "x" to "x", "z" to "z"
    )

    private val vowels = setOf("ɑ", "ɛ", "ɪ", "o", "u")

    // Verb prefixes that say who does what to whom (jI-, vI-, yI-, ...). They're not stressed.
    private val pronounPrefixes = setOf(
        "bI", "bo", "che", "cho", "Da", "DI", "Du", "gho", "HI", "jI", "ju", "lI", "lu",
        "ma", "mu", "nI", "nu", "pe", "pI", "qa", "re", "Sa", "Su", "tI", "tu", "vI", "wI", "yI"
    )

    private val stressedEndings = listOf("be'", "Qo'")

    private val wordPattern = Regex("[A-Za-z'’‘]+")

    // One array of sound symbols (as Unicode code points) per sentence, ready for Kokoro.
    fun sentences(text: String): Array<IntArray> =
        splitSentences(text)
            .map { phonemize(it) }
            .filter { line -> line.any { it.isLetter() } }
            .map { line -> codePointsOf(line) }
            .toTypedArray()

    // A whole sentence: words become sound symbols, punctuation Kokoro knows is kept.
    fun phonemize(sentence: String): String {
        val out = StringBuilder()
        var last = 0
        for (match in wordPattern.findAll(sentence)) {
            out.append(keepPunctuation(sentence.substring(last, match.range.first)))
            out.append(word(match.value))
            last = match.range.last + 1
        }
        out.append(keepPunctuation(sentence.substring(last)))
        return out.toString().replace(Regex(" +"), " ").trim()
    }

    // One word, with stress marks (ˈ) before stressed syllables.
    fun word(word: String): String {
        val sounds = letterSounds(word)
        val syllables = syllables(sounds)
        if (syllables.isEmpty()) return sounds.joinToString("")

        val stressed = mutableSetOf<Int>()
        val firstSyllableText = word.substring(0, syllableEnd(word, syllables[0]))
        stressed += if (syllables.size > 1 && firstSyllableText in pronounPrefixes) 1 else 0
        if (syllables.size > 1 && stressedEndings.any { word.replace('’', '\'').endsWith(it) }) {
            stressed += syllables.lastIndex
        }

        return syllables.mapIndexed { i, syllable ->
            (if (i in stressed) "ˈ" else "") + syllable.joinToString("")
        }.joinToString("")
    }

    // The word as a list of sounds, one per Klingon letter.
    private fun letterSounds(word: String): List<String> {
        val sounds = mutableListOf<String>()
        var i = 0
        while (i < word.length) {
            val match = letters.firstOrNull { (letter, _) -> word.startsWith(letter, i) }
                // Capitals that aren't Klingon letters (e.g. at the start of a sentence):
                // read them as the lower-case letter.
                ?: letters.firstOrNull { (letter, _) -> word.startsWith(letter, i, ignoreCase = true) }
            if (match == null) {
                i++
                continue
            }
            sounds += match.second
            i += match.first.length
        }
        return sounds
    }

    // Klingon syllables start with exactly one consonant, so each vowel takes the consonant
    // just before it, and any other consonants close the syllable before.
    private fun syllables(sounds: List<String>): List<List<String>> {
        val vowelPositions = sounds.indices.filter { sounds[it] in vowels }
        if (vowelPositions.isEmpty()) return emptyList()
        val starts = vowelPositions.mapIndexed { n, v ->
            if (n == 0) 0 else if (v - 1 > vowelPositions[n - 1]) v - 1 else v
        }
        return starts.mapIndexed { n, start ->
            sounds.subList(start, if (n + 1 < starts.size) starts[n + 1] else sounds.size)
        }
    }

    // How many characters of the written word make up the given (first) syllable.
    private fun syllableEnd(word: String, syllable: List<String>): Int {
        var i = 0
        var count = 0
        while (i < word.length && count < syllable.size) {
            val match = letters.firstOrNull { (letter, _) -> word.startsWith(letter, i) }
                ?: letters.firstOrNull { (letter, _) -> word.startsWith(letter, i, ignoreCase = true) }
            if (match == null) {
                i++
                continue
            }
            i += match.first.length
            count++
        }
        return i
    }

    private fun splitSentences(text: String): List<String> =
        Regex("[^.!?\\n]+[.!?]*").findAll(text).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()

    // Kokoro understands these punctuation marks (they shape pauses and intonation).
    private fun keepPunctuation(between: String): String =
        between.map { if (it in ",.!?;:") it else ' ' }.joinToString("")
}

// The Unicode code points of a text (what Kokoro reads), joining surrogate pairs.
private fun codePointsOf(text: String): IntArray {
    val points = ArrayList<Int>()
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            points += ((c.code - 0xD800) shl 10) + (text[i + 1].code - 0xDC00) + 0x10000
            i += 2
        } else {
            points += c.code
            i++
        }
    }
    return points.toIntArray()
}
