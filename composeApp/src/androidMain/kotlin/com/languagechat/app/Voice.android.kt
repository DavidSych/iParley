package com.languagechat.app

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File as JavaFile
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

// The Android voice: Google speech recognition (mic) and Android text-to-speech.
// Same as in Parley.

actual fun createSpeaker(languageTag: String, enginePackage: String?, speechRate: Float): ReadAloudVoice =
    Speaker(AndroidPlatform.context, languageTag, enginePackage, speechRate)

// Speech-to-text using the phone's own speech recognition (on a Pixel it runs on the device,
// so it's free and private). Must be used from the main thread.
actual class VoiceInput actual constructor() {

    private val context: Context get() = AndroidPlatform.context

    private var listening by mutableStateOf(false)
    actual val isListening: Boolean
        get() = listening

    private var recognizer: SpeechRecognizer? = null

    actual fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    // Starts listening. onText gets the words recognised so far (updated while you speak).
    actual fun start(languageTag: String, onText: (String) -> Unit, onError: (String) -> Unit) {
        release()
        val newRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = newRecognizer

        newRecognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                bestResult(partialResults)?.let(onText)
            }

            override fun onResults(results: Bundle?) {
                bestResult(results)?.let(onText)
                release()
            }

            override fun onError(error: Int) {
                release()
                // "Heard nothing" isn't worth an error message.
                if (error != SpeechRecognizer.ERROR_NO_MATCH &&
                    error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT &&
                    error != SpeechRecognizer.ERROR_CLIENT
                ) {
                    onError(errorMessage(error))
                }
            }
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        listening = true
        newRecognizer.startListening(intent)
    }

    // Stops listening; the final words still arrive through onText.
    actual fun stop() {
        recognizer?.stopListening()
    }

    actual fun release() {
        recognizer?.destroy()
        recognizer = null
        listening = false
    }

    private fun bestResult(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()?.takeIf { it.isNotBlank() }

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "The app needs microphone permission."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Speech recognition needs the internet for this language."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            "Speech recognition isn't available for this language on your phone. You may be able " +
                "to download it in Settings → System → Languages → Speech."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognition is busy. Try again."
        SpeechRecognizer.ERROR_AUDIO -> "Couldn't use the microphone."
        else -> "Speech recognition failed (error $error)."
    }
}

