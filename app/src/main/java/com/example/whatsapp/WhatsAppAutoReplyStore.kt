package com.example.whatsapp

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Exact 5 message style profiles from `suyogpawate-lab/jarvis/messaging/style_profile.py`.
 */
enum class WhatsAppMessageStyle(
    val key: String,
    val displayName: String,
    val promptRule: String
) {
    MIRROR(
        key = "mirror",
        displayName = "Mirror",
        promptRule = "Naturally mirror the account owner's usual wording and energy without copying every typo."
    ),
    CASUAL(
        key = "casual",
        displayName = "Casual",
        promptRule = "Use relaxed, natural, concise everyday language."
    ),
    GENZ(
        key = "genz",
        displayName = "Gen Z",
        promptRule = "Use contemporary Gen Z casual wording only when it fits the recipient and situation; do not force slang into every sentence."
    ),
    FRIENDLY(
        key = "friendly",
        displayName = "Friendly",
        promptRule = "Use warm, approachable, clear wording without excessive slang."
    ),
    FORMAL(
        key = "formal",
        displayName = "Formal",
        promptRule = "Use professional, respectful, grammatically clear language and avoid slang or emojis unless explicitly requested."
    );

    companion object {
        fun fromKey(raw: String?): WhatsAppMessageStyle =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: MIRROR
    }
}

data class WhatsAppAutoReplyConfig(
    val enabled: Boolean = false,
    val dmAutoReplyEnabled: Boolean = true,
    val selectedGroupsEnabled: Boolean = false,
    val confirmGroupBeforeSend: Boolean = false,
    val selectedGroups: List<String> = emptyList(),
    val ownerName: String = "JARVIS",
    val messageStyle: WhatsAppMessageStyle = WhatsAppMessageStyle.MIRROR,
    val languagePreference: String = "match",
    val styleExamples: String = "",
    val hourlyReplyCap: Int = 20,
    val useLocalRag: Boolean = true
) {
    fun isGroupAllowed(groupTitle: String): Boolean {
        val needle = groupTitle.trim().lowercase(Locale.US)
        if (needle.isEmpty()) return false
        return selectedGroups.any { allowed ->
            val clean = allowed.trim().lowercase(Locale.US)
            clean.isNotEmpty() && (clean == needle || needle.contains(clean))
        }
    }

    fun buildStyleInstructions(): String {
        val langRule = if (languagePreference.lowercase(Locale.US) in setOf("match", "auto", "same", "")) {
            "Use the language the other person and owner use in the conversation."
        } else {
            "Prefer this language: $languagePreference. If the conversation clearly uses another language, follow that context."
        }
        val examplesClean = styleExamples.replace(Regex("""[\r\n]+"""), " ").trim().take(400)
        val examplesRule = if (examplesClean.isNotEmpty()) {
            "Owner-provided style examples (style reference only; do not copy blindly): $examplesClean "
        } else {
            ""
        }
        return "MESSAGE STYLE PROFILE: ${messageStyle.promptRule} $langRule $examplesRule" +
            "CONTEXTUAL FORMALITY OVERRIDE: If the recipient or context indicates a teacher, employer, official, " +
            "apology, complaint, application, or serious/professional matter, switch to formal respectful language " +
            "even when the saved default is casual or Gen Z. Keep meaning and facts unchanged; never invent commitments."
    }
}

data class PendingWhatsAppReply(
    val id: String,
    val chatTitle: String,
    val senderName: String,
    val isGroup: Boolean,
    val incomingText: String,
    val draftReply: String,
    val reason: String,
    val timestampMs: Long,
    val replyAction: Notification.Action? = null
)

data class WhatsAppActivityEntry(
    val id: Long,
    val timestampMs: Long,
    val chatTitle: String,
    val senderName: String,
    val isGroup: Boolean,
    val incomingText: String,
    val replyText: String,
    val status: String
)

/**
 * Shared process-wide store & bus synchronizing [JarvisWhatsAppListenerService] and the JARVIS UI.
 */
