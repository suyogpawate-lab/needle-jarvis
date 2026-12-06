package com.example.assistant

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.JarvisProviderClient
import com.example.automation.AndroidAutomationExecutor
import com.example.automation.AutomationOutcome
import com.example.data.JarvisSettingsRepository
import com.example.data.ProviderSecretStore
import com.example.integrations.AppConnectorsEngine
import com.example.model.ChatMessage
import com.example.model.JarvisAiProvider
import com.example.model.JarvisPresenceState
import com.example.model.JarvisSettings
import com.example.rag.LocalRagKnowledgeHub
import com.example.voice.JarvisTtsController
import com.example.voice.TtsModelManager
import com.example.voice.VoiceSessionMode
import com.example.voice.WakeWordEngine
import com.example.voice.WakeWordFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GlobalAssistantUiState(
    val settings: JarvisSettings = JarvisSettings(),
    val presenceState: JarvisPresenceState = JarvisPresenceState.STANDBY,
    val voiceSessionMode: VoiceSessionMode = VoiceSessionMode.OFF,
    val conversationSecondsRemaining: Int = 0,
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false,
    val isBusy: Boolean = false,
    val audioLevel: Float = 0f,
    val partialTranscript: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val screenContext: ScreenAssistContext? = null,
    val includeScreenContext: Boolean = true,
    val statusNotice: String? = null
) {
    val inVoiceConversation: Boolean
        get() = voiceSessionMode == VoiceSessionMode.CONVO_USER_SPEAKING ||
            voiceSessionMode == VoiceSessionMode.CONVO_TIMEOUT_WINDOW ||
            voiceSessionMode == VoiceSessionMode.CONVO_ASSISTANT_BUSY ||
            conversationSecondsRemaining > 0
}

/**
 * Self-contained controller for the global translucent JARVIS assistant sheet.
 * Works reliably even when cold-launched from long-press power/home over any other app,
 * sharing encrypted keys, user settings, Local RAG, App Connectors, and the 15s conversation loop.
 */
class JarvisAssistantViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = JarvisSettingsRepository(application)
    private val secretStore = ProviderSecretStore(application)
    private val providerClient = JarvisProviderClient()
    private val automationExecutor = AndroidAutomationExecutor(application)
    private val ragHub = LocalRagKnowledgeHub(application)
    private val connectorsEngine = AppConnectorsEngine(secretStore)
    private val ttsModelManager = TtsModelManager(application)

    private val _uiState = MutableStateFlow(GlobalAssistantUiState())
    val uiState: StateFlow<GlobalAssistantUiState> = _uiState.asStateFlow()

    @Volatile
    private var openConvoAfterTts = false

    private val ttsController = JarvisTtsController(application, ttsModelManager) { speaking, _ ->
        if (speaking) {
            voiceEngine.enterAssistantBusy()
            _uiState.update {
                it.copy(
                    isSpeaking = true,
                    isListening = false,
                    presenceState = JarvisPresenceState.SPEAKING
                )
            }
        } else {
            val shouldReopenConvo = openConvoAfterTts
            openConvoAfterTts = false
            _uiState.update { state ->
                state.copy(
                    isSpeaking = false,
                    presenceState = when {
                        shouldReopenConvo -> JarvisPresenceState.LISTENING
                        state.isBusy -> JarvisPresenceState.THINKING
                        else -> JarvisPresenceState.STANDBY
                    }
                )
            }
            if (shouldReopenConvo && hasMicPermission()) {
                startConversationWindow()
            }
        }
    }

    private val voiceEngine = WakeWordEngine(
        context = application,
        onWakeDetected = { inlineCmd ->
            if (!inlineCmd.isNullOrBlank()) {
                sendCommand(inlineCmd, fromVoice = true)
            } else {
                startConversationWindow()
            }
        },
        onFollowUpCommand = { command ->
            _uiState.update { it.copy(isListening = false, audioLevel = 0f, partialTranscript = "") }
            sendCommand(command, fromVoice = true)
        },
        onSessionStateChanged = { mode, seconds ->
            _uiState.update { state ->
                val activeListen = (mode == VoiceSessionMode.CONVO_USER_SPEAKING ||
                    mode == VoiceSessionMode.CONVO_TIMEOUT_WINDOW) &&
                    !state.isSpeaking && !state.isBusy
                state.copy(
                    voiceSessionMode = mode,
                    conversationSecondsRemaining = if (mode == VoiceSessionMode.CONVO_TIMEOUT_WINDOW) seconds else 0,
                    isListening = activeListen,
                    presenceState = when {
                        state.isSpeaking -> JarvisPresenceState.SPEAKING
                        state.isBusy -> JarvisPresenceState.THINKING
                        activeListen -> JarvisPresenceState.LISTENING
                        else -> JarvisPresenceState.STANDBY
                    }
                )
            }
        },
        onConversationEnded = { byVoiceExit ->
            _uiState.update { state ->
                state.copy(
                    voiceSessionMode = VoiceSessionMode.OFF,
                    conversationSecondsRemaining = 0,
                    isListening = false,
                    audioLevel = 0f,
                    partialTranscript = "",
                    presenceState = if (state.isBusy) JarvisPresenceState.THINKING else JarvisPresenceState.STANDBY
                )
            }
            if (byVoiceExit && _uiState.value.settings.autoSpeakReplies) {
                openConvoAfterTts = false
                speakText("Standing by, sir.")
            }
        },
        onRmsLevel = { lvl -> _uiState.update { it.copy(audioLevel = lvl) } },
        onPartialText = { partial -> _uiState.update { it.copy(partialTranscript = partial) } },
        onLog = { }
    )

    init {
        viewModelScope.launch {
            settingsRepo.settingsFlow.collect { loaded ->
                ttsController.setPreferredNativeVoice(loaded.nativeVoiceName)
                _uiState.update { it.copy(settings = loaded) }
            }
        }
        viewModelScope.launch {
            GlobalAssistantBus.screenContext.collect { ctx ->
                _uiState.update { it.copy(screenContext = ctx) }
            }
        }
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(getApplication(), Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun startConversationWindow() {
        if (!hasMicPermission()) {
            _uiState.update {
                it.copy(statusNotice = "Tap the mic button to grant Microphone permission for voice assistant.")
            }
            return
        }
        if (!voiceEngine.isAvailable()) {
            _uiState.update {
                it.copy(statusNotice = "Android speech service unavailable — type your command below.")
            }
            return
        }
        ttsController.interrupt { }
        _uiState.update {
            it.copy(
                statusNotice = null,
                isListening = true,
                voiceSessionMode = VoiceSessionMode.CONVO_TIMEOUT_WINDOW,
                conversationSecondsRemaining = (WakeWordEngine.CONVERSATION_TIMEOUT_MS / 1000L).toInt(),
                presenceState = JarvisPresenceState.LISTENING
            )
        }
        voiceEngine.startPostTurnTimeoutWindow(WakeWordEngine.CONVERSATION_TIMEOUT_MS)
    }

    fun toggleVoice() {
        val state = _uiState.value
        when {
            state.isSpeaking -> {
                openConvoAfterTts = true
                ttsController.interrupt { }
            }
            state.isListening || state.inVoiceConversation -> {
                stopVoiceSession()
            }
            else -> {
                startConversationWindow()
            }
        }
    }

    fun interruptSpeech() {
        openConvoAfterTts = false
        ttsController.interrupt { }
    }

    fun stopVoiceSession() {
        openConvoAfterTts = false
        voiceEngine.stopAll()
        _uiState.update {
            it.copy(
                isListening = false,
                voiceSessionMode = VoiceSessionMode.OFF,
                conversationSecondsRemaining = 0,
                audioLevel = 0f,
                partialTranscript = "",
                presenceState = if (it.isBusy) JarvisPresenceState.THINKING else JarvisPresenceState.STANDBY
            )
        }
    }

    fun toggleIncludeScreenContext() {
        _uiState.update { it.copy(includeScreenContext = !it.includeScreenContext) }
    }

    fun sendCommand(rawInput: String, fromVoice: Boolean = false) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return

        val settings = _uiState.value.settings
        val processed = if (fromVoice && settings.stripWakeWord) {
            WakeWordFilter.cleanWakePhrase(trimmed, settings.wakeWordPhrase).ifEmpty { trimmed }
        } else {
            trimmed
        }

        voiceEngine.enterAssistantBusy()

        val userMsg = ChatMessage(
            id = "ga_u_${System.currentTimeMillis()}",
            role = "user",
            text = processed,
            timestampMs = System.currentTimeMillis(),
            transport = if (fromVoice) "assistant:voice" else "assistant:text"
        )
        _uiState.update {
            it.copy(
                messages = (it.messages + userMsg).takeLast(12),
                isBusy = true,
                isListening = false,
                partialTranscript = "",
                statusNotice = null,
                presenceState = JarvisPresenceState.THINKING
            )
        }

        viewModelScope.launch {
            val startMs = System.currentTimeMillis()
            val activeSettings = settingsRepo.settingsFlow.first()

            // 1. Native Android device actions & intents (open app, flashlight, volume, timer, alarm, call, etc.)
            when (val auto = automationExecutor.tryHandle(processed)) {
                is AutomationOutcome.Handled -> {
                    completeTurn(auto.reply, "android:${auto.category}", startMs, fromVoice, activeSettings)
                    return@launch
                }

                is AutomationOutcome.ScheduleRequest -> {
                    completeTurn(auto.reply, "android:scheduler", startMs, fromVoice, activeSettings)
                    return@launch
                }

                AutomationOutcome.NotMatched -> Unit
            }

            // 2. Host-pinned App Connectors (Gmail, GitHub, Reddit, YouTube, Meta, LinkedIn)
            val connectorRes = connectorsEngine.tryExecuteNaturalCommand(processed)
            if (connectorRes != null) {
                val reply = connectorRes.fold(
                    onSuccess = { it.summary },
                    onFailure = { it.message ?: "App connector request failed." }
                )
                completeTurn(reply, "connector", startMs, fromVoice, activeSettings)
                return@launch
            }

            // 3. Configured AI Provider + Local RAG + Optional Active Screen Context
            val keys = secretStore.currentKeys()
            val canTry = when (activeSettings.aiProvider) {
                JarvisAiProvider.GROQ -> keys.groqKeyCount > 0
                JarvisAiProvider.CUSTOM -> activeSettings.customBaseUrl.isNotBlank() && activeSettings.customModel.isNotBlank()
                JarvisAiProvider.LOCAL, JarvisAiProvider.OMNIROUTE -> true
            }

            if (!canTry) {
                val msg = "Add your AI provider key in JARVIS → Engine to answer open-ended questions. Device intents like timers, apps, and flashlight already work."
                completeTurn(msg, "setup", startMs, fromVoice, activeSettings)
                return@launch
            }

            val streamId = "ga_a_${System.currentTimeMillis()}"
            val placeholder = ChatMessage(
                id = streamId,
                role = "assistant",
                text = "Thinking…",
                timestampMs = System.currentTimeMillis(),
                transport = activeSettings.aiProvider.envKey
            )
            _uiState.update { it.copy(messages = (it.messages + placeholder).takeLast(12)) }

            val ragContext = ragHub.buildRagPromptContext(processed, maxHits = 3)
            val screenPreamble = if (_uiState.value.includeScreenContext) {
                _uiState.value.screenContext?.buildPromptPreamble().orEmpty()
            } else {
                ""
            }

            val effectivePrompt = buildString {
                if (screenPreamble.isNotBlank()) {
                    append(screenPreamble)
                    append("\n\n")
                }
                if (ragContext.isNotBlank()) {
                    append(ragContext)
                    append("\n\n")
                }
                append("User request (global Android assistant — be concise and directly helpful):\n")
                append(processed)
            }

            val recent = _uiState.value.messages.dropLast(1)
            val memories = settingsRepo.memoriesFlow.first()

            val res = providerClient.streamChat(
                settings = activeSettings,
                apiKeys = keys,
                prompt = effectivePrompt,
                recentMessages = recent,
                memories = memories,
                onPartialText = { partial ->
                    _uiState.update { cur ->
                        cur.copy(
                            messages = cur.messages.map { m ->
                                if (m.id == streamId) m.copy(text = partial) else m
                            }
                        )
                    }
                }
            )

            val latency = System.currentTimeMillis() - startMs
            res.onSuccess { chatRes ->
                _uiState.update { cur ->
                    cur.copy(
                        isBusy = false,
                        presenceState = JarvisPresenceState.STANDBY,
                        messages = cur.messages.map { m ->
                            if (m.id == streamId) {
                                m.copy(
                                    text = chatRes.text,
                                    transport = "${chatRes.providerLabel}/${chatRes.modelUsed}",
                                    latencyMs = latency
                                )
                            } else {
                                m
                            }
                        }
                    )
                }
                finishReplySpeech(chatRes.text, fromVoice, activeSettings)
            }.onFailure { err ->
                val msg = err.message ?: "Could not reach AI provider."
                _uiState.update { cur ->
                    cur.copy(
                        isBusy = false,
                        presenceState = JarvisPresenceState.ALERT,
                        statusNotice = msg,
                        messages = cur.messages.map { m ->
                            if (m.id == streamId) m.copy(role = "system", text = msg, transport = "error") else m
                        }
                    )
                }
            }
        }
    }

    private fun completeTurn(
        reply: String,
        transport: String,
        startMs: Long,
        fromVoice: Boolean,
        settings: JarvisSettings
    ) {
        val latency = System.currentTimeMillis() - startMs
        val msg = ChatMessage(
            id = "ga_a_${System.currentTimeMillis()}",
            role = "assistant",
            text = reply,
            timestampMs = System.currentTimeMillis(),
            transport = transport,
            latencyMs = latency
        )
        _uiState.update {
            it.copy(
                isBusy = false,
                presenceState = JarvisPresenceState.STANDBY,
                messages = (it.messages + msg).takeLast(12)
            )
        }
        finishReplySpeech(reply, fromVoice, settings)
    }

    private fun finishReplySpeech(reply: String, fromVoice: Boolean, settings: JarvisSettings) {
        if (settings.autoSpeakReplies && reply.isNotBlank()) {
            openConvoAfterTts = fromVoice
            speakText(reply)
        } else if (fromVoice && hasMicPermission()) {
            startConversationWindow()
        }
    }

    private fun speakText(text: String) {
        val settings = _uiState.value.settings
        viewModelScope.launch {
            ttsController.speak(text = text, settings = settings) { _, _ -> }
        }
    }

    override fun onCleared() {
        super.onCleared()
        voiceEngine.stopAll()
        ttsController.release()
    }
}
