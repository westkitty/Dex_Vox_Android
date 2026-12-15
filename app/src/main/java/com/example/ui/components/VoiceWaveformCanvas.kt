package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.LivePhase
import com.example.ui.theme.ChamberAmber
import com.example.ui.theme.ChamberCoralWarning
import com.example.ui.theme.ChamberGold
import com.example.ui.theme.ChamberHairline
import com.example.ui.theme.ChamberIceSilver
import com.example.ui.theme.ChamberMuted
import com.example.ui.theme.ChamberRaised
import com.example.ui.theme.VoidObsidian
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun VoiceWaveformPanel(
    phase: LivePhase,
    bars: List<Float>,
    modifier: Modifier = Modifier,
    height: Dp = 84.dp
) {
    val infinite = rememberInfiniteTransition(label = "chamber_pulse")
    val pulse by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_angle"
    )

    val phaseLabel = when (phase) {
        LivePhase.IDLE -> stringResource(R.string.phase_idle)
        LivePhase.LISTENING -> stringResource(R.string.phase_listening)
        LivePhase.MUTED -> stringResource(R.string.phase_muted)
        LivePhase.TRANSCRIBING -> stringResource(R.string.phase_transcribing)
        LivePhase.THINKING -> stringResource(R.string.phase_thinking)
        LivePhase.SPEAKING -> stringResource(R.string.phase_speaking)
    }

    val accentColor = when (phase) {
        LivePhase.LISTENING -> ChamberIceSilver
        LivePhase.SPEAKING -> ChamberGold
        LivePhase.THINKING, LivePhase.TRANSCRIBING -> ChamberAmber
        LivePhase.MUTED -> ChamberCoralWarning
        LivePhase.IDLE -> ChamberMuted
    }

    val waveformDescription = stringResource(R.string.cd_waveform)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(ChamberRaised, VoidObsidian)
                )
            )
            .border(
                width = 1.dp,
                color = if (phase == LivePhase.SPEAKING || phase == LivePhase.LISTENING) {
                    accentColor.copy(alpha = 0.55f)
                } else {
                    ChamberHairline
                },
                shape = RoundedCornerShape(16.dp)
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("live_phase_badge")
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
                Text(
                    text = phaseLabel.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = accentColor
                )
            }
            Text(
                text = when (phase) {
                    LivePhase.LISTENING -> "16 kHz PCM · Auto-pause"
                    LivePhase.SPEAKING -> "24 kHz Host Audio"
                    LivePhase.THINKING -> "Big Mac Ollama"
                    LivePhase.TRANSCRIBING -> "Big Mac Whisper"
                    LivePhase.MUTED -> "Mic paused"
                    LivePhase.IDLE -> "Mic off"
                },
                style = MaterialTheme.typography.labelSmall,
                color = ChamberMuted
            )
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .semantics { contentDescription = "$waveformDescription: $phaseLabel" }
                .testTag("live_waveform_canvas")
        ) {
            val count = bars.size.coerceAtLeast(1)
            val gap = size.width * 0.014f
            val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(3f)
            val centerY = size.height / 2f
            val maxHalfHeight = size.height * 0.44f

            // Subtle horizon guide
            drawLine(
                color = ChamberHairline.copy(alpha = 0.5f),
                start = Offset(0f, centerY),
                end = Offset(size.width, centerY),
                strokeWidth = 1.5f
            )

            for (i in 0 until count) {
                val baseAmp = when (phase) {
                    LivePhase.LISTENING, LivePhase.SPEAKING -> bars[i].coerceIn(0.08f, 1.0f)
                    LivePhase.THINKING, LivePhase.TRANSCRIBING -> {
                        val wave = (sin(pulse + i * 0.42f) + 1f) * 0.5f
                        0.16f + wave * 0.34f
                    }

                    LivePhase.MUTED -> 0.07f
                    LivePhase.IDLE -> 0.09f
                }

                // Taper edges gently for an acoustic chamber silhouette
                val edgeWeight = sin(((i + 0.5f) / count) * PI).toFloat().coerceIn(0.35f, 1.0f)
                val halfH = (baseAmp * edgeWeight * maxHalfHeight).coerceAtLeast(3f)
                val x = i * (barWidth + gap)

                val barColor: Color = when (phase) {
                    LivePhase.SPEAKING -> if (baseAmp > 0.55f) ChamberGold else ChamberAmber
                    LivePhase.LISTENING -> ChamberIceSilver
                    LivePhase.THINKING, LivePhase.TRANSCRIBING -> ChamberAmber.copy(alpha = 0.85f)
                    LivePhase.MUTED -> ChamberCoralWarning.copy(alpha = 0.45f)
                    LivePhase.IDLE -> ChamberHairline
                }

                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(x, centerY - halfH),
                    size = Size(barWidth, halfH * 2f),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
        }
    }
}
