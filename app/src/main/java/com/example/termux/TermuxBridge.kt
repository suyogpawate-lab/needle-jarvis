package com.example.termux

import android.content.Context
import com.example.model.TtsProvider
import com.example.runtime.StandaloneRuntime
import com.example.runtime.StandaloneShell
import java.util.concurrent.atomic.AtomicInteger

/**
 * Compatibility facade for existing ViewModel call sites.
 * It never launches Termux or sends RUN_COMMAND intents. Shell commands run
 * through Android /system/bin/sh inside JARVIS app-private storage.
 * Python/JARVIS-core operations report unavailable until that runtime is packaged.
 */
class TermuxBridge(private val context: Context) {
    private val runtime = StandaloneRuntime(context)
    private val shell = StandaloneShell(runtime)
    private val requestCounter = AtomicInteger(1000)

    fun isTermuxInstalled(): Boolean = false
    fun isTermuxApiInstalled(): Boolean = false

    fun openTermuxApp(): Result<Unit> =
        Result.failure(UnsupportedOperationException("Termux is optional. JARVIS runs inside its own app runtime."))

    suspend fun runBash(
        script: String,
        workdir: String,
        label: String,
        background: Boolean = true,
        awaitResult: Boolean = true,
        timeoutMs: Long = 20_000L
    ): Result<TermuxCommandResult?> {
        if (!awaitResult) return Result.failure(
            UnsupportedOperationException("Detached interactive sessions require the native PTY terminal. Use the JARVIS Terminal tab.")
        )
        return runCatching {
            val result = shell.execute(
                command = if (workdir.isNotBlank()) script.replace(workdir, runtime.root.absolutePath) else script,
                workingDirectory = runtime.root,
                timeoutSeconds = (timeoutMs / 1000L).coerceIn(1L, 600L)
            )
            TermuxCommandResult(
                requestId = requestCounter.incrementAndGet(),
                label = label,
                stdout = result.output,
                stderr = "",
                exitCode = result.exitCode,
                internalErrorCode = 0,
                internalErrorMessage = if (result.timedOut) "Command timed out" else null
            )
        }
    }

    suspend fun startJarvisStack(jarvisDir: String, webPort: Int, bridgePort: Int): Result<TermuxCommandResult?> =
        unsupported("The Python JARVIS service stack is not yet packaged in this APK. Native Android chat, voice, memory and automation remain available.")

    suspend fun launchInteractiveJarvisUi(jarvisDir: String): Result<TermuxCommandResult?> =
        unsupported("Use the in-app Terminal tab. External Termux sessions are not part of standalone mode.")

    suspend fun dispatchViaJarvisBridge(jarvisDir: String, command: String): Result<TermuxCommandResult?> =
        unsupported("The Python command bridge is not packaged. The request can be handled by the native AI provider instead.")

    suspend fun runCodingAgent(jarvisDir: String, commandTemplate: String, prompt: String): Result<TermuxCommandResult?> =
        unsupported("External CLI coding agents are not bundled in this Android runtime.")

    suspend fun transcribeWithWhistleNeedle(jarvisDir: String, wavBytes: ByteArray): Result<TermuxCommandResult?> =
        unsupported("Whistle/Needle CLI inference is not wired into the Android app. Use the native Android STT path.")

    suspend fun transcribeWithVosk(jarvisDir: String, wavBytes: ByteArray): Result<TermuxCommandResult?> =
        unsupported("The Vosk Python runtime is not packaged. Use the native Android STT path.")

    suspend fun toggleTermuxVoiceListener(jarvisDir: String, enable: Boolean): Result<TermuxCommandResult?> =
        success("Native Android wake-word service is managed by JARVIS.")

    suspend fun speakViaJarvisTts(jarvisDir: String, provider: TtsProvider, text: String): Result<TermuxCommandResult?> =
        unsupported("Use the app's native neural TTS controller; no Termux audio process is used.")

    suspend fun interruptJarvisTts(jarvisDir: String): Result<TermuxCommandResult?> =
        success("TTS interruption is handled by the native Android audio engine.")

    suspend fun syncTtsProviderEnv(jarvisDir: String, provider: TtsProvider): Result<TermuxCommandResult?> =
        success("TTS provider selection is stored in Android app settings.")

    suspend fun pullTermuxLogTail(jarvisDir: String, lines: Int = 25): Result<TermuxCommandResult?> =
        runBash(
            script = "for f in logs/ui.log logs/http_bridge.log logs/whatsapp_bridge.log logs/install.log data/services.log voice/runtime/listener.log; do if [ -f \"\$f\" ]; then echo \"===== \$f =====\"; tail -n ${lines.coerceIn(1, 500)} \"\$f\"; fi; done",
            workdir = runtime.root.absolutePath,
            label = "JARVIS app logs",
            timeoutMs = 10_000L
        )

    private fun success(message: String): Result<TermuxCommandResult?> = Result.success(
        TermuxCommandResult(
            requestId = requestCounter.incrementAndGet(),
            label = "JARVIS",
            stdout = message,
            stderr = "",
            exitCode = 0,
            internalErrorCode = 0,
            internalErrorMessage = null
        )
    )

    private fun unsupported(message: String): Result<TermuxCommandResult?> =
        Result.failure(UnsupportedOperationException(message))

    companion object {
        fun shellQuote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"
    }
}
