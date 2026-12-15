package com.example.ui.components

import android.os.Build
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ConnectionState
import com.example.security.HostPairingConfig
import com.example.ui.theme.ChamberAmber
import com.example.ui.theme.ChamberAmberDim
import com.example.ui.theme.ChamberCoralContainer
import com.example.ui.theme.ChamberCoralWarning
import com.example.ui.theme.ChamberGold
import com.example.ui.theme.ChamberGoldInk
import com.example.ui.theme.ChamberHairline
import com.example.ui.theme.ChamberInk
import com.example.ui.theme.ChamberMuted
import com.example.ui.theme.ChamberRaised
import com.example.ui.theme.ChamberReadyContainer
import com.example.ui.theme.ChamberReadyJade
import com.example.ui.theme.ChamberStone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionSetupSheet(
    connectionState: ConnectionState,
    savedConfig: HostPairingConfig?,
    isDemoMode: Boolean,
    onDismiss: () -> Unit,
    onSaveAndConnect: (HostPairingConfig) -> Unit,
    onReconnect: () -> Unit,
    onForgetCredentials: () -> Unit,
    onEnterDemoMode: () -> Unit,
    onExitDemoMode: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current

    var bundleInput by remember { mutableStateOf("") }
    var host by remember(savedConfig) { mutableStateOf(savedConfig?.host.orEmpty()) }
    var portText by remember(savedConfig) { mutableStateOf((savedConfig?.port ?: 4299).toString()) }
    var fingerprint by remember(savedConfig) { mutableStateOf(savedConfig?.hostFingerprint.orEmpty()) }
    var deviceId by remember(savedConfig) { mutableStateOf(savedConfig?.deviceId.orEmpty()) }
    var deviceName by remember(savedConfig) {
        mutableStateOf(savedConfig?.deviceName ?: Build.MODEL.orEmpty().ifBlank { "Galaxy Device" })
    }
    var deviceToken by remember(savedConfig) { mutableStateOf(savedConfig?.deviceToken.orEmpty()) }
    var validationError by remember { mutableStateOf<String?>(null) }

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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.pairing_title),
                style = MaterialTheme.typography.headlineSmall,
                color = ChamberGold
            )
            Text(
                text = stringResource(R.string.pairing_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = ChamberMuted
            )

            ConnectionDiagnosticCard(
                connectionState = connectionState,
                isDemoMode = isDemoMode
            )

            // Paste pairing bundle section
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ChamberRaised)
                    .border(1.dp, ChamberHairline, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.pairing_paste_bundle_label),
                    style = MaterialTheme.typography.titleSmall,
                    color = ChamberInk
                )
                OutlinedTextField(
                    value = bundleInput,
                    onValueChange = {
                        bundleInput = it
                        validationError = null
                    },
                    placeholder = { Text(stringResource(R.string.pairing_paste_bundle_hint)) },
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pairing_bundle_input")
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            val pasted = clipboard.getText()?.text.orEmpty()
                            if (pasted.isNotBlank()) {
                                bundleInput = pasted
                                HostPairingConfig.parsePairingBundle(pasted).fold(
                                    onSuccess = { parsed ->
                                        host = parsed.host
                                        portText = parsed.port.toString()
                                        fingerprint = parsed.hostFingerprint
                                        deviceId = parsed.deviceId
                                        deviceName = parsed.deviceName
                                        deviceToken = parsed.deviceToken
                                        validationError = null
                                    },
                                    onFailure = { err ->
                                        validationError = err.message
                                    }
                                )
                            } else {
                                validationError = "Clipboard is empty."
                            }
                        },
                        modifier = Modifier.testTag("pairing_paste_clipboard_button")
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null)
                        Spacer(Modifier.padding(horizontal = 4.dp))
                        Text("Paste")
                    }
                    Button(
                        onClick = {
                            HostPairingConfig.parsePairingBundle(bundleInput).fold(
                                onSuccess = { parsed ->
                                    host = parsed.host
                                    portText = parsed.port.toString()
                                    fingerprint = parsed.hostFingerprint
                                    deviceId = parsed.deviceId
                                    deviceName = parsed.deviceName
                                    deviceToken = parsed.deviceToken
                                    validationError = null
                                },
                                onFailure = { err ->
                                    validationError = err.message
                                }
                            )
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ChamberGold,
                            contentColor = ChamberGoldInk
                        ),
                        modifier = Modifier.testTag("pairing_parse_bundle_button")
                    ) {
                        Text(stringResource(R.string.pairing_parse_bundle))
                    }
                }
            }

            // Manual entry fields
            OutlinedTextField(
                value = host,
                onValueChange = { host = it; validationError = null },
                label = { Text(stringResource(R.string.pairing_host_label)) },
                placeholder = { Text("100.x.y.z") },
                singleLine = true,
                supportingText = if (host.isNotBlank()) {
                    {
                        val isPrivate = HostPairingConfig.isTailscaleOrPrivateHost(host)
                        Text(
                            text = if (isPrivate) {
                                "Private Tailscale / WireGuard / LAN route"
                            } else {
                                "Warning: non-private address. Prefer Big Mac's Tailscale or WireGuard IP."
                            },
                            color = if (isPrivate) ChamberReadyJade else ChamberAmber
                        )
                    }
                } else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pairing_host_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter(Char::isDigit); validationError = null },
                    label = { Text(stringResource(R.string.pairing_port_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(0.4f)
                        .testTag("pairing_port_input")
                )
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it; validationError = null },
                    label = { Text(stringResource(R.string.pairing_device_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(0.6f)
                        .testTag("pairing_device_name_input")
                )
            }

            OutlinedTextField(
                value = fingerprint,
                onValueChange = { fingerprint = it; validationError = null },
                label = { Text(stringResource(R.string.pairing_pin_label)) },
                placeholder = { Text("sha256/...") },
                singleLine = true,
                textStyle = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pairing_pin_input")
            )

            OutlinedTextField(
                value = deviceToken,
                onValueChange = { deviceToken = it; validationError = null },
                label = { Text(stringResource(R.string.pairing_token_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                supportingText = {
                    Text("Encrypted on-device via Android Keystore. Never logged or backed up.")
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pairing_token_input")
            )

            if (validationError != null) {
                Text(
                    text = validationError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = ChamberCoralWarning,
                    modifier = Modifier.testTag("pairing_validation_error")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        val port = portText.toIntOrNull() ?: -1
                        runCatching {
                            HostPairingConfig.validateAndBuild(
                                host = host,
                                port = port,
                                fingerprint = fingerprint,
                                deviceId = deviceId,
                                deviceName = deviceName,
                                token = deviceToken
                            )
                        }.fold(
                            onSuccess = { valid ->
                                validationError = null
                                onSaveAndConnect(valid)
                            },
                            onFailure = { err ->
                                validationError = err.message
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ChamberGold,
                        contentColor = ChamberGoldInk
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("pairing_connect_button")
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text(stringResource(R.string.pairing_save_connect))
                }

                if (savedConfig != null) {
                    OutlinedButton(
                        onClick = onReconnect,
                        modifier = Modifier.testTag("pairing_reconnect_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.padding(horizontal = 3.dp))
                        Text(stringResource(R.string.pairing_reconnect))
                    }
                }
            }

            if (savedConfig != null) {
                TextButton(
                    onClick = onForgetCredentials,
                    modifier = Modifier.testTag("pairing_forget_button")
                ) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = ChamberCoralWarning
                    )
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text(
                        text = stringResource(R.string.pairing_forget_device),
                        color = ChamberCoralWarning
                    )
                }
            }

            HorizontalDivider(color = ChamberHairline)

            // Explicitly separated Demo Mode block
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ChamberAmberDim.copy(alpha = 0.55f))
                    .border(1.dp, ChamberAmber.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Science, contentDescription = null, tint = ChamberAmber)
                    Text(
                        text = "Offline Demo Mode (Simulated)",
                        style = MaterialTheme.typography.titleSmall,
                        color = ChamberGold
                    )
                }
                Text(
                    text = "Preview Voice Chamber locally without reaching Big Mac. Demo Mode is always visibly labeled and never reported as a real Big Mac connection.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ChamberMuted
                )
                if (isDemoMode) {
                    OutlinedButton(
                        onClick = onExitDemoMode,
                        modifier = Modifier.testTag("sheet_exit_demo_button")
                    ) {
                        Text(stringResource(R.string.demo_mode_exit))
                    }
                } else {
                    OutlinedButton(
                        onClick = onEnterDemoMode,
                        modifier = Modifier.testTag("sheet_enter_demo_button")
                    ) {
                        Text(stringResource(R.string.demo_mode_enter))
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ConnectionDiagnosticCard(
    connectionState: ConnectionState,
    isDemoMode: Boolean
) {
    if (isDemoMode) {
        DiagnosticBox(
            bg = ChamberAmberDim,
            border = ChamberAmber,
            icon = { Icon(Icons.Default.Science, contentDescription = null, tint = ChamberAmber) },
            title = "Offline Demo Active",
            body = "Not connected to Big Mac. Enter your Big Mac pairing bundle below to switch to a verified live connection."
        )
        return
    }

    when (connectionState) {
        ConnectionState.Disconnected -> DiagnosticBox(
            bg = ChamberRaised,
            border = ChamberHairline,
            icon = { Icon(Icons.Default.Key, contentDescription = null, tint = ChamberMuted) },
            title = stringResource(R.string.conn_disconnected),
            body = "Run dex_vox_bridge.py pair on Big Mac and paste the bundle here."
        )

        ConnectionState.Connecting -> DiagnosticBox(
            bg = ChamberRaised,
            border = ChamberGold,
            icon = { Icon(Icons.Default.Lock, contentDescription = null, tint = ChamberGold) },
            title = stringResource(R.string.conn_connecting),
            body = "Checking Big Mac TLS SPKI host pin and device credential…"
        )

        is ConnectionState.Connected -> DiagnosticBox(
            bg = ChamberReadyContainer,
            border = ChamberReadyJade,
            icon = { Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ChamberReadyJade) },
            title = "Verified Big Mac (${connectionState.hostLabel})",
            body = "Protocol ${connectionState.identity.protocol}" +
                (connectionState.identity.build?.let { " · Build ${it.take(8)}" } ?: "") +
                "\n${connectionState.readiness.summaryLine()}"
        )

        is ConnectionState.Unreachable -> DiagnosticBox(
            bg = ChamberCoralContainer,
            border = ChamberCoralWarning,
            icon = { Icon(Icons.Default.WifiOff, contentDescription = null, tint = ChamberCoralWarning) },
            title = stringResource(R.string.conn_unreachable),
            body = "${connectionState.hostLabel}: ${connectionState.detail}"
        )

        is ConnectionState.WrongHostIdentity -> DiagnosticBox(
            bg = ChamberCoralContainer,
            border = ChamberCoralWarning,
            icon = { Icon(Icons.Default.GppBad, contentDescription = null, tint = ChamberCoralWarning) },
            title = stringResource(R.string.conn_wrong_identity),
            body = "Connection blocked before sending device credentials.\nExpected: ${connectionState.expectedPin}\nObserved: ${connectionState.observedPin}"
        )

        is ConnectionState.Unpaired -> DiagnosticBox(
            bg = ChamberCoralContainer,
            border = ChamberCoralWarning,
            icon = { Icon(Icons.Default.Key, contentDescription = null, tint = ChamberCoralWarning) },
            title = stringResource(R.string.conn_unpaired),
            body = "${connectionState.detail} Mint a new token on Big Mac with dex_vox_bridge.py pair."
        )

        is ConnectionState.BackendNotReady -> DiagnosticBox(
            bg = ChamberAmberDim,
            border = ChamberAmber,
            icon = { Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = ChamberAmber) },
            title = stringResource(R.string.conn_backend_not_ready),
            body = connectionState.detail +
                (connectionState.readiness?.let { "\n${it.summaryLine()}" } ?: "")
        )
    }
}

@Composable
private fun DiagnosticBox(
    bg: androidx.compose.ui.graphics.Color,
    border: androidx.compose.ui.graphics.Color,
    icon: @Composable () -> Unit,
    title: String,
    body: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .padding(14.dp)
            .testTag("connection_diagnostic_card"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        icon()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = ChamberInk)
            Text(text = body, style = MaterialTheme.typography.bodySmall, color = ChamberMuted)
        }
    }
}
