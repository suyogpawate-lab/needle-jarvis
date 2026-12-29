package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.JarvisPresenceState
import com.example.model.JarvisThemeId
import com.example.ui.theme.AlertCrimson
import com.example.ui.theme.CarbonSurface
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.ObsidianBg
import java.text.NumberFormat
import java.util.Locale

private val ORIGINAL_STATE_TABS = listOf(
    JarvisPresenceState.LISTENING,
    JarvisPresenceState.THINKING,
    JarvisPresenceState.SPEAKING,
    JarvisPresenceState.ALERT
)

private val OriginalAlertRed = Color(0xFFD64545)
private val OriginalChipBg = Color(0xFF16181A)
private val OriginalChipText = Color(0xFFC8CDC9)
private val OriginalTabInactive = Color(0xFFAAB0AC)

/** One shared JARVIS identity mark for the main HUD and floating assistant. */
@Composable
fun JarvisIconMark(
    themeId: JarvisThemeId,
    presenceState: JarvisPresenceState,
    audioLevel: Float,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "jarvis_icon_live")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "jarvis_icon_pulse"
    )
    val level = audioLevel.coerceIn(0f, 1f)
    val active = presenceState != JarvisPresenceState.STANDBY
    val tint = when (presenceState) {
        JarvisPresenceState.ALERT -> AlertCrimson
        JarvisPresenceState.THINKING -> themeId.altAccent
        else -> themeId.accent
    }
    val glow = when (presenceState) {
        JarvisPresenceState.STANDBY -> 0.12f + pulse * 0.04f
        JarvisPresenceState.LISTENING -> 0.22f + level * 0.24f
        JarvisPresenceState.THINKING -> 0.24f + pulse * 0.16f
        JarvisPresenceState.SPEAKING -> 0.22f + level * 0.28f
        JarvisPresenceState.ALERT -> 0.28f + pulse * 0.18f
    }
    val scale = 0.985f + pulse * (if (active) 0.018f else 0.009f) + level * 0.012f

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        tint.copy(alpha = glow.coerceIn(0f, 0.65f)),
                        themeId.altAccent.copy(alpha = glow * 0.34f),
                        Color.Transparent
                    ),
                    radius = size.minDimension * 0.49f
                ),
                radius = size.minDimension * 0.49f
            )
        }
        Image(
            painter = painterResource(R.drawable.ic_jarvis_foreground_1796444357479),
            contentDescription = "JARVIS emblem",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
        )
    }
}

