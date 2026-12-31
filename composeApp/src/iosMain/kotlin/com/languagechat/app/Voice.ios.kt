package com.languagechat.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.AVFAudio.*
import platform.Foundation.*
import platform.Speech.*
import platform.darwin.*

// The iPhone voice: Apple's speech recognition (mic) and Apple's voices for reading aloud.

// One audio setup for both listening and speaking (sound comes from the loudspeaker).
private fun useAudioSession() {
    val session = AVAudioSession.sharedInstance()
    session.setCategory(
        AVAudioSessionCategoryPlayAndRecord,
        mode = AVAudioSessionModeDefault,
        options = AVAudioSessionCategoryOptionDefaultToSpeaker or AVAudioSessionCategoryOptionAllowBluetooth,
        error = null
    )
    session.setActive(true, error = null)
}

// ---------- Speech recognition ----------

actual class VoiceInput actual constructor() {

    private var listening by mutableStateOf(false)
    actual val isListening: Boolean
        get() = listening

    private var engine: AVAudioEngine? = null
    private var request: SFSpeechAudioBufferRecognitionRequest? = null
    private var task: SFSpeechRecognitionTask? = null

    // Whether a language works is only known when listening starts (see start()).
    actual fun isAvailable(): Boolean = true

    actual fun start(languageTag: String, onText: (String) -> Unit, onError: (String) -> Unit) {
        release()
        val locale = recognitionLocale(languageTag)
        val recognizer = locale?.let { SFSpeechRecognizer(locale = it) }
        if (recognizer == null) {
            onError("Speech recognition isn't available for this language on your iPhone.")
            return
        }
        useAudioSession()

        val newRequest = SFSpeechAudioBufferRecognitionRequest()
        newRequest.shouldReportPartialResults = true
        val newEngine = AVAudioEngine()
        val input = newEngine.inputNode
        input.installTapOnBus(0u, bufferSize = 1024u, format = input.outputFormatForBus(0u)) { buffer, _ ->
            if (buffer != null) newRequest.appendAudioPCMBuffer(buffer)
        }
        newEngine.prepare()
        if (!newEngine.startAndReturnError(null)) {
            input.removeTapOnBus(0u)
            onError("Couldn't use the microphone.")
            return
        }
        engine = newEngine
        request = newRequest
        listening = true

        task = recognizer.recognitionTaskWithRequest(newRequest) { result, error ->
            dispatch_async(dispatch_get_main_queue()) {
                val text = result?.bestTranscription?.formattedString
                if (!text.isNullOrBlank()) onText(text)
                if (error != null) {
                    val wasListening = listening
                    release()
                    // No words heard isn't worth an error message.
                    if (wasListening && text.isNullOrBlank() && request == null && error.code != 1110L &&
                        error.code != 216L && error.code != 301L
                    ) {
                        onError("Speech recognition stopped: ${error.localizedDescription}")
                    }
                }
            }
        }
    }

    // Stops listening; the last words still arrive through onText.
    actual fun stop() {
        engine?.stop()
        engine?.inputNode?.removeTapOnBus(0u)
        engine = null
        request?.endAudio()
        // Give recognition a moment to deliver the final words, then tidy up.
        MainScope().launch {
            delay(1500)
            release()
        }
    }

    actual fun release() {
        task?.cancel()
        task = null
        engine?.stop()
        engine?.inputNode?.removeTapOnBus(0u)
        engine = null
        request?.endAudio()
        request = null
        listening = false
    }
}

// Apple's recognition languages are full regions (e.g. "es-ES"); pick the best for a tag like "es".
private fun recognitionLocale(languageTag: String): NSLocale? {
    fun normal(id: String) = id.replace('_', '-').lowercase()
    val wanted = normal(languageTag)
    val supported = SFSpeechRecognizer.supportedLocales().mapNotNull { (it as? NSLocale)?.localeIdentifier }
    val match = supported.firstOrNull { normal(it) == wanted }
        ?: supported.firstOrNull { normal(it).startsWith("$wanted-") }
        ?: return null
    return NSLocale(localeIdentifier = match)
}

// ---------- Reading aloud ----------

