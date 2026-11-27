package com.example.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.MainActivity
import com.example.domain.PlaybackConstants
import kotlinx.coroutines.flow.StateFlow

/**
 * Foreground Media3 Text-to-Speech playback service that owns both:
 * 1. An [ExoPlayer] configured for gapless queued audio playback, audio focus, and wake locks.
 * 2. A [PredictivePlaybackManager] backed by a [java.util.concurrent.PriorityBlockingQueue] that
 *    maintains a buffer of the next 3+ audio segments in a background coroutine before the current
 *    segment finishes playing.
 */
@OptIn(UnstableApi::class)
open class TextToSpeechService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private var predictivePlaybackManager: PredictivePlaybackManager? = null
    protected lateinit var coordinator: AudiobookPlaybackCoordinator
        private set

    val predictiveBufferState: StateFlow<PredictiveBufferState>?
        get() = predictivePlaybackManager?.bufferState

    override fun onCreate() {
        super.onCreate()
        coordinator = AudiobookPlaybackCoordinator.getInstance(this)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(PlaybackConstants.SEEK_INCREMENT_MS)
            .setSeekForwardIncrementMs(PlaybackConstants.SEEK_INCREMENT_MS)
            .build()

        val manager = PredictivePlaybackManager(
            synthesizer = { _, chunk, maxCacheBytes ->
                coordinator.synthesizeSegmentForPredictiveBuffer(chunk, maxCacheBytes)
            },
            defaultBufferSize = PredictivePlaybackManager.DEFAULT_BUFFER_SIZE
        )

        exoPlayer = player
        predictivePlaybackManager = manager
        coordinator.attachServicePlayer(player, manager)

        val audiobookForwardingPlayer = object : ForwardingPlayer(player) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_BACK)
                    .add(Player.COMMAND_SEEK_FORWARD)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_PLAY_PAUSE)
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_SEEK_BACK,
                    Player.COMMAND_SEEK_FORWARD,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_PLAY_PAUSE -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun seekBack() {
                coordinator.seekBackward10s()
            }

            override fun seekForward() {
                coordinator.seekForward10s()
            }

            override fun seekToPrevious() {
                coordinator.seekBackward10s()
            }

            override fun seekToPreviousMediaItem() {
                coordinator.seekBackward10s()
            }

            override fun seekToNext() {
                coordinator.seekForward10s()
            }

            override fun seekToNextMediaItem() {
                coordinator.seekForward10s()
            }

            override fun play() {
                coordinator.play()
            }

            override fun pause() {
                coordinator.pause()
            }
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, audiobookForwardingPlayer)
            .setSessionActivity(sessionActivityPendingIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = exoPlayer
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
        // Keep foreground service running for screen-off playback while actively playing.
    }

    override fun onDestroy() {
        val player = exoPlayer
        val manager = predictivePlaybackManager
        if (player != null) {
            coordinator.detachServicePlayer(player, manager)
            player.release()
        }
        manager?.release()
        mediaSession?.release()
        mediaSession = null
        exoPlayer = null
        predictivePlaybackManager = null
        super.onDestroy()
    }
}
