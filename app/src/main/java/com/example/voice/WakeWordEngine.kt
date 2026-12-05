package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Standalone native Android 10+ hands-free "Hey Jarvis" wake-word engine.
 * Mirrors suyogpawate-lab/jarvis `voice/listener.py` & `voice/wake_responses.py`:
 *  - Continuously listens for "Hey Jarvis" / "Jarvis" without requiring Termux
 *  - Supports inline commands ("Hey Jarvis open Spotify") and standalone wake triggers
 *  - Maintains a 20-second follow-up conversation window after each turn
 *  - Auto-pauses while JARVIS is speaking to prevent self-triggering
 */
class WakeWordEngine(
    private val context: Context,
    private val onWakeDetected: (inlineCommand: String?) -> Unit,
    private val onFollowUpCommand: (command: String) -> Unit,
    private val onRmsLevel: (Float) -> Unit,
    private val onPartialText: (String) -> Unit,
    private val onLog: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    @Volatile
    private var enabled = false

    @Volatile
    private var paused = false

    @Volatile
    private var conversationKeepAliveUntilMs = 0L

    @Volatile
    private var wakeWord = "jarvis"

    private val restartRunnable = Runnable {
        if (enabled && !paused) {
            beginCycle()
        }
    }

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    fun isInFollowUpWindow(): Boolean = System.currentTimeMillis() < conversationKeepAliveUntilMs

    fun extendFollowUpWindow(durationMs: Long = FOLLOW_UP_WINDOW_MS) {
        conversationKeepAliveUntilMs = System.currentTimeMillis() + durationMs
    }

    fun start(wakePhrase: String = "jarvis") {
        wakeWord = wakePhrase.trim().ifEmpty { "jarvis" }.lowercase(Locale.US)
        if (!isAvailable()) {
            onLog("Native wake-word unavailable: SpeechRecognizer service missing.")
            return
        }
        enabled = true
        paused = false
        onLog("Hands-free wake-word active (phrase: \"Hey $wakeWord\", follow-up window: 20s)")
        mainHandler.post { beginCycle() }
    }

    fun pause() {
        paused = true
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.post { destroyRecognizer() }
    }

    fun resume() {
        if (!enabled) return
        paused = false
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, 450L)
    }

    fun stop() {
        enabled = false
        paused = false
        conversationKeepAliveUntilMs = 0L
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.post { destroyRecognizer() }
        onRmsLevel(0f)
        onPartialText("")
    }

    private fun beginCycle() {
        if (!enabled || paused) return
        destroyRecognizer()

        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull() ?: return
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) {
                if (isInFollowUpWindow()) {
                    onRmsLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
                }
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                onRmsLevel(0f)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                    .trim()
                if (text.isNotEmpty() && (isInFollowUpWindow() || WakeWordFilter.containsWakeWord(text, wakeWord))) {
                    onPartialText(text)
                }
            }

            override fun onResults(results: Bundle?) {
                onRmsLevel(0f)
                onPartialText("")
                val transcript = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                    .trim()

                if (transcript.isNotEmpty()) {
                    handleTranscript(transcript)
                } else {
                    scheduleNextCycle(350L)
                }
            }

            override fun onError(error: Int) {
                onRmsLevel(0f)
                onPartialText("")
                val delayMs = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 300L
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1_100L
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        onLog("Wake-word paused: microphone permission missing.")
                        enabled = false
                        return
                    }
                    else -> 900L
                }
                scheduleNextCycle(delayMs)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.ENGLISH.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { sr.startListening(intent) }.onFailure {
            scheduleNextCycle(1_200L)
        }
    }

    private fun handleTranscript(transcript: String) {
        val hasWake = WakeWordFilter.containsWakeWord(transcript, wakeWord)
        if (hasWake) {
            val cleaned = WakeWordFilter.cleanWakePhrase(transcript)
            extendFollowUpWindow()
            if (cleaned.isNotBlank()) {
                onWakeDetected(cleaned)
            } else {
                onWakeDetected(null)
            }
            return
        }

        if (isInFollowUpWindow()) {
            extendFollowUpWindow()
            onFollowUpCommand(transcript)
            return
        }

        scheduleNextCycle(250L)
    }

    private fun scheduleNextCycle(delayMs: Long) {
        if (!enabled || paused) return
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun destroyRecognizer() {
        runCatching {
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    companion object {
        const val FOLLOW_UP_WINDOW_MS = 20_000L

        // Exact 10 wake acknowledgements from suyogpawate-lab/jarvis `voice/wake_responses.py`
        val WAKE_PHRASES = listOf(
            "Yes, sir. I'm listening.",
            "At your service, sir.",
            "Go ahead. I'm ready.",
            "I'm here. What's the task?",
            "Ready when you are, sir.",
            "Online and listening.",
            "Of course, sir. Go ahead.",
            "Standing by for your instructions.",
            "Yes? How can I help?",
            "I'm listening. Proceed."
        )

        fun randomWakeAck(): String = WAKE_PHRASES.random()
    }
}
