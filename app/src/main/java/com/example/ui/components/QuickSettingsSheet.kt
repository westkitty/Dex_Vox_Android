package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.CastCharacter
import com.example.data.ModelPreloadState
import com.example.data.ReadableLabelFormatter
import com.example.data.VoiceProfile
import com.example.data.VoiceReadiness
import com.example.ui.theme.ChamberAmber
import com.example.ui.theme.ChamberAmberDim
import com.example.ui.theme.ChamberCoralContainer
import com.example.ui.theme.ChamberCoralWarning
import com.example.ui.theme.ChamberGold
import com.example.ui.theme.ChamberHairline
import com.example.ui.theme.ChamberInk
import com.example.ui.theme.ChamberMuted
import com.example.ui.theme.ChamberRaised
import com.example.ui.theme.ChamberReadyContainer
import com.example.ui.theme.ChamberReadyJade
import com.example.ui.theme.ChamberStone
import com.example.viewmodel.DexVoxUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickSettingsSheet(
    state: DexVoxUiState,
    onDismiss: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onSelectCharacter: (String) -> Unit,
    onAssignVoice: (VoiceProfile) -> Unit,
    onSelectModel: (String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ChamberStone,
        contentColor = ChamberInk
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.quick_settings_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = ChamberGold
                    )
                    Text(
                        text = if (state.isDemoMode) {
                            "Offline Demo catalog — simulated locally"
                        } else {
                            "Live catalog from Big Mac (never downloads new models)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ChamberMuted
                    )
                }
                IconButton(
                    onClick = onRefreshCatalog,
                    modifier = Modifier.testTag("qs_refresh_catalog_button")
                ) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = "Refresh live catalog",
                        tint = ChamberGold
                    )
                }
            }

            // 1. Character Selector (stable, readable names)
            StableCharacterSelector(
                characters = state.characters,
                selected = state.selectedCharacter,
                onSelect = onSelectCharacter
            )

            // 2. Approved Saved Voice Selector + Tiger strict guard
            ApprovedVoiceSection(
                character = state.selectedCharacter,
                voiceReadiness = state.voiceReadiness,
                approvedVoices = state.approvedVoices,
                boundVoiceName = state.boundVoiceNameForSelected,
                onAssignVoice = onAssignVoice
            )

            // 3. Installed Model Selector + Preload status
            InstalledModelSection(
                installedModels = state.installedModels,
                selectedModel = state.selectedModel,
                preloadState = state.modelPreloadState,
                onSelectModel = onSelectModel
            )

            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StableCharacterSelector(
    characters: List<CastCharacter>,
    selected: CastCharacter?,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Default.Person, contentDescription = null, tint = ChamberGold, modifier = Modifier.size(18.dp))
            Text(
                text = stringResource(R.string.qs_character_label),
                style = MaterialTheme.typography.titleSmall,
                color = ChamberInk
            )
        }

        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { if (characters.isNotEmpty()) expanded = !expanded }
        ) {
            OutlinedTextField(
                value = selected?.name ?: if (characters.isEmpty()) "Connect Big Mac to load cast" else "Choose character",
                onValueChange = {},
                readOnly = true,
                supportingText = selected?.role?.takeIf { it.isNotBlank() }?.let { role ->
                    { Text(role, color = ChamberMuted) }
                },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .menuAnchor()
                    .fillMaxWidth()
                    .testTag("qs_character_dropdown")
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = ChamberRaised
            ) {
                characters.forEach { character ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(character.name, color = ChamberInk)
                                if (character.role.isNotBlank()) {
                                    Text(
                                        character.role,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ChamberMuted
                                    )
                                }
                            }
                        },
                        onClick = {
                            expanded = false
                            onSelect(character.id)
                        },
                        modifier = Modifier.testTag("qs_character_option_${character.id}")
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApprovedVoiceSection(
    character: CastCharacter?,
    voiceReadiness: VoiceReadiness,
    approvedVoices: List<VoiceProfile>,
    boundVoiceName: String?,
    onAssignVoice: (VoiceProfile) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val isTiger = character?.isTiger == true

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                Icons.Default.RecordVoiceOver,
                contentDescription = null,
                tint = ChamberGold,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = stringResource(R.string.qs_voice_label),
                style = MaterialTheme.typography.titleSmall,
                color = ChamberInk
            )
        }

        // Voice readiness badge
        val (bg, border, label) = when (voiceReadiness) {
            VoiceReadiness.Checking -> Triple(ChamberRaised, ChamberHairline, "Checking approved voice on Big Mac…")
            is VoiceReadiness.Ready -> Triple(
                ChamberReadyContainer,
                ChamberReadyJade,
                "Ready: ${voiceReadiness.voiceName}"
            )

            VoiceReadiness.Unassigned -> Triple(
                ChamberAmberDim,
                ChamberAmber,
                if (isTiger) {
                    stringResource(R.string.qs_tiger_voice_warning)
                } else {
                    "No approved voice assigned. Live Talk stays disabled; text chat remains usable."
                }
            )

            is VoiceReadiness.Unavailable -> Triple(
                ChamberCoralContainer,
                ChamberCoralWarning,
                if (isTiger) {
                    "${stringResource(R.string.qs_tiger_voice_warning)} (${voiceReadiness.reason})"
                } else {
                    "Voice unavailable: ${voiceReadiness.reason} Text chat remains usable."
                }
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(bg)
                .border(1.dp, border, RoundedCornerShape(10.dp))
                .padding(12.dp)
                .testTag("qs_voice_readiness_banner"),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = when (voiceReadiness) {
                    is VoiceReadiness.Ready -> Icons.Default.CheckCircle
                    is VoiceReadiness.Unavailable -> Icons.Default.ErrorOutline
                    else -> Icons.Default.WarningAmber
                },
                contentDescription = null,
                tint = border
            )
            Text(text = label, style = MaterialTheme.typography.bodySmall, color = ChamberInk)
        }

        // For non-Tiger characters (or when Big Mac returns an approved Tiger voice), allow picking from approved saved voices only
        val selectableVoices = if (isTiger) {
            approvedVoices.filter { it.name.contains("tiger", ignoreCase = true) }
        } else {
            approvedVoices
        }

        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { if (selectableVoices.isNotEmpty()) expanded = !expanded }
        ) {
            OutlinedTextField(
                value = boundVoiceName ?: if (selectableVoices.isEmpty()) {
                    if (isTiger) "Exact saved Tiger voice unavailable" else "No approved voices returned"
                } else {
                    "Select approved saved voice"
                },
                onValueChange = {},
                readOnly = true,
                enabled = selectableVoices.isNotEmpty(),
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .menuAnchor()
                    .fillMaxWidth()
                    .testTag("qs_voice_dropdown")
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = ChamberRaised
            ) {
                selectableVoices.forEach { profile ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(profile.name, color = ChamberInk)
                                Text(
                                    "Approved · ${profile.engine}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ChamberMuted
                                )
                            }
                        },
                        onClick = {
                            expanded = false
                            onAssignVoice(profile)
                        },
                        modifier = Modifier.testTag("qs_voice_option_${profile.id}")
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InstalledModelSection(
    installedModels: List<String>,
    selectedModel: String?,
    preloadState: ModelPreloadState,
    onSelectModel: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.Memory, contentDescription = null, tint = ChamberGold, modifier = Modifier.size(18.dp))
                Text(
                    text = stringResource(R.string.qs_model_label),
                    style = MaterialTheme.typography.titleSmall,
                    color = ChamberInk
                )
            }
            PreloadStatusPill(preloadState = preloadState)
        }

        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { if (installedModels.isNotEmpty()) expanded = !expanded }
        ) {
            OutlinedTextField(
                value = selectedModel?.let { ReadableLabelFormatter.formatModelName(it) }
                    ?: if (installedModels.isEmpty()) "No installed local models found" else "Choose installed model",
                onValueChange = {},
                readOnly = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .menuAnchor()
                    .fillMaxWidth()
                    .testTag("qs_model_dropdown")
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = ChamberRaised
            ) {
                installedModels.forEach { rawModel ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    ReadableLabelFormatter.formatModelName(rawModel),
                                    color = ChamberInk
                                )
                                Text(
                                    rawModel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChamberMuted
                                )
                            }
                        },
                        onClick = {
                            expanded = false
                            onSelectModel(rawModel)
                        },
                        modifier = Modifier.testTag("qs_model_option_$rawModel")
                    )
                }
            }
        }

        if (preloadState is ModelPreloadState.Failed) {
            Text(
                text = "Preload failed for ${ReadableLabelFormatter.formatModelName(preloadState.modelName)}: ${preloadState.detail}",
                style = MaterialTheme.typography.bodySmall,
                color = ChamberCoralWarning,
                modifier = Modifier.testTag("qs_preload_failed_detail")
            )
        }
    }
}

@Composable
fun PreloadStatusPill(
    preloadState: ModelPreloadState,
    modifier: Modifier = Modifier
) {
    val (bg, textColor, text) = when (preloadState) {
        ModelPreloadState.Idle -> Triple(ChamberRaised, ChamberMuted, stringResource(R.string.qs_preload_idle))
        is ModelPreloadState.Loading -> Triple(ChamberAmberDim, ChamberGold, stringResource(R.string.qs_preload_loading))
        is ModelPreloadState.Ready -> Triple(ChamberReadyContainer, ChamberReadyJade, stringResource(R.string.qs_preload_ready))
        is ModelPreloadState.Failed -> Triple(ChamberCoralContainer, ChamberCoralWarning, stringResource(R.string.qs_preload_failed))
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, textColor.copy(alpha = 0.6f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .testTag("model_preload_pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (preloadState is ModelPreloadState.Loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 2.dp,
                color = ChamberGold
            )
        }
        Text(text = text, style = MaterialTheme.typography.labelSmall, color = textColor)
    }
}
