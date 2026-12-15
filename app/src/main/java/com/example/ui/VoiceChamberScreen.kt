package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ConnectionState
import com.example.data.LivePhase
import com.example.data.ReadableLabelFormatter
import com.example.data.TranscriptMessage
import com.example.data.VoiceProfile
import com.example.data.VoiceReadiness
import com.example.security.HostPairingConfig
import com.example.ui.components.ConnectionSetupSheet
import com.example.ui.components.PreloadStatusPill
import com.example.ui.components.QuickSettingsSheet
import com.example.ui.components.VoiceWaveformPanel
import com.example.ui.theme.ChamberAmber
import com.example.ui.theme.ChamberAmberDim
import com.example.ui.theme.ChamberCoralContainer
import com.example.ui.theme.ChamberCoralInk
import com.example.ui.theme.ChamberCoralWarning
import com.example.ui.theme.ChamberElevated
import com.example.ui.theme.ChamberGold
import com.example.ui.theme.ChamberGoldInk
import com.example.ui.theme.ChamberHairline
import com.example.ui.theme.ChamberIceSilver
import com.example.ui.theme.ChamberInk
import com.example.ui.theme.ChamberMuted
import com.example.ui.theme.ChamberRaised
import com.example.ui.theme.ChamberReadyContainer
import com.example.ui.theme.ChamberReadyJade
import com.example.ui.theme.ChamberStone
import com.example.ui.theme.VoidObsidian
import com.example.viewmodel.DexVoxUiState

@Composable
fun VoiceChamberScreen(
    state: DexVoxUiState,
    onOpenConnection: () -> Unit,
    onCloseConnection: () -> Unit,
    onOpenQuickSettings: () -> Unit,
    onCloseQuickSettings: () -> Unit,
    onSaveAndConnect: (HostPairingConfig) -> Unit,
    onReconnect: () -> Unit,
    onForgetCredentials: () -> Unit,
    onEnterDemoMode: () -> Unit,
    onExitDemoMode: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onSelectCharacter: (String) -> Unit,
    onAssignVoice: (VoiceProfile) -> Unit,
    onSelectModel: (String) -> Unit,
    onDraftChange: (String) -> Unit,
    onSendText: () -> Unit,
    onRequestStartLiveTalk: () -> Unit,
    onToggleMute: () -> Unit,
    onFinishTurn: () -> Unit,
    onInterrupt: () -> Unit,
    onStopLiveTalk: () -> Unit,
    onDismissStatusBanner: () -> Unit
) {
    BackHandler(enabled = state.showConnectionSheet || state.showQuickSettingsSheet) {
        if (state.showConnectionSheet) onCloseConnection()
        if (state.showQuickSettingsSheet) onCloseQuickSettings()
    }

    Scaffold(
        containerColor = VoidObsidian,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(VoidObsidian, ChamberStone.copy(alpha = 0.55f), VoidObsidian)
                    )
                )
        ) {
            // Unmistakable persistent Demo Mode ribbon when simulated
            if (state.isDemoMode) {
                DemoModeRibbon(onExitDemo = onExitDemoMode)
            }

            VoiceChamberTopBar(
                state = state,
                onOpenConnection = onOpenConnection,
                onOpenQuickSettings = onOpenQuickSettings,
                modifier = if (state.isDemoMode) Modifier else Modifier.statusBarsPadding()
            )

            // Status / Mic Denied Banner
            val bannerMessage = state.micPermissionDeniedMessage ?: state.statusBanner
            if (!bannerMessage.isNullOrBlank()) {
                InlineNoticeBanner(
                    text = bannerMessage,
                    onDismiss = onDismissStatusBanner
                )
            }

            // Adaptive Tablet Landscape vs Phone Portrait container
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val isTabletLandscape = maxWidth >= 840.dp
                if (isTabletLandscape) {
                    TabletLandscapeWorkspace(
                        state = state,
                        onOpenConnection = onOpenConnection,
                        onOpenQuickSettings = onOpenQuickSettings,
                        onEnterDemoMode = onEnterDemoMode,
                        onDraftChange = onDraftChange,
                        onSendText = onSendText,
                        onRequestStartLiveTalk = onRequestStartLiveTalk,
                        onToggleMute = onToggleMute,
                        onFinishTurn = onFinishTurn,
                        onInterrupt = onInterrupt,
                        onStopLiveTalk = onStopLiveTalk
                    )
                } else {
                    PhonePortraitWorkspace(
                        state = state,
                        onOpenConnection = onOpenConnection,
                        onOpenQuickSettings = onOpenQuickSettings,
                        onEnterDemoMode = onEnterDemoMode,
                        onDraftChange = onDraftChange,
                        onSendText = onSendText,
                        onRequestStartLiveTalk = onRequestStartLiveTalk,
                        onToggleMute = onToggleMute,
                        onFinishTurn = onFinishTurn,
                        onInterrupt = onInterrupt,
                        onStopLiveTalk = onStopLiveTalk
                    )
                }
            }
        }
    }

    if (state.showConnectionSheet) {
        ConnectionSetupSheet(
            connectionState = state.connectionState,
            savedConfig = state.pairingConfig,
            isDemoMode = state.isDemoMode,
            onDismiss = onCloseConnection,
            onSaveAndConnect = onSaveAndConnect,
            onReconnect = onReconnect,
            onForgetCredentials = onForgetCredentials,
            onEnterDemoMode = onEnterDemoMode,
            onExitDemoMode = onExitDemoMode
        )
    }

    if (state.showQuickSettingsSheet) {
        QuickSettingsSheet(
            state = state,
            onDismiss = onCloseQuickSettings,
            onRefreshCatalog = onRefreshCatalog,
            onSelectCharacter = onSelectCharacter,
            onAssignVoice = onAssignVoice,
            onSelectModel = onSelectModel
        )
    }
}

