package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.ActiveScreen
import com.example.ui.AudiobookViewModel
import com.example.ui.components.MiniPlayerBar
import com.example.ui.components.SettingsSheet
import com.example.ui.components.VoiceSelectorSheet
import com.example.ui.screens.FullPlayerScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.MyAudiobookTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyAudiobookApp()
        }
    }
}

@Composable
private fun MyAudiobookApp(
    viewModel: AudiobookViewModel = viewModel()
) {
    val context = LocalContext.current
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val editorState by viewModel.editorState.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val recentDocuments by viewModel.recentDocuments.collectAsStateWithLifecycle()
    val lastPlayedDocument by viewModel.lastPlayedDocument.collectAsStateWithLifecycle()
    val availableVoices by viewModel.availableVoices.collectAsStateWithLifecycle()
    val previewingVoiceId by viewModel.previewingVoiceId.collectAsStateWithLifecycle()
    val isPitchSupported by viewModel.isPitchSupported.collectAsStateWithLifecycle()
    val activeScreen by viewModel.activeScreen.collectAsStateWithLifecycle()
    val showVoiceSheet by viewModel.showVoiceSheet.collectAsStateWithLifecycle()
    val showSettingsSheet by viewModel.showSettingsSheet.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val copiedMessage = stringResource(R.string.msg_text_copied)

    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importDocument(uri)
        }
    }

    val activeEditorVoiceName = remember(
        preferences,
        editorState.draftText,
        availableVoices
    ) {
        viewModel.resolveCurrentEditorVoiceName()
    }

    MyAudiobookTheme(themeMode = preferences.themeMode) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
        ) { _ ->
            Box(modifier = Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = activeScreen,
                    transitionSpec = {
                        if (targetState == ActiveScreen.FULL_PLAYER) {
                            (slideInVertically(tween(240)) { it / 5 } + fadeIn(tween(200)))
                                .togetherWith(fadeOut(tween(160)))
                        } else {
                            fadeIn(tween(200)).togetherWith(
                                slideOutVertically(tween(220)) { it / 5 } + fadeOut(tween(160))
                            )
                        }
                    },
                    label = "screen_transition"
                ) { screen ->
                    when (screen) {
                        ActiveScreen.HOME -> {
                            HomeScreen(
                                editorState = editorState,
                                preferences = preferences,
                                activeVoiceName = activeEditorVoiceName,
                                isPitchSupported = isPitchSupported,
                                lastPlayedDocument = lastPlayedDocument,
                                recentDocuments = recentDocuments,
                                hasMiniPlayer = playbackState.hasActiveDocument,
                                onDraftTitleChange = viewModel::updateDraftTitle,
                                onDraftTextChange = viewModel::updateDraftText,
                                onClearDraft = viewModel::clearDraft,
                                onCopiedNotice = { viewModel.notifyMessage(copiedMessage) },
                                onImportDocumentClick = {
                                    documentPickerLauncher.launch(
                                        arrayOf(
                                            "text/plain",
                                            "application/pdf",
                                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                            "application/epub+zip",
                                            "application/octet-stream"
                                        )
                                    )
                                },
                                onStartListeningClick = {
                                    requestNotificationPermissionIfNeeded()
                                    viewModel.startListeningFromEditor()
                                },
                                onOpenVoiceSheet = viewModel::openVoiceSheet,
                                onSpeedLiveChange = viewModel::updatePlaybackSpeedLive,
                                onSpeedCommit = viewModel::commitPlaybackSpeed,
                                onPitchCommit = viewModel::commitSpeechPitch,
                                onCycleThemeMode = viewModel::cycleThemeMode,
                                onOpenSettings = viewModel::openSettingsSheet,
                                onResumeDocument = { doc ->
                                    requestNotificationPermissionIfNeeded()
                                    viewModel.resumeDocument(doc)
                                },
                                onLoadIntoEditor = viewModel::loadDocumentIntoEditor,
                                onDeleteDocument = viewModel::deleteDocument
                            )
                        }

                        ActiveScreen.FULL_PLAYER -> {
                            FullPlayerScreen(
                                playbackState = playbackState,
                                isPitchSupported = isPitchSupported,
                                onMinimize = viewModel::minimizePlayer,
                                onTogglePlayPause = viewModel::togglePlayPause,
                                onStop = viewModel::stopPlayback,
                                onRewind10s = viewModel::rewind10s,
                                onForward10s = viewModel::forward10s,
                                onSeekToGlobalMs = viewModel::seekToGlobalPositionMs,
                                onJumpToChunk = viewModel::jumpToChunk,
                                onSpeedLiveChange = viewModel::updatePlaybackSpeedLive,
                                onSpeedCommit = viewModel::commitPlaybackSpeed,
                                onPitchCommit = viewModel::commitSpeechPitch,
                                onVolumeChanged = viewModel::setVolume,
                                onOpenVoiceSheet = viewModel::openVoiceSheet
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = activeScreen == ActiveScreen.HOME && playbackState.hasActiveDocument,
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    MiniPlayerBar(
                        playbackState = playbackState,
                        onExpand = viewModel::openFullPlayer,
                        onTogglePlayPause = viewModel::togglePlayPause
                    )
                }
            }

            if (showVoiceSheet) {
                val detectedLang = if (activeScreen == ActiveScreen.FULL_PLAYER && playbackState.hasActiveDocument) {
                    playbackState.activeLanguage
                } else {
                    editorState.detectedScriptLanguage
                }
                VoiceSelectorSheet(
                    preferences = preferences,
                    detectedLanguage = detectedLang,
                    availableVoices = availableVoices,
                    previewingVoiceId = previewingVoiceId,
                    onDismiss = viewModel::closeVoiceSheet,
                    onLanguageModeSelected = viewModel::setLanguageMode,
                    onVoiceSelected = viewModel::selectVoice,
                    onPreviewVoice = viewModel::previewVoice
                )
            }

            if (showSettingsSheet) {
                SettingsSheet(
                    preferences = preferences,
                    documentCount = recentDocuments.size,
                    onDismiss = viewModel::closeSettingsSheet,
                    onThemeModeSelected = viewModel::setThemeMode,
                    onClearHistory = viewModel::clearAllHistory
                )
            }
        }
    }
}