@Composable
fun JarvisPresenceStage(
    themeId: JarvisThemeId,
    presenceState: JarvisPresenceState,
    audioLevel: Float,
    isListening: Boolean,
    isSpeaking: Boolean,
    wakeWordActive: Boolean,
    inVoiceConversation: Boolean = false,
    conversationSecondsRemaining: Int = 0,
    sttLabel: String,
    ttsLabel: String,
    partialTranscript: String,
    tokenUsageText: String,
    onOrbClick: () -> Unit,
    onInterruptClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val numberFmt = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val iconDescription = when {
        isListening -> "Stop JARVIS voice listening"
        isSpeaking -> "Interrupt JARVIS speech"
        else -> "Tap JARVIS icon to start a voice conversation"
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier.fillMaxWidth().height(248.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(ObsidianBg)
                .border(1.dp, themeId.edge, RoundedCornerShape(12.dp))
                .clickable(onClick = onOrbClick)
                .testTag("presence_orb_canvas")
                .semantics { contentDescription = iconDescription },
            contentAlignment = Alignment.Center
        ) {
            JarvisIconMark(themeId, presenceState, audioLevel, Modifier.size(196.dp))
            Text(
                text = themeId.wireName.uppercase(Locale.ROOT),
                fontFamily = JetBrainsMonoFont,
                fontSize = 10.sp,
                color = themeId.dim,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 8.dp)
            )
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 8.dp, top = 8.dp)
            ) {
                Surface(color = OriginalChipBg.copy(alpha = 0.90f), shape = RoundedCornerShape(6.dp)) {
                    Text(
                        text = "JARVIS · \${presenceState.wireName.uppercase(Locale.ROOT)}",
                        fontFamily = JetBrainsMonoFont,
                        fontSize = 10.sp,
                        color = OriginalChipText,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
                if ((conversationSecondsRemaining > 0 || inVoiceConversation) && !isSpeaking) {
                    val label = if (conversationSecondsRemaining > 0) {
                        "CONVO · \${numberFmt.format(conversationSecondsRemaining)}s"
                    } else "CONVO · LIVE"
                    Surface(
                        onClick = onOrbClick,
                        color = themeId.accent.copy(alpha = 0.22f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, themeId.accent.copy(alpha = 0.85f)),
                        modifier = Modifier.testTag("conversation_countdown_pill")
                    ) {
                        Text(
                            text = label,
                            fontFamily = JetBrainsMonoFont,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = themeId.accent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val caption = when {
                    partialTranscript.isNotBlank() -> "\\"$partialTranscript\\""
                    conversationSecondsRemaining > 0 && !isSpeaking -> "Conversation · \${conversationSecondsRemaining}s remaining"
                    inVoiceConversation && !isSpeaking -> "Conversation active · listening…"
                    isListening -> "Listening ($sttLabel)… tap icon to stop"
                    isSpeaking -> "Speaking ($ttsLabel)… tap icon to interrupt"
                    wakeWordActive -> "Hey JARVIS · wake-word standby"
                    tokenUsageText.isNotBlank() -> tokenUsageText
                    else -> "Tap JARVIS icon · $sttLabel / $ttsLabel"
                }
                Text(
                    text = caption,
                    fontFamily = JetBrainsMonoFont,
                    fontSize = 10.5.sp,
                    color = if (partialTranscript.isNotBlank() || isListening) InkPrimary else themeId.dim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                if (isSpeaking) {
                    Surface(
                        onClick = onInterruptClick,
                        shape = RoundedCornerShape(6.dp),
                        color = OriginalAlertRed.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, OriginalAlertRed.copy(alpha = 0.7f)),
                        modifier = Modifier.testTag("interrupt_tts_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Filled.VolumeOff, "Interrupt speech", tint = OriginalAlertRed, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("MUTE", fontFamily = JetBrainsMonoFont, fontSize = 10.sp, color = OriginalAlertRed, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Surface(
                        onClick = onOrbClick,
                        shape = CircleShape,
                        color = if (isListening) OriginalAlertRed.copy(alpha = 0.25f) else OriginalChipBg.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, if (isListening) OriginalAlertRed else themeId.edge),
                        modifier = Modifier.size(32.dp).testTag("orb_mic_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = when {
                                    isListening -> Icons.Filled.Stop
                                    wakeWordActive -> Icons.Filled.Hearing
                                    else -> Icons.Filled.Mic
                                },
                                contentDescription = if (isListening) "Stop listening" else "Start voice command",
                                tint = if (isListening) OriginalAlertRed else themeId.accent,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }
        Surface(
            color = CarbonSurface,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, themeId.edge),
            modifier = Modifier.fillMaxWidth().testTag("jarvis_state_tabs")
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ORIGINAL_STATE_TABS.forEach { stateTab ->
                    val active = presenceState == stateTab
                    val isAlert = stateTab == JarvisPresenceState.ALERT
                    val pillBg = when {
                        active && isAlert -> OriginalAlertRed
                        active -> themeId.accent
                        else -> Color.Transparent
                    }
                    val pillFg = when {
                        active && isAlert -> Color.White
                        active -> themeId.onAccent
                        else -> OriginalTabInactive
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                            .background(pillBg).padding(vertical = 5.dp)
                    ) {
                        Text(
                            text = stateTab.wireName.replaceFirstChar { it.uppercaseChar() },
                            fontFamily = JetBrainsMonoFont,
                            fontSize = 11.5.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = pillFg,
                            textAlign = TextAlign.Center,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