@Composable
private fun DemoModeRibbon(onExitDemo: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ChamberAmber)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("demo_mode_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                Icons.Default.Science,
                contentDescription = null,
                tint = ChamberGoldInk,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = stringResource(R.string.demo_banner_label),
                style = MaterialTheme.typography.labelMedium,
                color = ChamberGoldInk,
                maxLines = 2
            )
        }
        TextButton(
            onClick = onExitDemo,
            modifier = Modifier.testTag("banner_exit_demo_button")
        ) {
            Text(
                text = stringResource(R.string.demo_mode_exit),
                color = ChamberGoldInk,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

@Composable
private fun VoiceChamberTopBar(
    state: DexVoxUiState,
    onOpenConnection: () -> Unit,
    onOpenQuickSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(ChamberStone)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_voice_chamber_crest_1797321482531),
                contentDescription = stringResource(R.string.cd_voice_chamber_crest),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .border(1.dp, ChamberGold.copy(alpha = 0.65f), CircleShape)
            )
            Column {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = ChamberGold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                ConnectionStatusChip(
                    connectionState = state.connectionState,
                    isDemoMode = state.isDemoMode,
                    onClick = onOpenConnection
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(
                onClick = onOpenQuickSettings,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("open_quick_settings_button")
            ) {
                Icon(
                    Icons.Default.Tune,
                    contentDescription = stringResource(R.string.cd_quick_settings),
                    tint = ChamberGold
                )
            }
            IconButton(
                onClick = onOpenConnection,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("open_connection_settings_button")
            ) {
                Icon(
                    Icons.Default.Link,
                    contentDescription = stringResource(R.string.cd_connection_settings),
                    tint = ChamberInk
                )
            }
        }
    }
    HorizontalDivider(color = ChamberHairline)
}

@Composable
private fun ConnectionStatusChip(
    connectionState: ConnectionState,
    isDemoMode: Boolean,
    onClick: () -> Unit
) {
    val (dotColor, label) = when {
        isDemoMode -> ChamberAmber to "Simulated Demo"
        connectionState is ConnectionState.Connected -> ChamberReadyJade to "Big Mac · Verified"
        connectionState is ConnectionState.Connecting -> ChamberGold to "Verifying Big Mac…"
        connectionState is ConnectionState.WrongHostIdentity -> ChamberCoralWarning to "Wrong host identity"
        connectionState is ConnectionState.Unpaired -> ChamberCoralWarning to "Unpaired / Revoked"
        connectionState is ConnectionState.BackendNotReady -> ChamberAmber to "Backend not ready"
        connectionState is ConnectionState.Unreachable -> ChamberCoralWarning to "Big Mac unreachable"
        else -> ChamberMuted to "Not paired"
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp)
            .testTag("connection_status_chip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = dotColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun InlineNoticeBanner(
    text: String,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ChamberRaised)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("inline_status_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = ChamberGold,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(Icons.Default.Close, contentDescription = "Dismiss notice", tint = ChamberMuted)
        }
    }
}

