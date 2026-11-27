package com.example.ui.screens

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.example.R
import com.example.data.DocumentEntity
import com.example.domain.DetectedLanguage
import com.example.domain.LanguageMode
import com.example.domain.PlaybackConstants
import com.example.domain.SourceType
import com.example.domain.TextProcessor
import com.example.domain.ThemeMode
import com.example.domain.UserPreferences
import com.example.ui.HomeEditorState
import com.example.ui.components.NeuButton
import com.example.ui.components.NeuCard
import com.example.ui.components.NeuIconButton
import com.example.ui.components.NeuTickSlider
import com.example.ui.theme.DevanagariReadingFamily
import com.example.ui.theme.LocalNeuColors
import com.example.ui.theme.TabularTimerStyle
import com.example.ui.theme.UiSansFamily

@Composable
fun HomeScreen(
    editorState: HomeEditorState,
    preferences: UserPreferences,
    activeVoiceName: String,
    isPitchSupported: Boolean,
    lastPlayedDocument: DocumentEntity?,
    recentDocuments: List<DocumentEntity>,
    hasMiniPlayer: Boolean,
    onDraftTitleChange: (String) -> Unit,
    onDraftTextChange: (String) -> Unit,
    onClearDraft: () -> Unit,
    onCopiedNotice: () -> Unit,
    onImportDocumentClick: () -> Unit,
    onStartListeningClick: () -> Unit,
    onOpenVoiceSheet: () -> Unit,
    onSpeedLiveChange: (Float) -> Unit,
    onSpeedCommit: (Float) -> Unit,
    onPitchCommit: (Float) -> Unit,
    onCycleThemeMode: () -> Unit,
    onOpenSettings: () -> Unit,
    onResumeDocument: (DocumentEntity) -> Unit,
    onLoadIntoEditor: (DocumentEntity) -> Unit,
    onDeleteDocument: (DocumentEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val bottomPadding = if (hasMiniPlayer) 108.dp else 28.dp

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        HomeHeader(
            themeMode = preferences.themeMode,
            onCycleThemeMode = onCycleThemeMode,
            onOpenSettings = onOpenSettings
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .weight(1f)
        ) {
            val isExpandedLayout = maxWidth >= 780.dp

            if (isExpandedLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1.2f)
                            .fillMaxSize(),
                        contentPadding = PaddingValues(top = 6.dp, bottom = bottomPadding),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        item {
                            HomeMainControls(
                                editorState = editorState,
                                preferences = preferences,
                                activeVoiceName = activeVoiceName,
                                isPitchSupported = isPitchSupported,
                                onDraftTitleChange = onDraftTitleChange,
                                onDraftTextChange = onDraftTextChange,
                                onClearDraft = onClearDraft,
                                onCopiedNotice = onCopiedNotice,
                                onImportDocumentClick = onImportDocumentClick,
                                onStartListeningClick = onStartListeningClick,
                                onOpenVoiceSheet = onOpenVoiceSheet,
                                onSpeedLiveChange = onSpeedLiveChange,
                                onSpeedCommit = onSpeedCommit,
                                onPitchCommit = onPitchCommit
                            )
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .weight(0.9f)
                            .fillMaxSize(),
                        contentPadding = PaddingValues(top = 6.dp, bottom = bottomPadding),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (lastPlayedDocument != null) {
                            item {
                                ContinueListeningCard(
                                    document = lastPlayedDocument,
                                    onResume = { onResumeDocument(lastPlayedDocument) }
                                )
                            }
                        }
                        if (recentDocuments.isNotEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.label_recent_documents),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                            }
                            items(recentDocuments, key = { it.id }) { doc ->
                                RecentDocumentCard(
                                    document = doc,
                                    onResume = { onResumeDocument(doc) },
                                    onLoadIntoEditor = { onLoadIntoEditor(doc) },
                                    onDelete = { onDeleteDocument(doc) }
                                )
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 640.dp),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 6.dp,
                            bottom = bottomPadding
                        ),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        item {
                            HomeMainControls(
                                editorState = editorState,
                                preferences = preferences,
                                activeVoiceName = activeVoiceName,
                                isPitchSupported = isPitchSupported,
                                onDraftTitleChange = onDraftTitleChange,
                                onDraftTextChange = onDraftTextChange,
                                onClearDraft = onClearDraft,
                                onCopiedNotice = onCopiedNotice,
                                onImportDocumentClick = onImportDocumentClick,
                                onStartListeningClick = onStartListeningClick,
                                onOpenVoiceSheet = onOpenVoiceSheet,
                                onSpeedLiveChange = onSpeedLiveChange,
                                onSpeedCommit = onSpeedCommit,
                                onPitchCommit = onPitchCommit
                            )
                        }

                        if (lastPlayedDocument != null) {
                            item {
                                ContinueListeningCard(
                                    document = lastPlayedDocument,
                                    onResume = { onResumeDocument(lastPlayedDocument) }
                                )
                            }
                        }

                        if (recentDocuments.isNotEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.label_recent_documents),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                            }
                            items(recentDocuments, key = { it.id }) { doc ->
                                RecentDocumentCard(
                                    document = doc,
                                    onResume = { onResumeDocument(doc) },
                                    onLoadIntoEditor = { onLoadIntoEditor(doc) },
                                    onDelete = { onDeleteDocument(doc) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHeader(
    themeMode: ThemeMode,
    onCycleThemeMode: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val themeIcon = when (themeMode) {
        ThemeMode.LIGHT -> Icons.Rounded.LightMode
        ThemeMode.DARK -> Icons.Rounded.DarkMode
        ThemeMode.SYSTEM -> Icons.Rounded.SettingsBrightness
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NeuIconButton(
                onClick = onCycleThemeMode,
                size = 44.dp,
                modifier = Modifier.testTag("theme_toggle_button")
            ) {
                Icon(
                    imageVector = themeIcon,
                    contentDescription = stringResource(R.string.action_toggle_theme),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
            NeuIconButton(
                onClick = onOpenSettings,
                size = 44.dp,
                modifier = Modifier.testTag("settings_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = stringResource(R.string.action_settings),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun HomeMainControls(
    editorState: HomeEditorState,
    preferences: UserPreferences,
    activeVoiceName: String,
    isPitchSupported: Boolean,
    onDraftTitleChange: (String) -> Unit,
    onDraftTextChange: (String) -> Unit,
    onClearDraft: () -> Unit,
    onCopiedNotice: () -> Unit,
    onImportDocumentClick: () -> Unit,
    onStartListeningClick: () -> Unit,
    onOpenVoiceSheet: () -> Unit,
    onSpeedLiveChange: (Float) -> Unit,
    onSpeedCommit: (Float) -> Unit,
    onPitchCommit: (Float) -> Unit
) {
    val neuColors = LocalNeuColors.current
    val clipboard = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    val editorScrollState = rememberScrollState()
    val editorFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    var editorFieldValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = editorState.draftText,
                selection = TextRange(editorState.draftText.length)
            )
        )
    }

    // Keep TextFieldValue synced with external text updates (Import / Clear / Load) without overwriting user typing.
    if (editorFieldValue.text != editorState.draftText) {
        val clampedStart = editorFieldValue.selection.start.coerceIn(0, editorState.draftText.length)
        val clampedEnd = editorFieldValue.selection.end.coerceIn(0, editorState.draftText.length)
        editorFieldValue = TextFieldValue(
            text = editorState.draftText,
            selection = TextRange(clampedStart, clampedEnd)
        )
    }

    val showEditorScrollToBottom by remember {
        derivedStateOf {
            editorScrollState.maxValue > 0 && editorScrollState.value < editorScrollState.maxValue - 12
        }
    }

    val resolvedLanguage = TextProcessor.resolveLanguage(preferences.languageMode, editorState.draftText)
    val usesDevanagari = remember(editorState.draftText) {
        TextProcessor.containsDevanagari(editorState.draftText)
    }

    var localSpeed by remember(preferences.playbackSpeed) {
        mutableFloatStateOf(preferences.playbackSpeed)
    }
    var localPitch by remember(preferences.speechPitch) {
        mutableFloatStateOf(preferences.speechPitch)
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Text Editor Card
        NeuCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                // Top bar: Import + Copy + Clear
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val importShape = RoundedCornerShape(10.dp)
                    Box(
                        modifier = Modifier
                            .height(40.dp)
                            .clip(importShape)
                            .background(neuColors.trackBackground, importShape)
                            .border(2.dp, neuColors.border, importShape)
                            .clickable(
                                enabled = !editorState.isImporting,
                                onClick = onImportDocumentClick
                            )
                            .testTag("import_document_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (editorState.isImporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.FileOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (editorState.isImporting) {
                                    stringResource(R.string.msg_importing_file)
                                } else {
                                    stringResource(R.string.action_import_document)
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                if (editorState.draftText.isNotEmpty()) {
                                    clipboard.setText(AnnotatedString(editorState.draftText))
                                    onCopiedNotice()
                                }
                            },
                            enabled = editorState.draftText.isNotEmpty(),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("copy_text_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.action_copy_text),
                                tint = if (editorState.draftText.isNotEmpty()) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    neuColors.mutedInk.copy(alpha = 0.4f)
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        IconButton(
                            onClick = onClearDraft,
                            enabled = editorState.draftText.isNotEmpty() || editorState.draftTitle.isNotEmpty(),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("clear_text_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Clear,
                                contentDescription = stringResource(R.string.action_clear_text),
                                tint = if (editorState.draftText.isNotEmpty() || editorState.draftTitle.isNotEmpty()) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    neuColors.mutedInk.copy(alpha = 0.4f)
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Optional Document Title
                BasicTextField(
                    value = editorState.draftTitle,
                    onValueChange = onDraftTitleChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("document_title_input"),
                    decorationBox = { innerTextField ->
                        Box(modifier = Modifier.fillMaxWidth()) {
                            if (editorState.draftTitle.isEmpty()) {
                                Text(
                                    text = "Title",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = neuColors.mutedInk
                                )
                            }
                            innerTextField()
                        }
                    }
                )

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(thickness = 2.dp, color = neuColors.border.copy(alpha = 0.16f))
                Spacer(modifier = Modifier.height(10.dp))

                // Spacious scrollable text editor with floating Neubrutalist scroll-to-bottom button
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(216.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(editorScrollState)
                            .padding(bottom = 52.dp)
                    ) {
                        BasicTextField(
                            value = editorFieldValue,
                            onValueChange = { updated ->
                                editorFieldValue = updated
                                if (updated.text != editorState.draftText) {
                                    onDraftTextChange(updated.text)
                                }
                            },
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                fontFamily = if (usesDevanagari) DevanagariReadingFamily else UiSansFamily,
                                fontSize = 16.sp,
                                lineHeight = 25.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 164.dp)
                                .focusRequester(editorFocusRequester)
                                .testTag("text_input_area"),
                            decorationBox = { innerTextField ->
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    if (editorFieldValue.text.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.label_editor_placeholder),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = neuColors.mutedInk
                                        )
                                    }
                                    innerTextField()
                                }
                            }
                        )
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = showEditorScrollToBottom,
                        enter = fadeIn() + scaleIn(initialScale = 0.85f),
                        exit = fadeOut() + scaleOut(targetScale = 0.85f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 2.dp, bottom = 2.dp)
                    ) {
                        NeuIconButton(
                            onClick = {
                                val endOffset = editorFieldValue.text.length
                                editorFieldValue = editorFieldValue.copy(
                                    selection = TextRange(endOffset)
                                )
                                editorFocusRequester.requestFocus()
                                keyboardController?.show()
                                coroutineScope.launch {
                                    editorScrollState.animateScrollTo(editorScrollState.maxValue)
                                }
                            },
                            size = 48.dp,
                            cornerRadius = 10.dp,
                            shadowOffset = 2.dp,
                            backgroundColor = MaterialTheme.colorScheme.primary,
                            borderColor = neuColors.border,
                            shadowColor = neuColors.primaryShadow,
                            modifier = Modifier.testTag("editor_scroll_to_bottom_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowDownward,
                                contentDescription = stringResource(R.string.action_scroll_to_bottom),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        // Language & Voice Selectors
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            NeuCard(
                onClick = onOpenVoiceSheet,
                shadowOffset = 2.5.dp,
                modifier = Modifier
                    .weight(0.42f)
                    .testTag("home_language_chip")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Language,
                        contentDescription = stringResource(R.string.label_language),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when (preferences.languageMode) {
                            LanguageMode.AUTO -> resolvedLanguage.displayName
                            LanguageMode.HINDI -> stringResource(R.string.label_language_hindi)
                            LanguageMode.ENGLISH -> stringResource(R.string.label_language_english)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            NeuCard(
                onClick = onOpenVoiceSheet,
                shadowOffset = 2.5.dp,
                modifier = Modifier
                    .weight(0.58f)
                    .testTag("home_voice_chip")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RecordVoiceOver,
                        contentDescription = stringResource(R.string.label_voice),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = activeVoiceName,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Speed (0.5x–4.0x) & Pitch Sliders Card
        NeuCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NeuTickSlider(
                    label = stringResource(R.string.label_speed),
                    value = localSpeed,
                    valueRange = PlaybackConstants.MIN_SPEED..PlaybackConstants.MAX_SPEED,
                    step = PlaybackConstants.SPEED_STEP,
                    majorTickStep = 0.5f,
                    minorTickStep = 0.25f,
                    formattedValue = TextProcessor.formatSpeed(localSpeed),
                    defaultValue = PlaybackConstants.DEFAULT_SPEED,
                    onValueChange = { updated ->
                        localSpeed = updated
                        onSpeedLiveChange(updated)
                    },
                    onValueChangeFinished = { finalSpeed ->
                        localSpeed = finalSpeed
                        onSpeedCommit(finalSpeed)
                    },
                    sliderTestTag = "home_speed_slider"
                )

                NeuTickSlider(
                    label = stringResource(R.string.label_pitch),
                    value = localPitch,
                    valueRange = PlaybackConstants.MIN_PITCH..PlaybackConstants.MAX_PITCH,
                    step = PlaybackConstants.PITCH_STEP,
                    majorTickStep = 0.5f,
                    minorTickStep = 0.1f,
                    formattedValue = TextProcessor.formatPitch(localPitch),
                    defaultValue = PlaybackConstants.DEFAULT_PITCH,
                    enabled = isPitchSupported,
                    onValueChange = { updated ->
                        localPitch = updated
                    },
                    onValueChangeFinished = { finalPitch ->
                        localPitch = finalPitch
                        onPitchCommit(finalPitch)
                    },
                    sliderTestTag = "home_pitch_slider"
                )
            }
        }

        // Yellow Primary Start Listening CTA
        NeuButton(
            onClick = onStartListeningClick,
            enabled = editorState.draftText.isNotBlank() && !editorState.isImporting,
            backgroundColor = MaterialTheme.colorScheme.primary,
            shadowColor = neuColors.primaryShadow,
            shadowOffset = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .testTag("start_listening_button")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.action_start_listening),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    }
}

@Composable
private fun ContinueListeningCard(
    document: DocumentEntity,
    onResume: () -> Unit
) {
    val neuColors = LocalNeuColors.current
    val lang = DetectedLanguage.fromCode(document.detectedLanguage)
    val source = SourceType.fromCode(document.sourceType)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.label_continue_listening),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )

        NeuCard(
            onClick = onResume,
            backgroundColor = neuColors.activePassageHighlight,
            shadowOffset = 3.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("continue_listening_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = document.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${TextProcessor.formatDuration(document.lastGlobalPositionMs)} / ${
                                TextProcessor.formatDuration(document.estimatedTotalDurationMs)
                            } · ${source.label} · ${lang.displayName}",
                            style = TabularTimerStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .border(2.dp, neuColors.border, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.action_play),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(neuColors.trackBackground)
                        .border(1.5.dp, neuColors.border, RoundedCornerShape(4.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(document.progressFraction.coerceIn(0f, 1f))
                            .height(8.dp)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentDocumentCard(
    document: DocumentEntity,
    onResume: () -> Unit,
    onLoadIntoEditor: () -> Unit,
    onDelete: () -> Unit
) {
    val lang = DetectedLanguage.fromCode(document.detectedLanguage)
    val source = SourceType.fromCode(document.sourceType)

    NeuCard(
        onClick = onResume,
        shadowOffset = 2.5.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("recent_document_card_${document.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = document.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${TextProcessor.formatDuration(document.lastGlobalPositionMs)} / ${
                        TextProcessor.formatDuration(document.estimatedTotalDurationMs)
                    } · ${source.label} · ${lang.displayName}",
                    style = TabularTimerStyle.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onLoadIntoEditor,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("edit_recent_doc_${document.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.EditNote,
                    contentDescription = "Edit",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("delete_recent_doc_${document.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(R.string.action_delete_document),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
