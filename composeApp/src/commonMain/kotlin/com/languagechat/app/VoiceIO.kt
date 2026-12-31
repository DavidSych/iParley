package com.languagechat.app

// Voice: speech recognition (the mic) and reading replies aloud.
// The language rules are shared; the actual speech code is per platform:
//   Android: Voice.android.kt (Google speech services, Android text-to-speech)
//   iPhone:  Voice.ios.kt (Apple's Speech framework, AVSpeechSynthesizer)

// The free "Klingon TTS add-on for boQwI'" from the Play Store (Android only).
const val KLINGON_TTS_ENGINE = "org.tlhInganHol.android.klingonttsengine"

private val Language.isKlingon: Boolean
    get() = code == "klingon"

private val Language.isSuggested: Boolean
    get() = suggestedLanguages.any { it.code == code }

// Mic (speech recognition): only for real languages the phone knows. There's none for Klingon.
val Language.supportsSpeechInput: Boolean
    get() = isSuggested && !isKlingon

// Read-aloud: the phone's voices for real languages. Klingon only on Android (with the add-on);
// iPhones have no Klingon voice.
val Language.supportsReadAloud: Boolean
    get() = isSuggested && !(isKlingon && isIos)

// How fast replies are read aloud (1.0 = the voice's normal speed). A little slower than
// normal helps learners; the Klingon add-on is slow on its own, so it gets a faster setting.
val Language.speechRate: Float
    get() = if (isKlingon) 1.8f else 0.9f

// A specific text-to-speech engine to use (null = the phone's default). Android only.
val Language.ttsEngine: String?
    get() = if (isKlingon) KLINGON_TTS_ENGINE else null

// The language tag the phone's speech services expect.
val Language.localeTag: String
    get() = when (code) {
        "zh" -> "zh-CN"
        "no" -> "nb-NO"
        "pt" -> "pt-PT" // European Portuguese (voice and mic), not Brazilian
        "klingon" -> "tlh"
        else -> code
    }

// Something that reads replies aloud.
interface ReadAloudVoice {
    // null while starting up, then whether it can speak.
    val available: Boolean?

    // Reads text aloud (only the parts outside brackets), replacing whatever was playing.
    // alwaysAudible: a reading the learner asked for (a tapped message or quiz), so it can
    // be heard even while muted.
    fun speak(text: String, alwaysAudible: Boolean = false)

    // Mute/unmute right away. Muted speech keeps going silently where the platform allows it,
    // so unmuting picks it up where it has got to.
    fun setMuted(muted: Boolean)

    fun stop()
    fun shutdown()
}

// Speech-to-text with the phone's own speech recognition. Use from the main thread.
expect class VoiceInput() {
    // True while the mic is listening (the screens watch this).
    val isListening: Boolean

    fun isAvailable(): Boolean

    // Starts listening. onText gets the words recognised so far (updated while you speak).
    fun start(languageTag: String, onText: (String) -> Unit, onError: (String) -> Unit)

    // Stops listening; the final words still arrive through onText.
    fun stop()

    fun release()
}

// Reads replies aloud with the phone's voices.
// enginePackage picks a specific Android engine (the Klingon add-on); ignored on iPhone.
expect fun createSpeaker(languageTag: String, enginePackage: String?, speechRate: Float): ReadAloudVoice

// Text helpers for reading aloud.
object SpokenText {
    // The tutor puts English (translations, explanations) in brackets; only the rest is read.
    fun spokenPart(text: String): String =
        text.replace(Regex("\\([^()]*\\)"), " ")
            .replace(Regex("[ \\t]+"), " ")
            .trim()

    // Sentences (and lines), each read on its own.
    fun splitSentences(text: String): List<String> =
        Regex("[^.!?\\n]+[.!?]*").findAll(text)
            .map { it.value.trim() }
            .filter { line -> line.any { it.isLetterOrDigit() } }
            .toList()
}