@Composable
private fun TabletLandscapeWorkspace(
    state: DexVoxUiState,
    onOpenConnection: () -> Unit,
    onOpenQuickSettings: () -> Unit,
    onEnterDemoMode: () -> Unit,
    onDraftChange: (String) -> Unit,
    onSendText: () -> Unit,
    onRequestStartLiveTalk: () -> Unit,
    onToggleMute: () -> Unit,
    onFinishTurn: () -> Unit,
    onInterrupt: () -> Unit,
    onStopLiveTalk: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .imePadding()
            .padding(16.dp)
            .testTag("tablet_landscape_layout"),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Left Console: Character, Waveform, Quick Settings summary, and Controls
        Column(
            modifier = Modifier
                .weight(0.42f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(18.dp))
                .background(ChamberStone)
                .border(1.dp, ChamberHairline, RoundedCornerShape(18.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            CharacterConsoleHeader(
                state = state,
                onOpenQuickSettings = onOpenQuickSettings,
                onOpenConnection = onOpenConnection,
                onEnterDemoMode = onEnterDemoMode
            )

            VoiceWaveformPanel(
                phase = state.livePhase,
                bars = state.waveformBars,
                height = 104.dp
            )

            TigerOrVoiceReadinessNote(state = state)

            Spacer(Modifier.weight(1f))

            LiveTalkControlBar(
                state = state,
                onStartLiveTalk = onRequestStartLiveTalk,
                onToggleMute = onToggleMute,
                onFinishTurn = onFinishTurn,
                onInterrupt = onInterrupt,
                onStopLiveTalk = onStopLiveTalk
            )
        }

        // Right Pane: Speaker-Labeled Dialogue + Text Composer
        Column(
            modifier = Modifier
                .weight(0.58f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(18.dp))
                .background(ChamberStone)
                .border(1.dp, ChamberHairline, RoundedCornerShape(18.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Dialogue",
                style = MaterialTheme.typography.titleLarge,
                color = ChamberGold
            )
            DialogueTranscriptList(
                messages = state.transcript,
                modifier = Modifier.weight(1f)
            )
            DraftAndComposerDock(
                state = state,
                onDraftChange = onDraftChange,
                onSendText = onSendText
            )
        }
    }
}

@Composable
private fun PhonePortraitWorkspace(
    state: DexVoxUiState,
    onOpenConnection: () -> Unit,
    onOpenQuickSettings: () -> Unit,
    onEnterDemoMode: () -> Unit,
    onDraftChange: (String) -> Unit,
    onSendText: () -> Unit,
    onRequestStartLiveTalk: () -> Unit,
    onToggleMute: () -> Unit,
    onFinishTurn: () -> Unit,
    onInterrupt: () -> Unit,
    onStopLiveTalk: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .imePadding()
            .testTag("phone_portrait_layout")
    ) {
        // Top Character + Waveform stage
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CharacterConsoleHeader(
                state = state,
                onOpenQuickSettings = onOpenQuickSettings,
                onOpenConnection = onOpenConnection,
                onEnterDemoMode = onEnterDemoMode
            )
            VoiceWaveformPanel(
                phase = state.livePhase,
                bars = state.waveformBars,
                height = 64.dp
            )
            TigerOrVoiceReadinessNote(state = state)
        }

        // Scrollable Dialogue Transcript
        DialogueTranscriptList(
            messages = state.transcript,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp)
        )

        // Bottom Dock: Composer + ALWAYS VISIBLE Mute & Stop Controls
        Surface(
            color = ChamberStone,
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, ChamberHairline)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DraftAndComposerDock(
                    state = state,
                    onDraftChange = onDraftChange,
                    onSendText = onSendText
                )
                LiveTalkControlBar(
                    state = state,
                    onStartLiveTalk = onRequestStartLiveTalk,
                    onToggleMute = onToggleMute,
                    onFinishTurn = onFinishTurn,
                    onInterrupt = onInterrupt,
                    onStopLiveTalk = onStopLiveTalk
                )
            }
        }
    }
}