object WhatsAppAutoReplyBus {

    private const val PREFS_NAME = "jarvis_whatsapp_autoreply_prefs"
    private const val KEY_CONFIG_JSON = "config_json"
    private val activityIdSeq = AtomicLong(1L)

    @Volatile
    private var loadedFromDisk = false

    private val _config = MutableStateFlow(WhatsAppAutoReplyConfig())
    val configFlow: StateFlow<WhatsAppAutoReplyConfig> = _config.asStateFlow()

    private val _isListenerConnected = MutableStateFlow(false)
    val isListenerConnected: StateFlow<Boolean> = _isListenerConnected.asStateFlow()

    private val _discoveredGroups = MutableStateFlow<List<String>>(emptyList())
    val discoveredGroups: StateFlow<List<String>> = _discoveredGroups.asStateFlow()

    private val _pendingReplies = MutableStateFlow<List<PendingWhatsAppReply>>(emptyList())
    val pendingReplies: StateFlow<List<PendingWhatsAppReply>> = _pendingReplies.asStateFlow()

    private val _activityLog = MutableStateFlow<List<WhatsAppActivityEntry>>(emptyList())
    val activityLog: StateFlow<List<WhatsAppActivityEntry>> = _activityLog.asStateFlow()

    fun ensureLoaded(context: Context): WhatsAppAutoReplyConfig {
        if (loadedFromDisk) return _config.value
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_CONFIG_JSON, null)
        if (!raw.isNullOrBlank()) {
            runCatching {
                val obj = JSONObject(raw)
                val groupsArr = obj.optJSONArray("selectedGroups") ?: JSONArray()
                val groups = (0 until groupsArr.length())
                    .map { groupsArr.optString(it).trim() }
                    .filter { it.isNotEmpty() }
                _config.value = WhatsAppAutoReplyConfig(
                    enabled = obj.optBoolean("enabled", false),
                    dmAutoReplyEnabled = obj.optBoolean("dmAutoReplyEnabled", true),
                    selectedGroupsEnabled = obj.optBoolean("selectedGroupsEnabled", false),
                    confirmGroupBeforeSend = obj.optBoolean("confirmGroupBeforeSend", false),
                    selectedGroups = groups,
                    ownerName = obj.optString("ownerName", "JARVIS").ifBlank { "JARVIS" },
                    messageStyle = WhatsAppMessageStyle.fromKey(obj.optString("messageStyle", "mirror")),
                    languagePreference = obj.optString("languagePreference", "match").ifBlank { "match" },
                    styleExamples = obj.optString("styleExamples", ""),
                    hourlyReplyCap = obj.optInt("hourlyReplyCap", 20).coerceIn(1, 100),
                    useLocalRag = obj.optBoolean("useLocalRag", true)
                )
            }
        }
        loadedFromDisk = true
        return _config.value
    }

    fun updateConfig(context: Context, transform: (WhatsAppAutoReplyConfig) -> WhatsAppAutoReplyConfig) {
        ensureLoaded(context)
        val updated = transform(_config.value)
        _config.value = updated
        persistConfig(context, updated)
    }

    private fun persistConfig(context: Context, cfg: WhatsAppAutoReplyConfig) {
        val groupsArr = JSONArray()
        cfg.selectedGroups.forEach { groupsArr.put(it) }
        val obj = JSONObject()
            .put("enabled", cfg.enabled)
            .put("dmAutoReplyEnabled", cfg.dmAutoReplyEnabled)
            .put("selectedGroupsEnabled", cfg.selectedGroupsEnabled)
            .put("confirmGroupBeforeSend", cfg.confirmGroupBeforeSend)
            .put("selectedGroups", groupsArr)
            .put("ownerName", cfg.ownerName)
            .put("messageStyle", cfg.messageStyle.key)
            .put("languagePreference", cfg.languagePreference)
            .put("styleExamples", cfg.styleExamples)
            .put("hourlyReplyCap", cfg.hourlyReplyCap)
            .put("useLocalRag", cfg.useLocalRag)

        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CONFIG_JSON, obj.toString())
            .apply()
    }

    fun setListenerConnected(connected: Boolean) {
        _isListenerConnected.value = connected
    }

    fun recordDiscoveredGroup(groupName: String) {
        val clean = groupName.trim()
        if (clean.isEmpty()) return
        _discoveredGroups.update { cur ->
            if (cur.any { it.equals(clean, ignoreCase = true) }) cur else (listOf(clean) + cur).take(25)
        }
    }

    fun enqueuePendingReply(pending: PendingWhatsAppReply) {
        _pendingReplies.update { cur -> (listOf(pending) + cur.filterNot { it.id == pending.id }).take(20) }
    }

    fun approvePendingReply(context: Context, pendingId: String): Result<String> {
        val item = _pendingReplies.value.firstOrNull { it.id == pendingId }
            ?: return Result.failure(IllegalStateException("Pending reply was already resolved."))
        val action = item.replyAction
            ?: return Result.failure(IllegalStateException("WhatsApp notification reply handle expired. Reply directly in WhatsApp."))
        val sent = sendDirectReply(context, action, item.draftReply)
        return if (sent) {
            _pendingReplies.update { cur -> cur.filterNot { it.id == pendingId } }
            appendActivity(
                chatTitle = item.chatTitle,
                senderName = item.senderName,
                isGroup = item.isGroup,
                incomingText = item.incomingText,
                replyText = item.draftReply,
                status = if (item.isGroup) "REPLIED_GROUP" else "REPLIED_DM"
            )
            Result.success("Sent approved reply to ${item.chatTitle}.")
        } else {
            Result.failure(IllegalStateException("Failed to dispatch WhatsApp RemoteInput reply."))
        }
    }

    fun dismissPendingReply(pendingId: String) {
        val item = _pendingReplies.value.firstOrNull { it.id == pendingId }
        _pendingReplies.update { cur -> cur.filterNot { it.id == pendingId } }
        if (item != null) {
            appendActivity(
                chatTitle = item.chatTitle,
                senderName = item.senderName,
                isGroup = item.isGroup,
                incomingText = item.incomingText,
                replyText = "(Skipped by owner)",
                status = "SKIPPED_OWNER"
            )
        }
    }

    fun appendActivity(
        chatTitle: String,
        senderName: String,
        isGroup: Boolean,
        incomingText: String,
        replyText: String,
        status: String
    ) {
        val entry = WhatsAppActivityEntry(
            id = activityIdSeq.incrementAndGet(),
            timestampMs = System.currentTimeMillis(),
            chatTitle = chatTitle,
            senderName = senderName,
            isGroup = isGroup,
            incomingText = incomingText,
            replyText = replyText,
            status = status
        )
        _activityLog.update { cur -> (listOf(entry) + cur).take(60) }
    }

    fun clearActivity() {
        _activityLog.value = emptyList()
    }

    fun isNotificationAccessGranted(context: Context): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        val expected = ComponentName(context, JarvisWhatsAppListenerService::class.java).flattenToString()
        val shortName = ComponentName(context, JarvisWhatsAppListenerService::class.java).flattenToShortString()
        return flat.contains(expected) || flat.contains(shortName)
    }

    fun buildNotificationListenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Dispatches a reply directly into WhatsApp via Android's official RemoteInput notification action.
     */
    fun sendDirectReply(context: Context, action: Notification.Action, replyText: String): Boolean {
        val remoteInputs = action.remoteInputs ?: return false
        val replyInput = remoteInputs.firstOrNull() ?: return false
        return runCatching {
            val fillIntent = Intent()
            val bundle = Bundle().apply {
                putCharSequence(replyInput.resultKey, replyText)
            }
            RemoteInput.addResultsToIntent(remoteInputs, fillIntent, bundle)
            action.actionIntent.send(context, 0, fillIntent)
            true
        }.getOrDefault(false)
    }
}
