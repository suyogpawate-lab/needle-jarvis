package com.example.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class ShellResult(
    val command: String,
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean
)

/**
 * Executes commands with Android's own /system/bin/sh inside JARVIS's app sandbox.
 *
 * This is deliberately independent of Termux. It is a command runner foundation,
 * not yet a full PTY terminal: interactive readline/job-control support requires
 * the separately packaged native PTY layer.
 */
class StandaloneShell(private val runtime: StandaloneRuntime) {
    suspend fun execute(
        command: String,
        workingDirectory: File = runtime.terminal,
        timeoutSeconds: Long = 30
    ): ShellResult = withContext(Dispatchers.IO) {
        require(command.isNotBlank()) { "Command must not be blank" }
        require(timeoutSeconds in 1..600) { "Timeout must be between 1 and 600 seconds" }
        val cwd = workingDirectory.canonicalFile
        require(cwd.path == runtime.root.canonicalPath ||
            cwd.path.startsWith(runtime.root.canonicalPath + File.separator)) {
            "Working directory must remain inside JARVIS storage"
        }
        if (!cwd.exists()) check(cwd.mkdirs()) { "Cannot create working directory: $cwd" }

        val process = ProcessBuilder("/system/bin/sh", "-c", command)
            .directory(cwd)
            .redirectErrorStream(true)
            .apply {
                environment()["HOME"] = runtime.root.absolutePath
                environment()["JARVIS_HOME"] = runtime.root.absolutePath
                environment()["TMPDIR"] = File(runtime.root, "tmp").apply { mkdirs() }.absolutePath
            }
            .start()

        val output = StringBuilder()
        val reader = thread(name = "jarvis-shell-output", isDaemon = true) {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line -> synchronized(output) { output.append(line).append('\n') } }
            }
        }
        val completed = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!completed) {
            process.destroy()
            if (!process.waitFor(500, TimeUnit.MILLISECONDS)) process.destroyForcibly()
        }
        reader.join(1500)
        ShellResult(
            command = command,
            exitCode = if (completed) process.exitValue() else 124,
            output = synchronized(output) { output.toString() },
            timedOut = !completed
        )
    }
}
