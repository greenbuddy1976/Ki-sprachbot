package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.SubtitlesOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.CallPhase
import com.example.ui.CallUiState
import com.example.ui.components.ResearchQuestionCard
import java.util.Locale

@Composable
fun CallOverlay(
    callState: CallUiState,
    researchQuestion: String?,
    onAnswerResearch: (Boolean) -> Unit,
    voiceLabel: String,
    personaLabel: String,
    canUseLiveMode: Boolean,
    onHangUp: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSubtitles: () -> Unit,
    onSwitchMode: (useLive: Boolean) -> Unit,
    isModelLoading: Boolean,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onHangUp)

    val statusText = when (callState.phase) {
        CallPhase.CONNECTING -> stringResource(R.string.call_status_connecting)
        CallPhase.LISTENING -> if (callState.isMuted) {
            stringResource(R.string.call_status_muted)
        } else {
            stringResource(R.string.call_status_listening)
        }
        CallPhase.THINKING -> stringResource(
            if (isModelLoading) R.string.status_loading_model else R.string.call_status_thinking
        )
        CallPhase.SPEAKING -> stringResource(R.string.call_status_speaking)
        CallPhase.ERROR -> callState.errorMessage ?: "Verbindungsfehler"
        CallPhase.IDLE -> ""
    }

    val mins = callState.durationSeconds / 60
    val secs = callState.durationSeconds % 60
    val timerLabel = String.format(Locale.GERMAN, "%02d:%02d", mins, secs)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.surfaceContainerLowest,
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surfaceContainerLow
                    )
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 24.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 540.dp)
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Header: Mode pill + timer + persona/voice
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(50)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (callState.isLiveMode) Icons.Outlined.AutoAwesome else Icons.Outlined.CloudOff,
                            contentDescription = null,
                            tint = if (callState.isLiveMode) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (callState.isLiveMode) {
                                stringResource(R.string.call_mode_live)
                            } else {
                                stringResource(R.string.call_mode_offline)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "· $timerLabel",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = "$voiceLabel · $personaLabel",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(10.dp))

                // Quick mode switch chips
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = callState.isLiveMode,
                        enabled = canUseLiveMode,
                        onClick = { if (!callState.isLiveMode) onSwitchMode(true) },
                        label = { Text("Echtzeit (Online)") },
                        modifier = Modifier.testTag("call_mode_live_chip")
                    )
                    FilterChip(
                        selected = !callState.isLiveMode,
                        onClick = { if (callState.isLiveMode) onSwitchMode(false) },
                        label = { Text("Freisprechen (Lokal)") },
                        modifier = Modifier.testTag("call_mode_offline_chip")
                    )
                }
            }

            // Center Glowing Voice Orb
            // The question takes the place of the orb, so that both buttons always fit on the screen.
            if (researchQuestion != null) {
                Column(
                    Modifier
                        .weight(1f)
                        .padding(vertical = 12.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center
                ) {
                    ResearchQuestionCard(query = researchQuestion, onAnswer = onAnswerResearch)
                }
            } else Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(vertical = 12.dp)
            ) {
                GlowingCallOrb(
                    phase = callState.phase,
                    isMuted = callState.isMuted,
                    rmsLevel = callState.rmsLevel,
                    modifier = Modifier.size(210.dp)
                )

                Spacer(Modifier.height(22.dp))

                Text(
                    text = statusText,
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (callState.phase == CallPhase.ERROR) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(6.dp))

                Text(
                    text = if (callState.isLiveMode) {
                        stringResource(R.string.call_hint_live)
                    } else {
                        stringResource(R.string.call_hint_offline)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                if (callState.phase == CallPhase.ERROR && callState.isLiveMode) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { onSwitchMode(false) },
                        modifier = Modifier.testTag("call_fallback_offline_button")
                    ) {
                        Text(stringResource(R.string.call_switch_offline))
                    }
                }

                // Optional subtle live transcript
                AnimatedVisibility(
                    visible = callState.showSubtitles &&
                        (callState.userTranscript.isNotBlank() || callState.assistantTranscript.isNotBlank())
                ) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f)
                        ),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (callState.userTranscript.isNotBlank()) {
                                Text(
                                    text = "Du: ${callState.userTranscript}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (callState.assistantTranscript.isNotBlank()) {
                                Text(
                                    text = callState.assistantTranscript,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Bottom Phone Call Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CallControlCircle(
                    icon = if (callState.isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                    label = if (callState.isMuted) {
                        stringResource(R.string.call_unmute)
                    } else {
                        stringResource(R.string.call_mute)
                    },
                    containerColor = if (callState.isMuted) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (callState.isMuted) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    onClick = onToggleMute,
                    testTag = "call_mute_button"
                )

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        onClick = onHangUp,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                        modifier = Modifier
                            .size(72.dp)
                            .testTag("call_hangup_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.CallEnd,
                                contentDescription = stringResource(R.string.call_hangup),
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.call_hangup),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                CallControlCircle(
                    icon = if (callState.showSubtitles) Icons.Filled.Subtitles else Icons.Outlined.SubtitlesOff,
                    label = stringResource(R.string.call_subtitles),
                    containerColor = if (callState.showSubtitles) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (callState.showSubtitles) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    onClick = onToggleSubtitles,
                    testTag = "call_subtitles_button"
                )
            }
        }
    }
}

@Composable
private fun CallControlCircle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = containerColor,
            contentColor = contentColor,
            modifier = Modifier
                .size(58.dp)
                .clip(CircleShape)
                .testTag(testTag)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun GlowingCallOrb(
    phase: CallPhase,
    isMuted: Boolean,
    rmsLevel: Float,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val mutedColor = MaterialTheme.colorScheme.outline
    val errorColor = MaterialTheme.colorScheme.error

    val orbColor = when {
        phase == CallPhase.ERROR -> errorColor
        isMuted -> mutedColor
        phase == CallPhase.SPEAKING -> secondary
        phase == CallPhase.THINKING || phase == CallPhase.CONNECTING -> tertiary
        else -> primary
    }

    val transition = rememberInfiniteTransition(label = "callOrb")
    val pulse by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    CallPhase.SPEAKING -> 650
                    CallPhase.THINKING, CallPhase.CONNECTING -> 950
                    else -> 1500
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orbPulse"
    )

    val outerScale = (pulse + rmsLevel.coerceIn(0f, 1f) * 0.16f).coerceIn(0.85f, 1.2f)

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val baseRadius = size.minDimension * 0.34f

        // Outer ambient halo
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(orbColor.copy(alpha = 0.32f), Color.Transparent),
                center = center,
                radius = baseRadius * 1.48f * outerScale
            ),
            center = center,
            radius = baseRadius * 1.48f * outerScale
        )

        // Mid ring
        drawCircle(
            color = orbColor.copy(alpha = 0.18f),
            center = center,
            radius = baseRadius * 1.18f * pulse
        )

        // Core glowing sphere
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.72f),
                    orbColor.copy(alpha = 0.92f),
                    orbColor.copy(alpha = 0.65f)
                ),
                center = Offset(center.x - baseRadius * 0.25f, center.y - baseRadius * 0.28f),
                radius = baseRadius * 1.25f
            ),
            center = center,
            radius = baseRadius * (0.94f + rmsLevel * 0.08f)
        )
    }
}
