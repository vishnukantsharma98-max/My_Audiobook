package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.PlaybackConstants
import com.example.domain.PlaybackStatus
import com.example.domain.PlaybackUiState
import com.example.domain.TextChunk
import com.example.domain.TextProcessor
import com.example.ui.components.NeuButton
import com.example.ui.components.NeuCard
import com.example.ui.components.NeuIconButton
import com.example.ui.components.NeuProgressScrubber
import com.example.ui.components.NeuTickSlider
import com.example.ui.theme.DevanagariReadingFamily
import com.example.ui.theme.LocalNeuColors
import com.example.ui.theme.TabularTimerStyle
import com.example.ui.theme.UiSansFamily
import kotlinx.coroutines.launch

@Composable
fun FullPlayerScreen(
    playbackState: PlaybackUiState,
    isPitchSupported: Boolean,
    onMinimize: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
    onRewind10s: () -> Unit,
    onForward10s: () -> Unit,
    onSeekToGlobalMs: (Long) -> Unit,
    onJumpToChunk: (Int) -> Unit,
    onSpeedLiveChange: (Float) -> Unit,
    onSpeedCommit: (Float) -> Unit,
    onPitchCommit: (Float) -> Unit,
    onVolumeChanged: (Float) -> Unit,
    onOpenVoiceSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onMinimize)

    val neuColors = LocalNeuColors.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubbingFraction by remember { mutableFloatStateOf(0f) }
    var showVolumeSlider by remember { mutableStateOf(false) }

    var localSpeed by remember(playbackState.playbackSpeed) {
        mutableFloatStateOf(playbackState.playbackSpeed)
    }
    var localPitch by remember(playbackState.speechPitch) {
        mutableFloatStateOf(playbackState.speechPitch)
    }

    val isActiveItemVisible by remember(playbackState.activeChunkIndex) {
        derivedStateOf {
            listState.layoutInfo.visibleItemsInfo.any { it.index == playbackState.activeChunkIndex }
        }
    }

    LaunchedEffect(playbackState.activeChunkIndex, playbackState.documentId) {
        val targetIdx = playbackState.activeChunkIndex
        if (targetIdx in playbackState.chunks.indices) {
            listState.animateScrollToItem(
                index = targetIdx,
                scrollOffset = -100
            )
        }
    }

    val statusText = when (playbackState.playbackStatus) {
        PlaybackStatus.PLAYING -> stringResource(R.string.label_status_playing)
        PlaybackStatus.PAUSED -> stringResource(R.string.label_status_paused)
        PlaybackStatus.PREPARING -> stringResource(R.string.label_status_preparing)
        PlaybackStatus.ENDED -> stringResource(R.string.label_status_ended)
        PlaybackStatus.ERROR -> stringResource(R.string.label_status_error)
        PlaybackStatus.IDLE -> stringResource(R.string.label_status_ready)
    }

    val displayedProgress = if (isScrubbing) {
        scrubbingFraction
    } else {
        playbackState.progressFraction.coerceIn(0f, 1f)
    }
    val displayedCurrentMs = if (isScrubbing) {
        (scrubbingFraction * playbackState.totalDurationMs).toLong()
    } else {
        playbackState.currentTimeMs
    }
    val displayedRemainingMs = (playbackState.totalDurationMs - displayedCurrentMs).coerceAtLeast(0L)
    val displayedPercent = (displayedProgress * 100f).toInt().coerceIn(0, 100)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        // Minimal Neubrutalist Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NeuIconButton(
                onClick = onMinimize,
                size = 44.dp,
                modifier = Modifier.testTag("minimize_player_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.action_close_player),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(24.dp)
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = playbackState.documentTitle.ifBlank {
                        stringResource(R.string.label_document_title_placeholder)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "$statusText · ${playbackState.activeLanguage.displayName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            NeuIconButton(
                onClick = onOpenVoiceSheet,
                size = 44.dp,
                modifier = Modifier.testTag("player_voice_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.RecordVoiceOver,
                    contentDescription = stringResource(R.string.label_voice),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        AnimatedVisibility(visible = playbackState.errorMessage != null) {
            NeuCard(
                backgroundColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                borderColor = MaterialTheme.colorScheme.error,
                shadowColor = MaterialTheme.colorScheme.error,
                shadowOffset = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                Text(
                    text = playbackState.errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        // LIVE READING TEXT VIEW
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 700.dp)
                    .testTag("live_reading_text_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(
                    items = playbackState.chunks,
                    key = { _, chunk -> chunk.index }
                ) { index, chunk ->
                    LiveReadingPassageItem(
                        chunk = chunk,
                        isActive = index == playbackState.activeChunkIndex,
                        onClick = { onJumpToChunk(index) }
                    )
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = !isActiveItemVisible && playbackState.chunks.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(14.dp)
            ) {
                NeuIconButton(
                    onClick = {
                        coroutineScope.launch {
                            listState.animateScrollToItem(
                                index = playbackState.activeChunkIndex.coerceIn(0, playbackState.chunks.lastIndex),
                                scrollOffset = -100
                            )
                        }
                    },
                    size = 46.dp,
                    backgroundColor = MaterialTheme.colorScheme.primary,
                    shadowColor = neuColors.primaryShadow,
                    modifier = Modifier.testTag("sync_to_active_passage_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = "Scroll to current passage",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // NEUBRUTALIST COMPACT PLAYER DOCK (Progress + Controls + Speed 0.5-4.0x + Pitch)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(neuColors.cardSurface)
        ) {
            HorizontalDivider(thickness = 2.dp, color = neuColors.border)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 660.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    // Draggable Timeline Scrubber
                    NeuProgressScrubber(
                        progress = displayedProgress,
                        onProgressChange = { fraction ->
                            isScrubbing = true
                            scrubbingFraction = fraction
                        },
                        onProgressChangeFinished = { fraction ->
                            isScrubbing = false
                            onSeekToGlobalMs((fraction * playbackState.totalDurationMs).toLong())
                        },
                        testTagName = "player_progress_slider"
                    )

                    // Time Display: 00:45 / 12:30   |   6%   |   -11:45
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${TextProcessor.formatDuration(displayedCurrentMs)} / ${
                                TextProcessor.formatDuration(playbackState.totalDurationMs)
                            }",
                            style = TabularTimerStyle,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("player_time_display")
                        )

                        Text(
                            text = "$displayedPercent%",
                            style = TabularTimerStyle,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Text(
                            text = "-${TextProcessor.formatDuration(displayedRemainingMs)}",
                            style = TabularTimerStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("player_remaining_time")
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Main Transport Row: Stop | -10s | Yellow Play/Pause | +10s | Volume
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NeuIconButton(
                            onClick = onStop,
                            size = 46.dp,
                            modifier = Modifier.testTag("player_stop_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = stringResource(R.string.action_stop),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        NeuIconButton(
                            onClick = onRewind10s,
                            size = 50.dp,
                            modifier = Modifier.testTag("player_rewind_10s_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Replay10,
                                contentDescription = stringResource(R.string.action_rewind_10s),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        NeuButton(
                            onClick = onTogglePlayPause,
                            backgroundColor = MaterialTheme.colorScheme.primary,
                            shadowColor = neuColors.primaryShadow,
                            cornerRadius = 14.dp,
                            shadowOffset = 3.5.dp,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("player_play_pause_button")
                        ) {
                            if (playbackState.isPreparing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(26.dp),
                                    strokeWidth = 3.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = if (playbackState.isPlaying) {
                                        Icons.Rounded.Pause
                                    } else {
                                        Icons.Rounded.PlayArrow
                                    },
                                    contentDescription = if (playbackState.isPlaying) {
                                        stringResource(R.string.action_pause)
                                    } else {
                                        stringResource(R.string.action_play)
                                    },
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }

                        NeuIconButton(
                            onClick = onForward10s,
                            size = 50.dp,
                            modifier = Modifier.testTag("player_forward_10s_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Forward10,
                                contentDescription = stringResource(R.string.action_forward_10s),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        NeuIconButton(
                            onClick = { showVolumeSlider = !showVolumeSlider },
                            size = 46.dp,
                            backgroundColor = if (showVolumeSlider) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                neuColors.cardSurface
                            },
                            modifier = Modifier.testTag("player_volume_toggle_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VolumeUp,
                                contentDescription = stringResource(R.string.label_volume),
                                tint = if (showVolumeSlider) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    // Expandable Volume Slider
                    AnimatedVisibility(visible = showVolumeSlider) {
                        NeuTickSlider(
                            label = stringResource(R.string.label_volume),
                            value = playbackState.playerVolume,
                            valueRange = 0f..1f,
                            step = 0.05f,
                            majorTickStep = 0.25f,
                            minorTickStep = 0.1f,
                            formattedValue = "${(playbackState.playerVolume * 100f).toInt()}%",
                            onValueChange = onVolumeChanged,
                            onValueChangeFinished = onVolumeChanged,
                            sliderTestTag = "player_volume_slider",
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Speed Slider (0.5x – 4.0x)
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
                        sliderTestTag = "player_speed_slider"
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    // Pitch Slider (0.5x – 2.0x)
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
                        sliderTestTag = "player_pitch_slider"
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveReadingPassageItem(
    chunk: TextChunk,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val neuColors = LocalNeuColors.current
    val usesDevanagari = remember(chunk.text) {
        TextProcessor.containsDevanagari(chunk.text)
    }
    val shape = RoundedCornerShape(12.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                if (isActive) neuColors.activePassageHighlight else Color.Transparent,
                shape
            )
            .then(
                if (isActive) Modifier.border(2.dp, neuColors.border, shape) else Modifier
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp)
            .testTag("reading_passage_${chunk.index}")
    ) {
        Text(
            text = chunk.text,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontFamily = if (usesDevanagari) DevanagariReadingFamily else UiSansFamily,
                fontSize = if (isActive) 18.sp else 17.sp,
                lineHeight = 28.sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (isActive) {
                MaterialTheme.colorScheme.onBackground
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}
