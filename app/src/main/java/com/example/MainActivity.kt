package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.security.AndroidKeystoreCredentialVault
import com.example.ui.VoiceChamberScreen
import com.example.ui.theme.DexVoxTheme
import com.example.viewmodel.DexVoxViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: DexVoxViewModel by viewModels {
        DexVoxViewModel.Factory(AndroidKeystoreCredentialVault(applicationContext))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        setContent {
            DexVoxTheme {
                val context = LocalContext.current
                val lifecycleOwner = LocalLifecycleOwner.current
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()

                // Strictly release the microphone when the app backgrounds (ON_STOP).
                // Never run background microphone capture.
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_STOP && !isChangingConfigurations) {
                            viewModel.onAppBackgrounded()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                // Request RECORD_AUDIO ONLY when explicitly starting Live Talk (never for Text Chat).
                val micPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) {
                        viewModel.clearMicPermissionDeniedMessage()
                        viewModel.startLiveTalk()
                    } else {
                        viewModel.onMicPermissionDenied()
                    }
                }

                VoiceChamberScreen(
                    state = uiState,
                    onOpenConnection = viewModel::openConnectionSheet,
                    onCloseConnection = viewModel::closeConnectionSheet,
                    onOpenQuickSettings = viewModel::openQuickSettingsSheet,
                    onCloseQuickSettings = viewModel::closeQuickSettingsSheet,
                    onSaveAndConnect = viewModel::saveAndConnect,
                    onReconnect = viewModel::reconnect,
                    onForgetCredentials = viewModel::forgetSavedCredentials,
                    onEnterDemoMode = viewModel::enterDemoMode,
                    onExitDemoMode = viewModel::exitDemoMode,
                    onRefreshCatalog = viewModel::refreshCatalog,
                    onSelectCharacter = viewModel::selectCharacter,
                    onAssignVoice = viewModel::assignApprovedVoice,
                    onSelectModel = viewModel::selectModel,
                    onDraftChange = viewModel::updateDraftText,
                    onSendText = viewModel::sendTextMessage,
                    onRequestStartLiveTalk = {
                        val hasMic = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            viewModel.startLiveTalk()
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onToggleMute = viewModel::toggleMute,
                    onFinishTurn = viewModel::finishTurnNow,
                    onInterrupt = viewModel::interruptSpeaking,
                    onStopLiveTalk = viewModel::stopLiveTalk,
                    onDismissStatusBanner = {
                        viewModel.dismissStatusBanner()
                        viewModel.clearMicPermissionDeniedMessage()
                    }
                )
            }
        }
    }
}
