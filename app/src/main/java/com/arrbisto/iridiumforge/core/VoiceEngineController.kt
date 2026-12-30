package com.arrbisto.iridiumforge.core

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class VoiceProfile(
    val id: String,
    val displayName: String,
    val pitch: Float,
    val rate: Float,
    val note: String,
)

class VoiceEngineController(private val context: Context) {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isDuplexActive = MutableStateFlow(false)
    val isDuplexActive: StateFlow<Boolean> = _isDuplexActive.asStateFlow()

    private val _statusText = MutableStateFlow("Voice ready (Kokoro-ready / Android TTS fallback)")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private var activeVoiceId = "af_nova"
    private var onFinalTranscript: ((String) -> Unit)? = null

    val profiles: List<VoiceProfile> = listOf(
        VoiceProfile("af_bella", "Bella", 1.06f, 0.98f, "Warm expressive tone with soft pacing."),
        VoiceProfile("af_nicole", "Nicole", 0.96f, 0.94f, "Calm studio cadence tuned for long explanations."),
        VoiceProfile("af_nova", "Nova", 1.03f, 1.02f, "Crisp energetic conversational assistant profile."),
        VoiceProfile("af_sarah", "Sarah", 1.00f, 0.97f, "Balanced neutral technical briefing voice."),
    )

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.US
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {
                        _isSpeaking.value = true
                    }

                    override fun onDone(id: String?) {
                        _isSpeaking.value = false
                        if (_isDuplexActive.value) {
                            startListeningInternal()
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) {
                        _isSpeaking.value = false
                    }
                })
                applyProfile(activeVoiceId)
            }
        }
    }

    fun selectVoice(voiceId: String) {
        activeVoiceId = voiceId
        IridiumNativeBridge.selectVoice(voiceId)
        applyProfile(voiceId)
        val p = profiles.find { it.id == voiceId }
        _statusText.value = "Active voice: ${p?.displayName ?: voiceId}"
    }

    private fun applyProfile(voiceId: String) {
        val p = profiles.find { it.id == voiceId } ?: profiles[2]
        tts?.setPitch(p.pitch)
        tts?.setSpeechRate(p.rate)
    }

    fun speak(rawText: String) {
        val clean = rawText
            .replace(Regex("```[\\s\\S]*?```"), " Code block available in chat. ")
            .replace(Regex("[*_`#]"), "")
            .trim()
        if (!ttsReady || clean.isEmpty()) return

        stopSpeaking()
        val sentences = clean.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotBlank() }
        sentences.forEachIndexed { idx, s ->
            val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val utterId = "forge_${System.currentTimeMillis()}_$idx"
            tts?.speak(s, mode, null, utterId)
            if (idx < sentences.lastIndex) {
                tts?.playSilentUtterance(160L, TextToSpeech.QUEUE_ADD, "${utterId}_pause")
            }
        }
    }

    fun stopSpeaking() {
        tts?.stop()
        _isSpeaking.value = false
    }

    fun startPushToTalk(onResult: (String) -> Unit) {
        onFinalTranscript = onResult
        stopSpeaking() // barge-in interrupt
        startListeningInternal()
    }

    fun stopPushToTalk() {
        runCatching { recognizer?.stopListening() }
        _isListening.value = false
    }

    fun toggleDuplex(enabled: Boolean, onResult: (String) -> Unit) {
        _isDuplexActive.value = enabled
        onFinalTranscript = onResult
        if (enabled) {
            stopSpeaking()
            _statusText.value = "Hands-free duplex active (speak to interrupt)"
            startListeningInternal()
        } else {
            stopPushToTalk()
            _statusText.value = "Hands-free duplex paused"
        }
    }

    private fun startListeningInternal() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _statusText.value = "Speech recognition unavailable on this device"
            return
        }
        val mainHandler = android.os.Handler(context.mainLooper)
        mainHandler.post {
            runCatching {
                recognizer?.destroy()
                recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            _isListening.value = true
                            _statusText.value = "Listening…"
                        }

                        override fun onBeginningOfSpeech() {
                            if (_isSpeaking.value) stopSpeaking()
                        }

                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit

                        override fun onEndOfSpeech() {
                            _isListening.value = false
                        }

                        override fun onError(error: Int) {
                            _isListening.value = false
                            _statusText.value = "Mic idle"
                        }

                        override fun onResults(results: Bundle?) {
                            _isListening.value = false
                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val text = matches?.firstOrNull()?.trim().orEmpty()
                            if (text.isNotEmpty()) {
                                _statusText.value = "Heard: ${text.take(40)}"
                                onFinalTranscript?.invoke(text)
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                }
                recognizer?.startListening(intent)
            }.onFailure {
                _isListening.value = false
                _statusText.value = "Grant microphone permission to use voice"
            }
        }
    }

    fun release() {
        runCatching { recognizer?.destroy() }
        recognizer = null
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
    }
}