@Composable
private fun CharacterConsoleHeader(
    state: DexVoxUiState,
    onOpenQuickSettings: () -> Unit,
    onOpenConnection: () -> Unit,
    onEnterDemoMode: () -> Unit
) {
    if (!state.isReadyForText) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(ChamberRaised)
                .border(1.dp, ChamberHairline, RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Connect directly to Big Mac",
                style = MaterialTheme.typography.titleLarge,
                color = ChamberGold
            )
            Text(
                text = "Pair over Tailscale or WireGuard with Big Mac's pinned host identity and a revocable device token. MacBook stays off.",
                style = MaterialTheme.typography.bodySmall,
                color = ChamberMuted
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onOpenConnection,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChamberGold,
                        contentColor = ChamberGoldInk
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("hero_pair_big_mac_button")
                ) {
                    Text("Pair Big Mac")
                }
                OutlinedButton(
                    onClick = onEnterDemoMode,
                    modifier = Modifier.testTag("hero_try_demo_button")
                ) {
                    Text("Offline Demo")
                }
            }
        }
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(ChamberRaised)
            .border(1.dp, ChamberHairline, RoundedCornerShape(14.dp))
            .clickable(onClick = onOpenQuickSettings)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("character_quick_summary_card"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = state.selectedCharacter?.name ?: "Loading cast…",
                style = MaterialTheme.typography.headlineSmall,
                color = ChamberInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val modelLabel = state.selectedModel?.let { ReadableLabelFormatter.formatModelName(it) } ?: "No model"
            val voiceLabel = state.boundVoiceNameForSelected ?: "No approved voice"
            Text(
                text = "$voiceLabel · $modelLabel",
                style = MaterialTheme.typography.bodySmall,
                color = ChamberMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        PreloadStatusPill(preloadState = state.modelPreloadState)
    }
}

@Composable
private fun TigerOrVoiceReadinessNote(state: DexVoxUiState) {
    if (!state.isReadyForText) return
    val character = state.selectedCharacter ?: return
    val readiness = state.voiceReadiness
    if (readiness is VoiceReadiness.Ready || readiness is VoiceReadiness.Checking) return

    val message = if (character.isTiger) {
        stringResource(R.string.qs_tiger_voice_warning)
    } else {
        "Live Talk needs an approved saved voice for ${character.name}. Text chat remains usable."
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ChamberAmberDim.copy(alpha = 0.7f))
            .border(1.dp, ChamberAmber.copy(alpha = 0.75f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("voice_guard_notice"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            Icons.Default.WarningAmber,
            contentDescription = null,
            tint = ChamberAmber,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = ChamberInk
        )
    }
}

@Composable
private fun DialogueTranscriptList(
    messages: List<TranscriptMessage>,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    if (messages.isEmpty()) {
        Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .padding(24.dp)
            ) {
                Icon(
                    Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = ChamberGold.copy(alpha = 0.75f),
                    modifier = Modifier.size(36.dp)
                )
                Text(
                    text = stringResource(R.string.transcript_empty_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = ChamberInk
                )
                Text(
                    text = stringResource(R.string.transcript_empty_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = ChamberMuted
                )
            }
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .testTag("dialogue_transcript_list"),
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(messages, key = { it.key }) { msg ->
            TranscriptBubble(message = msg)
        }
    }
}

@Composable
private fun TranscriptBubble(message: TranscriptMessage) {
    val alignment = if (message.isUser) Alignment.End else Alignment.Start
    val bubbleBg = if (message.isUser) ChamberElevated else ChamberRaised
    val borderColor = if (message.isUser) ChamberIceSilver.copy(alpha = 0.4f) else ChamberGold.copy(alpha = 0.45f)
    val speakerColor = if (message.isUser) ChamberIceSilver else ChamberGold

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bubbleBg)
                .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .testTag("transcript_bubble_${message.key}"),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = message.speakerLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = speakerColor
                )
                if (message.isVoiceTurn) {
                    Text(
                        text = "· VOICE",
                        style = MaterialTheme.typography.labelSmall,
                        color = ChamberMuted
                    )
                }
            }
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyLarge,
                color = ChamberInk
            )
        }
    }
}

