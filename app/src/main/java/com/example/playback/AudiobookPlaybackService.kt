package com.example.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

/**
 * Concrete MediaSessionService entrypoint registered in AndroidManifest.xml.
 * Inherits gapless ExoPlayer + 3-segment [PredictivePlaybackManager] from [TextToSpeechService].
 */
@OptIn(UnstableApi::class)
class AudiobookPlaybackService : TextToSpeechService()
