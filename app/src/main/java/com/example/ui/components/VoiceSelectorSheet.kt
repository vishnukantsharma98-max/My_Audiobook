package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.DetectedLanguage
import com.example.domain.LanguageMode
import com.example.domain.TtsVoiceOption
import com.example.domain.UserPreferences
import com.example.ui.theme.LocalNeuColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceSelectorSheet(
    preferences: UserPreferences,
    detectedLanguage: DetectedLanguage,
    availableVoices: List<TtsVoiceOption>,
    previewingVoiceId: String?,
    onDismiss: () -> Unit,
    onLanguageModeSelected: (LanguageMode) -> Unit,
    onVoiceSelected: (TtsVoiceOption) -> Unit,
    onPreviewVoice: (TtsVoiceOption) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val neuColors = LocalNeuColors.current

    val initialTab = when (preferences.languageMode) {
        LanguageMode.HINDI -> DetectedLanguage.HINDI
        LanguageMode.ENGLISH -> DetectedLanguage.ENGLISH
        LanguageMode.AUTO -> detectedLanguage
    }
    var browsingLanguage by remember(initialTab) { mutableStateOf(initialTab) }

    val filteredVoices = remember(availableVoices, browsingLanguage) {
        availableVoices.filter { it.languageCode == browsingLanguage.code }
    }
    val selectedVoiceId = if (browsingLanguage == DetectedLanguage.HINDI) {
        preferences.selectedHindiVoiceId
    } else {
        preferences.selectedEnglishVoiceId
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = stringResource(R.string.label_voice),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Language Mode Selector (Auto / हिन्दी / English)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val modes = listOf(
                    LanguageMode.AUTO to stringResource(R.string.label_language_auto),
                    LanguageMode.HINDI to stringResource(R.string.label_language_hindi),
                    LanguageMode.ENGLISH to stringResource(R.string.label_language_english)
                )
                modes.forEach { (mode, label) ->
                    val selected = preferences.languageMode == mode
                    NeuTogglePill(
                        label = label,
                        selected = selected,
                        onClick = {
                            onLanguageModeSelected(mode)
                            browsingLanguage = when (mode) {
                                LanguageMode.HINDI -> DetectedLanguage.HINDI
                                LanguageMode.ENGLISH -> DetectedLanguage.ENGLISH
                                LanguageMode.AUTO -> detectedLanguage
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("language_mode_${mode.key}")
                    )
                }
            }

            if (preferences.languageMode == LanguageMode.AUTO) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(DetectedLanguage.HINDI, DetectedLanguage.ENGLISH).forEach { lang ->
                        NeuTogglePill(
                            label = lang.displayName,
                            selected = browsingLanguage == lang,
                            onClick = { browsingLanguage = lang },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("browse_voices_${lang.code}")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (filteredVoices.isEmpty()) {
                NeuCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.label_voices_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 2.dp)
                ) {
                    items(filteredVoices, key = { it.id }) { voice ->
                        val isSelected = selectedVoiceId == voice.id ||
                            (selectedVoiceId == null && voice == filteredVoices.first())
                        val isPreviewing = previewingVoiceId == voice.id

                        NeuCard(
                            onClick = { onVoiceSelected(voice) },
                            backgroundColor = if (isSelected) {
                                neuColors.activePassageHighlight
                            } else {
                                neuColors.cardSurface
                            },
                            shadowOffset = 2.5.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("voice_option_${voice.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = voice.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (isSelected) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    val meta = buildList {
                                        add(voice.qualityLabel)
                                        add(voice.accentLabel)
                                        voice.genderHint?.let { add(it) }
                                        if (voice.isNetworkVoice) add("Online") else add("Local")
                                    }.joinToString(" · ")
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                NeuIconButton(
                                    onClick = { onPreviewVoice(voice) },
                                    size = 44.dp,
                                    backgroundColor = if (isPreviewing) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        neuColors.cardSurface
                                    },
                                    shadowOffset = 2.dp,
                                    modifier = Modifier.testTag("preview_voice_${voice.id}")
                                ) {
                                    Icon(
                                        imageVector = if (isPreviewing) {
                                            Icons.Rounded.Stop
                                        } else {
                                            Icons.Rounded.VolumeUp
                                        },
                                        contentDescription = stringResource(R.string.action_preview_voice),
                                        tint = if (isPreviewing) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NeuTogglePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val neuColors = LocalNeuColors.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.primary else neuColors.cardSurface,
                shape
            )
            .border(2.dp, neuColors.border, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
    }
}
