package com.example.voice

import org.json.JSONObject

/**
 * Exact Kotlin port of suyogpawate-lab/jarvis `voice/wakeword.py` and
 * `voice/listener.py` (`_clean_wake_phrase` & Needle JSON output parser).
 */
object WakeWordFilter {
    private val LEADING_WAKE_REGEX = Regex(
        """^\s*(?:hey\s+)?jarvis[\s,.:;!?-]*""",
        RegexOption.IGNORE_CASE
    )

    fun containsWakeWord(text: String, wakeWord: String = "jarvis"): Boolean {
        if (text.isBlank()) return false
        val normalized = text.lowercase()
            .replace(',', ' ')
            .replace('.', ' ')
            .replace('!', ' ')
            .replace('?', ' ')
            .trim()
        return normalized.split(Regex("\\s+")).contains(wakeWord.lowercase())
    }

    fun cleanWakePhrase(text: String): String {
        val cleaned = LEADING_WAKE_REGEX.replace(text.trim(), "").trim()
        return cleaned
    }

    /**
     * Parses output from `./android-arm64/needle --model whistle.cact --audio <wav> --audio-language en`,
     * handling clean JSON or runtime log lines surrounding a JSON line (exact logic from voice/listener.py).
     */
    fun parseNeedleOutput(stdout: String): String {
        val trimmed = stdout.trim()
        if (trimmed.isEmpty()) return ""

        extractTextFromJson(trimmed)?.let { return it }

        for (line in trimmed.lines().asReversed()) {
            val candidate = line.trim()
            if (candidate.startsWith("{") && candidate.endsWith("}")) {
                extractTextFromJson(candidate)?.let { return it }
            }
        }

        // Fallback to last non-diagnostic plain line if runner emitted raw transcript text
        return trimmed.lines()
            .map { it.trim() }
            .lastOrNull { line ->
                line.isNotEmpty() &&
                    !line.startsWith("[") &&
                    !line.startsWith("INFO", ignoreCase = true) &&
                    !line.startsWith("WARN", ignoreCase = true)
            }
            .orEmpty()
    }

    private fun extractTextFromJson(raw: String): String? {
        return runCatching {
            val obj = JSONObject(raw)
            val text = obj.optString("text", "")
                .ifBlank { obj.optString("transcript", "") }
                .ifBlank { obj.optString("result", "") }
            text.trim().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }
}