actual fun createSpeaker(languageTag: String, enginePackage: String?, speechRate: Float): ReadAloudVoice =
    IosSpeaker(languageTag, speechRate)

// Apple's voice is recorded into sound buffers and played through our own player, so muting
// only turns the player's volume down: the reading carries on silently, and unmuting picks
// it up where it has got to.
class IosSpeaker(languageTag: String, private val speechRate: Float) : ReadAloudVoice {

    private val voice: AVSpeechSynthesisVoice? = findVoice(languageTag)
    private var synthesizer = AVSpeechSynthesizer()

    override val available: Boolean? = voice != null

    private var engine: AVAudioEngine? = null
    private var player: AVAudioPlayerNode? = null
    private var playerFormat: AVAudioFormat? = null

    // Each speak() gets a new number; sound from an older one is ignored.
    private var current = 0
    private var muted = false
    private var audibleAnyway = false

    override fun speak(text: String, alwaysAudible: Boolean) {
        val spoken = SpokenText.spokenPart(text)
        if (spoken.isBlank() || voice == null) return
        stop()
        val id = current
        audibleAnyway = alwaysAudible
        applyVolume()

        val utterance = AVSpeechUtterance(string = spoken)
        utterance.voice = voice
        utterance.rate = AVSpeechUtteranceDefaultSpeechRate * speechRate
        synthesizer.writeUtterance(utterance) { buffer ->
            val pcm = buffer as? AVAudioPCMBuffer
            if (pcm != null && pcm.frameLength > 0u) {
                dispatch_async(dispatch_get_main_queue()) {
                    if (id == current) play(pcm)
                }
            }
        }
    }

    private fun play(pcm: AVAudioPCMBuffer) {
        val node = playerFor(pcm.format) ?: return
        node.scheduleBuffer(pcm, completionHandler = null)
        node.play()
    }

    // The player, set up for this sound format (made the first time, or when it changes).
    private fun playerFor(format: AVAudioFormat): AVAudioPlayerNode? {
        val existing = player
        if (existing != null && playerFormat?.isEqual(format) == true) return existing

        engine?.stop()
        useAudioSession()
        val newEngine = AVAudioEngine()
        val node = AVAudioPlayerNode()
        newEngine.attachNode(node)
        newEngine.connect(node, to = newEngine.mainMixerNode, format = format)
        newEngine.prepare()
        if (!newEngine.startAndReturnError(null)) return null
        engine = newEngine
        player = node
        playerFormat = format
        applyVolume()
        return node
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        audibleAnyway = false
        applyVolume()
    }

    private fun applyVolume() {
        player?.volume = if (muted && !audibleAnyway) 0f else 1f
    }

    override fun stop() {
        current++
        // A fresh synthesizer: anything the old one still makes is ignored (older number).
        synthesizer = AVSpeechSynthesizer()
        player?.stop()
    }

    override fun shutdown() {
        stop()
        engine?.stop()
        engine = null
        player = null
        playerFormat = null
    }
}

// A voice for the language, preferring the exact region (e.g. "pt-PT" for European
// Portuguese) and the best quality installed: Premium, then Enhanced (optional downloads in
// Settings → Accessibility → Spoken Content → Voices), then the standard voice.
private fun findVoice(languageTag: String): AVSpeechSynthesisVoice? {
    val voices = AVSpeechSynthesisVoice.speechVoices().mapNotNull { it as? AVSpeechSynthesisVoice }
    fun normal(tag: String) = tag.replace('_', '-').lowercase()
    val wanted = normal(languageTag)
    val prefix = wanted.substringBefore('-')
    val exact = voices.filter { normal(it.language) == wanted }
    val candidates = exact.ifEmpty { voices.filter { normal(it.language).startsWith("$prefix-") } }
    fun rank(voice: AVSpeechSynthesisVoice): Int {
        val id = voice.identifier.lowercase()
        return when {
            "premium" in id -> 0
            "enhanced" in id -> 1
            else -> 2
        }
    }
    return candidates.minByOrNull { rank(it) } ?: AVSpeechSynthesisVoice.voiceWithLanguage(languageTag)
}