@Composable
private fun DraftAndComposerDock(
    state: DexVoxUiState,
    onDraftChange: (String) -> Unit,
    onSendText: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!state.failedDraftNotice.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ChamberCoralContainer)
                    .border(1.dp, ChamberCoralWarning, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("draft_recovery_banner"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = state.failedDraftNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = ChamberInk,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onSendText,
                    enabled = state.draftText.isNotBlank() && !state.isSendingText,
                    modifier = Modifier.testTag("draft_retry_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = ChamberGold)
                    Spacer(Modifier.padding(horizontal = 2.dp))
                    Text(stringResource(R.string.draft_retry), color = ChamberGold)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = state.draftText,
                onValueChange = onDraftChange,
                placeholder = { Text(stringResource(R.string.composer_placeholder)) },
                maxLines = 4,
                modifier = Modifier
                    .weight(1f)
                    .testTag("text_composer_input")
            )
            Button(
                onClick = onSendText,
                enabled = state.draftText.isNotBlank() && !state.isSendingText,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ChamberGold,
                    contentColor = ChamberGoldInk
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("text_send_button")
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(R.string.cd_send_message)
                )
            }
        }
    }
}

/**
 * Always-visible Live Talk controls. Mute and Stop remain visible in both phone
 * portrait and tablet landscape so the owner can cut or release the mic instantly.
 */
@Composable
private fun LiveTalkControlBar(
    state: DexVoxUiState,
    onStartLiveTalk: () -> Unit,
    onToggleMute: () -> Unit,
    onFinishTurn: () -> Unit,
    onInterrupt: () -> Unit,
    onStopLiveTalk: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!state.isLiveVoiceSession) {
            Button(
                onClick = onStartLiveTalk,
                enabled = state.canStartLiveTalk,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ChamberGold,
                    contentColor = ChamberGoldInk
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("start_live_talk_button")
            ) {
                Icon(Icons.Default.Mic, contentDescription = null)
                Spacer(Modifier.padding(horizontal = 4.dp))
                Text(stringResource(R.string.live_start))
            }
        } else if (state.livePhase == LivePhase.LISTENING) {
            Button(
                onClick = onFinishTurn,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ChamberIceSilver,
                    contentColor = ChamberGoldInk
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("finish_turn_button")
            ) {
                Icon(Icons.Default.DoneAll, contentDescription = stringResource(R.string.cd_finish_turn))
                Spacer(Modifier.padding(horizontal = 4.dp))
                Text(stringResource(R.string.live_finish_turn))
            }
        } else if (state.livePhase == LivePhase.SPEAKING) {
            OutlinedButton(
                onClick = onInterrupt,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("interrupt_reply_button")
            ) {
                Icon(Icons.Default.PanTool, contentDescription = stringResource(R.string.cd_interrupt_reply))
                Spacer(Modifier.padding(horizontal = 4.dp))
                Text(stringResource(R.string.live_interrupt))
            }
        }

        // Mute and Stop are ALWAYS visible on screen
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onToggleMute,
                enabled = state.isLiveVoiceSession,
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .testTag("live_mute_button")
            ) {
                Icon(
                    imageVector = if (state.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                    contentDescription = stringResource(R.string.cd_toggle_mute),
                    tint = if (state.isMuted) ChamberCoralWarning else ChamberInk
                )
                Spacer(Modifier.padding(horizontal = 4.dp))
                Text(
                    text = if (state.isMuted) {
                        stringResource(R.string.live_unmute)
                    } else {
                        stringResource(R.string.live_mute)
                    },
                    maxLines = 1
                )
            }

            Button(
                onClick = onStopLiveTalk,
                enabled = state.isLiveVoiceSession,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ChamberCoralWarning,
                    contentColor = ChamberCoralInk,
                    disabledContainerColor = ChamberRaised,
                    disabledContentColor = ChamberMuted
                ),
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .testTag("live_stop_button")
            ) {
                Icon(
                    Icons.Default.Stop,
                    contentDescription = stringResource(R.string.cd_stop_session)
                )
                Spacer(Modifier.padding(horizontal = 4.dp))
                Text(
                    text = stringResource(R.string.live_stop),
                    maxLines = 1
                )
            }
        }
    }
}