// Reads the tutor's replies aloud with the phone's text-to-speech voices.
// The voice is recorded to small audio files sentence by sentence and played from there,
// so it can be muted and unmuted while it plays (it keeps going silently in between).
// enginePackage picks a specific engine (e.g. the Klingon add-on); null = the phone's default.
class Speaker(
    context: Context,
    languageTag: String,
    private val enginePackage: String? = null,
    private val speechRate: Float = 0.9f
) : ReadAloudVoice {

    // null while starting up, then true/false: does the phone have a voice for this language?
    private var availableState by mutableStateOf<Boolean?>(null)
    override val available: Boolean?
        get() = availableState

    private var tts: TextToSpeech? = null

    private val cacheDir = JavaFile(context.applicationContext.cacheDir, "speech").apply { mkdirs() }
    private val worker = Executors.newSingleThreadExecutor()

    // Each speak() gets a new number; anything with an older number stops.
    private val current = AtomicInteger(0)

    // Sentences being recorded: utterance id -> signal when its file is ready.
    private val recording = ConcurrentHashMap<String, CountDownLatch>()

    // Some engines (e.g. the Klingon add-on) can't record to a file. Then sentences are spoken
    // directly, one at a time, and muting takes effect from the next sentence.
    @Volatile private var speakDirectly = false
    private val directSentences = java.util.concurrent.ConcurrentLinkedQueue<String>()
    @Volatile private var directId = 0

    @Volatile private var muted = false
    @Volatile private var audibleAnyway = false
    private var player: MediaPlayer? = null

    init {
        val listener = TextToSpeech.OnInitListener { status ->
            val engine = tts
            availableState = status == TextToSpeech.SUCCESS && engine != null && configure(engine, languageTag)
        }
        tts = if (enginePackage != null) {
            TextToSpeech(context.applicationContext, listener, enginePackage)
        } else {
            TextToSpeech(context.applicationContext, listener)
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                finished(utteranceId)
                if (utteranceId?.startsWith("direct-$directId-") == true) speakNextDirect()
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished(utteranceId)
            override fun onError(utteranceId: String?, errorCode: Int) = finished(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
        })
    }

    private fun finished(utteranceId: String?) {
        utteranceId?.let { recording.remove(it)?.countDown() }
    }

    // Picks the voice for the language. Returns false if there is none.
    private fun configure(engine: TextToSpeech, languageTag: String): Boolean {
        // If a specific engine was asked for but isn't installed, Android quietly uses the
        // default one instead, which would read e.g. Klingon with the wrong voice. Don't.
        if (enginePackage != null && engine.engines.none { it.name == enginePackage }) return false

        engine.setSpeechRate(speechRate)
        val locale = Locale.forLanguageTag(languageTag)
        if (engine.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE) return true

        if (enginePackage != null) {
            // A dedicated engine may name its language slightly differently: look for it.
            val match = try {
                engine.availableLanguages?.firstOrNull { it.language == locale.language }
            } catch (e: Exception) {
                null
            }
            if (match != null) engine.setLanguage(match)
            return true // a dedicated engine speaks its language with its own default voice
        }
        return false
    }

    // Speaks a reply, skipping the English parts in (brackets).
    override fun speak(text: String, alwaysAudible: Boolean) {
        val engine = tts
        if (available != true || engine == null) return
        val sentences = SpokenText.splitSentences(SpokenText.spokenPart(text))
        if (sentences.isEmpty()) return
        stop() // whatever was being read before
        val id = current.incrementAndGet()
        audibleAnyway = alwaysAudible
        if (speakDirectly) {
            speakDirect(engine, sentences, id)
        } else {
            worker.execute { recordAndPlay(engine, sentences, id) }
        }
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        audibleAnyway = false
        synchronized(this) { player?.let { applyVolume(it) } }
    }

    override fun stop() {
        current.incrementAndGet()
        directSentences.clear()
        tts?.stop()
        recording.values.forEach { it.countDown() }
        recording.clear()
        stopPlayer()
    }

    override fun shutdown() {
        stop()
        worker.shutdown()
        tts?.shutdown()
        tts = null
    }

    // Asks the engine to record every sentence (it works through them in order), and plays
    // each one as soon as it's ready, so the first sentence starts quickly.
    private fun recordAndPlay(engine: TextToSpeech, sentences: List<String>, id: Int) {
        val files = sentences.mapIndexed { i, sentence ->
            val utteranceId = "reply-$id-$i"
            val file = JavaFile(cacheDir, "$utteranceId.wav")
            val ready = CountDownLatch(1)
            recording[utteranceId] = ready
            val result = engine.synthesizeToFile(sentence, Bundle(), file, utteranceId)
            if (result != TextToSpeech.SUCCESS) finished(utteranceId)
            Triple(file, ready, utteranceId)
        }
        try {
            for ((index, recorded) in files.withIndex()) {
                val (file, ready, _) = recorded
                // Wait for the recording (but give up on a stuck engine: 5 s for the first
                // sentence, 30 s for the others).
                var waited = 0
                var gaveUp = false
                while (!ready.await(100, TimeUnit.MILLISECONDS)) {
                    if (current.get() != id) return
                    if (++waited > (if (index == 0) 50 else 300)) {
                        gaveUp = true
                        break
                    }
                }
                if (current.get() != id) return
                // A WAV file is at least 44 bytes of header; less means nothing was recorded.
                if (gaveUp || file.length() <= 44) {
                    if (index == 0) {
                        // This engine can't record: speak directly from now on.
                        speakDirectly = true
                        engine.stop()
                        speakDirect(engine, sentences, id)
                    }
                    return
                }
                playFile(file, id)
            }
        } finally {
            files.forEach { (file, _, utteranceId) ->
                recording.remove(utteranceId)
                file.delete()
            }
        }
    }

    // Speaks sentences directly through the engine, one at a time, each at the volume that
    // applies when it starts (so muting silences the following sentences).
    private fun speakDirect(engine: TextToSpeech, sentences: List<String>, id: Int) {
        if (current.get() != id) return
        directSentences.clear()
        directSentences.addAll(sentences)
        directId = id
        speakNextDirect()
    }

    private fun speakNextDirect() {
        val engine = tts ?: return
        val id = directId
        if (current.get() != id) return
        val sentence = directSentences.poll() ?: return
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, if (muted && !audibleAnyway) 0f else 1f)
        }
        engine.speak(sentence, TextToSpeech.QUEUE_ADD, params, "direct-$id-${directSentences.size}")
    }

    // Plays one recorded sentence and waits until it has finished (or was stopped).
    private fun playFile(file: JavaFile, id: Int) {
        val done = CountDownLatch(1)
        val mediaPlayer = MediaPlayer()
        try {
            mediaPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mediaPlayer.setDataSource(file.path)
            mediaPlayer.prepare()
            mediaPlayer.setOnCompletionListener { done.countDown() }
            synchronized(this) {
                if (current.get() != id) return
                applyVolume(mediaPlayer)
                player = mediaPlayer
                mediaPlayer.start()
            }
            while (!done.await(100, TimeUnit.MILLISECONDS)) {
                if (current.get() != id) break
            }
        } catch (e: Exception) {
            // A sentence that can't be played is skipped.
        } finally {
            synchronized(this) {
                if (player === mediaPlayer) player = null
                mediaPlayer.release()
            }
        }
    }

    private fun applyVolume(mediaPlayer: MediaPlayer) {
        val volume = if (muted && !audibleAnyway) 0f else 1f
        mediaPlayer.setVolume(volume, volume)
    }

    @Synchronized
    private fun stopPlayer() {
        try {
            player?.pause()
        } catch (e: IllegalStateException) {
            // Not playing.
        }
    }
}
