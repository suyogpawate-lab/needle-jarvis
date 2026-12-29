package com.example.runtime

import android.content.Context
import java.io.File

/**
 * Owns JARVIS state inside the Android application's private sandbox.
 *
 * Nothing in this class resolves or invokes Termux paths or packages. The directory
 * survives app upgrades and is removed only when Android clears/uninstalls the app.
 */
class StandaloneRuntime(context: Context) {
    val root: File = File(context.filesDir, "jarvis").apply { mkdirs() }
    val core = directory("core")
    val voice = directory("voice")
    val stt = File(voice, "stt").apply { mkdirs() }
    val tts = File(voice, "tts").apply { mkdirs() }
    val wakeword = File(voice, "wakeword").apply { mkdirs() }
    val vad = File(voice, "vad").apply { mkdirs() }
    val vision = directory("vision")
    val models = directory("models")
    val memory = directory("memory")
    val integrations = directory("integrations")
    val terminal = directory("terminal")
    val data = directory("data")
    val logs = directory("logs")
    val config = directory("config")

    private fun directory(name: String): File =
        File(root, name).apply { mkdirs() }

    /** Returns a stable, app-private path for an asset or model payload. */
    fun resolve(relativePath: String): File {
        require(relativePath.isNotBlank()) { "Path must not be blank" }
        val target = File(root, relativePath).canonicalFile
        require(target.path.startsWith(root.canonicalPath + File.separator)) {
            "Path escapes the JARVIS data directory"
        }
        return target
    }

    fun hasAsset(relativePath: String): Boolean =
        runCatching { resolve(relativePath).isFile }.getOrDefault(false)
}
