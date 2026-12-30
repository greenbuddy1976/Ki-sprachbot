package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.ui.StimmKiUiState

@Composable
fun EngineStatusPill(
    state: StimmKiUiState,
    modifier: Modifier = Modifier
) {
    val isResearching = state.isGenerating && (
        state.engineStatusLabel?.contains("Recherchiert", ignoreCase = true) == true ||
            state.engineStatusLabel?.contains("Online", ignoreCase = true) == true ||
            state.engineStatusLabel?.contains("Recherche", ignoreCase = true) == true
        )

    val label = when {
        state.speechInput.isListening -> "Hört zu…"
        state.isSpeaking -> "Spricht…"
        state.transientStatusBanner != null -> state.transientStatusBanner
        state.isGenerating -> state.engineStatusLabel ?: "Denkt nach…"
        state.activeModel != null -> "Lokal · ${state.activeModel!!.displayName.take(16)}"
        state.isOnline && state.networkMode != com.example.core.NetworkMode.OFFLINE_ONLY -> "Hybrid bereit"
        else -> "Offline · Kein Modell"
    }

    val targetDotColor: Color = when {
        state.speechInput.isListening || state.isSpeaking -> MaterialTheme.colorScheme.primary
        isResearching -> MaterialTheme.colorScheme.secondary
        state.activeModel != null -> MaterialTheme.colorScheme.primary
        state.isOnline && state.networkMode != com.example.core.NetworkMode.OFFLINE_ONLY -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.outline
    }
    val dotColor by animateColorAsState(targetValue = targetDotColor, label = "statusDot")

    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )
    val shouldPulse = state.isGenerating || state.speechInput.isListening || state.isSpeaking

    val icon = when {
        isResearching -> Icons.Outlined.TravelExplore
        state.activeModel == null && state.isOnline && state.networkMode != com.example.core.NetworkMode.OFFLINE_ONLY -> Icons.Outlined.Public
        else -> Icons.Outlined.CloudOff
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(50)
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .alpha(if (shouldPulse) pulseAlpha else 1f)
                .clip(CircleShape)
                .background(dotColor)
        )
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
    }
}

@Composable
fun VoiceWaveformBars(
    level: Float,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(600),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wavePhase"
    )
    val weights = listOf(0.45f, 0.85f, 1.0f, 0.7f, 0.5f)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        weights.forEachIndexed { idx, weight ->
            val dynamic = (0.3f + (level.coerceAtLeast(0.25f) * weight) * (0.65f + 0.35f * if (idx % 2 == 0) phase else 1f - phase))
            val barHeight = (10 + (22 * dynamic)).dp
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(barHeight)
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.primary)
            )
        }
    }
}

@Composable
fun SourceBadge(
    source: String,
    sourceDetail: String?,
    modifier: Modifier = Modifier
) {
    val (label, tint, bg) = when (source) {
        "local" -> Triple(
            sourceDetail?.let { "Lokal · ${it.take(18)}" } ?: "Lokal auf dem Gerät",
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        )
        "server" -> Triple(
            "Vom Server" + sourceDetail?.let { " · ${it.take(40)}" }.orEmpty(),
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
        )
        "web" -> Triple(
            "Aus dem Internet" + sourceDetail?.let { " · ${it.take(60)}" }.orEmpty(),
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
        )
        "wikipedia" -> Triple(
            "Online · Gemini + Wikipedia",
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
        )
        else -> Triple(
            "Online · Gemini",
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f)
        )
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(tint)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1
        )
    }
}
