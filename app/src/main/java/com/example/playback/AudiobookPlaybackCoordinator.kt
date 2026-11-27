package com.example.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.data.AudiobookDatabase
import com.example.data.DocumentEntity
import com.example.data.DocumentRepository
import com.example.domain.DetectedLanguage
import com.example.domain.PlaybackConstants
import com.example.domain.PlaybackStatus
import com.example.domain.PlaybackUiState
import com.example.domain.SourceType
import com.example.domain.TextChunk
import com.example.domain.TextProcessor
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Gapless double-buffered / queued-playlist Media3 playback coordinator:
 * - Keeps ExoPlayer loaded with Buffer A (active) + Buffers B, C, ... appended live BEFORE A ends.
 * - Runs an independent background prefetch pipeline on Dispatchers.IO that is NEVER cancelled
 *   during normal passage transitions.
 * - Reuses a content-addressed local LRU AudioChunkCache across seeks, pauses, screen switches,
 *   and replays without regenerating already-synthesized passages.
 * - Dynamically scales preload depth for 0.5x–4.0x speed and low-memory devices.
 */
class AudiobookPlaybackCoordinator private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    val performanceMonitor = PlaybackPerformanceMonitor()
    val ttsEngineManager = TtsEngineManager(appContext, performanceMonitor)
    val audioCache = AudioChunkCache(
        cacheDir = File(appContext.cacheDir, "audiobook_audio_cache"),
        durationReader = ttsEngineManager::readAudioDurationMs,
        performanceMonitor = performanceMonitor
    )
    private val documentRepository = DocumentRepository(
        AudiobookDatabase.getInstance(appContext).documentDao()
    )

    private val sessionTokenCounter = AtomicLong(0L)

    @Volatile
    private var servicePlayer: ExoPlayer? = null
    @Volatile
    private var predictivePlaybackManager: PredictivePlaybackManager? = null
    private var servicePlayerReady = CompletableDeferred<ExoPlayer>()
    private var controllerFuture: ListenableFuture<MediaController>? = null

    // Accessed on Main thread only: maps ExoPlayer playlist index -> document chunk index.
    private val playlistChunkIndices = mutableListOf<Int>()
    private var timelineIndex = ChunkTimelineIndex(emptyList())

    private var activeStartJob: Job? = null
    private var underrunRecoveryJob: Job? = null
    private var tickerJob: Job? = null

    private var lastSavedAtMs: Long = 0L
    private var underrunStartedAtNs: Long = 0L
    private var isInternalPlaylistMutation: Boolean = false

    private val _playbackState = MutableStateFlow(PlaybackUiState())
    val playbackState: StateFlow<PlaybackUiState> = _playbackState.asStateFlow()

    val performanceSnapshot: StateFlow<PlaybackPerformanceSnapshot> = performanceMonitor.snapshot

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (isInternalPlaylistMutation) return
            val player = servicePlayer ?: return
            val state = _playbackState.value
            if (!state.hasActiveDocument) return

            val playlistPos = player.currentMediaItemIndex
            val newChunkIndex = playlistChunkIndices.getOrNull(playlistPos) ?: return

            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                // Gapless hardware-scheduled switch from Buffer A -> Buffer B: 0ms silence!
                performanceMonitor.recordPassageTransition(0L)
            }

            if (newChunkIndex != state.activeChunkIndex) {
                val globalMs = timelineIndex.globalPositionMs(newChunkIndex, player.currentPosition.coerceAtLeast(0L))
                val totalMs = timelineIndex.totalDurationMs.coerceAtLeast(1L)
                _playbackState.update {
                    it.copy(
                        activeChunkIndex = newChunkIndex,
                        currentTimeMs = globalMs,
                        totalDurationMs = totalMs,
                        remainingTimeMs = (totalMs - globalMs).coerceAtLeast(0L),
                        progressFraction = (globalMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
                        errorMessage = null
                    )
                }
                trimOldPlayedItemsFromPlaylist(player)
                updateBufferHealthAndProtectedKeys(player)
                persistCurrentProgressNow()
                val window = currentPreloadWindow(state.playbackSpeed)
                predictivePlaybackManager?.onSegmentStarted(
                    newActiveIndex = newChunkIndex,
                    bufferSize = window.targetAheadPassages,
                    maxDiskCacheBytes = window.maxDiskCacheBytes
                )
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = servicePlayer ?: return
            val current = _playbackState.value
            when (playbackState) {
                Player.STATE_READY -> {
                    if (underrunStartedAtNs > 0L) {
                        val gapMs = (System.nanoTime() - underrunStartedAtNs) / 1_000_000L
                        underrunStartedAtNs = 0L
                        performanceMonitor.recordPassageTransition(gapMs)
                    }
                    if (current.playbackStatus == PlaybackStatus.PREPARING) {
                        val playing = player.isPlaying || player.playWhenReady
                        _playbackState.update {
                            it.copy(
                                playbackStatus = if (playing) PlaybackStatus.PLAYING else PlaybackStatus.PAUSED,
                                errorMessage = null
                            )
                        }
                    }
                    syncTimelineFromPlayer()
                    updateBufferHealthAndProtectedKeys(player)
                }

                Player.STATE_ENDED -> {
                    handlePlaylistEnded()
                }

                Player.STATE_IDLE, Player.STATE_BUFFERING -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val current = _playbackState.value
            if (!current.hasActiveDocument) return
            if (current.playbackStatus == PlaybackStatus.PREPARING) return
            if (current.playbackStatus == PlaybackStatus.ENDED && !isPlaying) return

            _playbackState.update {
                it.copy(
                    playbackStatus = if (isPlaying) PlaybackStatus.PLAYING else PlaybackStatus.PAUSED
                )
            }
            if (isPlaying) {
                startTimelineTicker()
                val window = currentPreloadWindow(_playbackState.value.playbackSpeed)
                predictivePlaybackManager?.updateBufferTarget(window.targetAheadPassages, window.maxDiskCacheBytes)
            } else {
                stopTimelineTicker()
                syncTimelineFromPlayer()
                persistCurrentProgressNow()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            stopTimelineTicker()
            performanceMonitor.recordTtsError()
            _playbackState.update {
                it.copy(
                    playbackStatus = PlaybackStatus.ERROR,
                    errorMessage = error.localizedMessage ?: "Playback error"
                )
            }
        }
    }

    internal fun attachServicePlayer(
        player: ExoPlayer,
        manager: PredictivePlaybackManager? = null
    ) {
        mainHandler.post {
            servicePlayer?.removeListener(playerListener)
            servicePlayer = player
            if (manager != null) {
                predictivePlaybackManager = manager
            }
            player.addListener(playerListener)
            if (player.mediaItemCount == 0) {
                playlistChunkIndices.clear()
            }
            val state = _playbackState.value
            player.playbackParameters = PlaybackParameters(state.playbackSpeed)
            player.volume = state.playerVolume
            if (!servicePlayerReady.isCompleted) {
                servicePlayerReady.complete(player)
            }
        }
    }

    internal fun detachServicePlayer(
        player: ExoPlayer,
        manager: PredictivePlaybackManager? = null
    ) {
        mainHandler.post {
            if (servicePlayer === player) {
                syncTimelineFromPlayer()
                persistCurrentProgressNow()
                stopTimelineTicker()
                player.removeListener(playerListener)
                servicePlayer = null
                playlistChunkIndices.clear()
                servicePlayerReady = CompletableDeferred()
            }
            if (manager != null && predictivePlaybackManager === manager) {
                predictivePlaybackManager = null
            }
        }
    }

    /**
     * Synthesizes (or fetches from cache) an upcoming segment for [TextToSpeechService]'s
     * [PredictivePlaybackManager] using the currently active language, voice, and pitch settings.
     */
    internal suspend fun synthesizeSegmentForPredictiveBuffer(
        chunk: TextChunk,
        maxCacheBytes: Long
    ): Result<PreloadedAudioSegment> {
        val state = _playbackState.value
        return fetchOrSynthesizeChunk(
            chunk = chunk,
            language = state.activeLanguage,
            voiceId = state.activeVoiceId,
            pitch = state.speechPitch,
            maxCacheBytes = maxCacheBytes
        ).map { entry ->
            PreloadedAudioSegment(
                chunkIndex = chunk.index,
                file = entry.file,
                durationMs = entry.durationMs,
                fromCache = entry.fromCache
            )
        }
    }

    private suspend fun ensureServicePlayer(): ExoPlayer? {
        servicePlayer?.let { return it }
        ensureMediaControllerBound()
        return withTimeoutOrNull(5_000L) { servicePlayerReady.await() }
    }

    fun ensureMediaControllerBound() {
        if (controllerFuture != null) return
        val sessionToken = SessionToken(
            appContext,
            ComponentName(appContext, AudiobookPlaybackService::class.java)
        )
        val future = MediaController.Builder(appContext, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching { future.get() }
            },
            MoreExecutors.directExecutor()
        )
    }

    fun startDirectPlayback(
        document: DocumentEntity,
        language: DetectedLanguage,
        voiceId: String?,
        speed: Float,
        pitch: Float,
        volume: Float,
        resumeFromSavedPosition: Boolean
    ) {
        val generation = sessionTokenCounter.incrementAndGet()
        cancelPlaybackJobsOnly()
        stopTimelineTicker()
        ttsEngineManager.stopPreview()
        performanceMonitor.resetSessionMetrics()

        val clampedSpeed = PlaybackConstants.snapSpeed(speed)
        val clampedPitch = PlaybackConstants.snapPitch(pitch)
        val clampedVolume = volume.coerceIn(0.0f, 1.0f)
        val voiceDisplay = ttsEngineManager.resolveVoiceDisplayName(language, voiceId)

        // Show immediate responsive preparing state without blocking the UI thread on long docs.
        _playbackState.value = PlaybackUiState(
            documentId = document.id,
            documentTitle = document.title,
            sourceType = SourceType.fromCode(document.sourceType),
            activeLanguage = language,
            activeVoiceId = voiceId,
            activeVoiceDisplayName = voiceDisplay,
            chunks = emptyList(),
            activeChunkIndex = 0,
            currentTimeMs = if (resumeFromSavedPosition) document.lastGlobalPositionMs else 0L,
            totalDurationMs = document.estimatedTotalDurationMs,
            remainingTimeMs = (document.estimatedTotalDurationMs - document.lastGlobalPositionMs).coerceAtLeast(0L),
            progressFraction = if (resumeFromSavedPosition) document.progressFraction else 0f,
            playbackStatus = PlaybackStatus.PREPARING,
            playbackSpeed = clampedSpeed,
            speechPitch = clampedPitch,
            playerVolume = clampedVolume,
            errorMessage = null
        )

        activeStartJob = scope.launch {
            // Offload potentially large (1h–2h) document chunking to Default dispatcher.
            val chunks = withContext(Dispatchers.Default) {
                TextProcessor.splitIntoChunks(document.fullText, language)
            }
            if (generation != sessionTokenCounter.get()) return@launch

            if (chunks.isEmpty()) {
                _playbackState.update {
                    it.copy(
                        playbackStatus = PlaybackStatus.ERROR,
                        errorMessage = "Document contains no readable text."
                    )
                }
                return@launch
            }

            // Enrich chunks with already-cached measured durations immediately if present on disk.
            val enrichedChunks = withContext(Dispatchers.IO) {
                chunks.map { chunk ->
                    val key = buildCacheKey(chunk.text, language, voiceId, clampedPitch)
                    val cached = audioCache.peekCached(key)
                    if (cached != null) {
                        chunk.copy(durationMs = cached.durationMs, isMeasuredDuration = true)
                    } else {
                        chunk
                    }
                }
            }
            if (generation != sessionTokenCounter.get()) return@launch

            timelineIndex = ChunkTimelineIndex(enrichedChunks)

            val startChunkIdx = if (resumeFromSavedPosition) {
                document.lastChunkIndex.coerceIn(0, enrichedChunks.lastIndex)
            } else {
                0
            }
            val startOffsetMs = if (resumeFromSavedPosition) {
                document.lastPositionInChunkMs.coerceAtLeast(0L)
            } else {
                0L
            }

            val totalMs = timelineIndex.totalDurationMs.coerceAtLeast(1L)
            val initialGlobalMs = timelineIndex.globalPositionMs(startChunkIdx, startOffsetMs)

            _playbackState.update {
                it.copy(
                    chunks = enrichedChunks,
                    activeChunkIndex = startChunkIdx,
                    currentTimeMs = initialGlobalMs,
                    totalDurationMs = totalMs,
                    remainingTimeMs = (totalMs - initialGlobalMs).coerceAtLeast(0L),
                    progressFraction = (initialGlobalMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
                    playbackStatus = PlaybackStatus.PREPARING,
                    errorMessage = null
                )
            }

            startPlaylistFromChunk(
                generation = generation,
                startChunkIndex = startChunkIdx,
                positionInChunkMs = startOffsetMs,
                autoPlay = true
            )
        }
    }

    /**
     * Initializes ExoPlayer's gapless playlist starting at [startChunkIndex], loads any
     * immediately cached consecutive chunks alongside it, and starts the independent
     * background prefetcher that keeps Buffer B, C, ... queued ahead without interrupting Buffer A.
     */
    private fun startPlaylistFromChunk(
        generation: Long,
        startChunkIndex: Int,
        positionInChunkMs: Long,
        autoPlay: Boolean
    ) {
        activeStartJob?.cancel()
        predictivePlaybackManager?.stop()
        underrunRecoveryJob?.cancel()
        underrunStartedAtNs = 0L

        activeStartJob = scope.launch {
            if (generation != sessionTokenCounter.get()) return@launch
            val state = _playbackState.value
            val startChunk = state.chunks.getOrNull(startChunkIndex) ?: return@launch

            val player = ensureServicePlayer()
            if (player == null) {
                _playbackState.update {
                    it.copy(
                        playbackStatus = PlaybackStatus.ERROR,
                        errorMessage = "Audio service unavailable"
                    )
                }
                return@launch
            }

            val preloadWindow = currentPreloadWindow(state.playbackSpeed)
            val firstKey = buildCacheKey(
                text = startChunk.text,
                language = state.activeLanguage,
                voiceId = state.activeVoiceId,
                pitch = state.speechPitch
            )

            // Only display PREPARING spinner when the opening passage actually needs synthesis.
            if (!audioCache.isCached(firstKey)) {
                _playbackState.update {
                    it.copy(
                        activeChunkIndex = startChunkIndex,
                        playbackStatus = PlaybackStatus.PREPARING,
                        errorMessage = null
                    )
                }
            }

            val firstResult = fetchOrSynthesizeChunk(
                chunk = startChunk,
                language = state.activeLanguage,
                voiceId = state.activeVoiceId,
                pitch = state.speechPitch,
                maxCacheBytes = preloadWindow.maxDiskCacheBytes
            )
            if (generation != sessionTokenCounter.get()) return@launch

            val firstEntry = firstResult.getOrElse { err ->
                _playbackState.update {
                    it.copy(
                        activeChunkIndex = startChunkIndex,
                        playbackStatus = PlaybackStatus.ERROR,
                        errorMessage = err.message ?: "Synthesis failed"
                    )
                }
                return@launch
            }

            updateMeasuredChunkDuration(startChunkIndex, firstEntry.durationMs)
            if (generation != sessionTokenCounter.get()) return@launch

            // Collect any already-cached consecutive chunks right after startChunkIndex so ExoPlayer
            // immediately gets Buffer A + Buffer B (+ more) in a single atomic playlist load!
            val updatedState = _playbackState.value
            val initialMediaItems = mutableListOf<MediaItem>()
            val initialChunkIndices = mutableListOf<Int>()

            initialMediaItems.add(buildMediaItem(updatedState, startChunkIndex, firstEntry.file))
            initialChunkIndices.add(startChunkIndex)

            var nextIdx = startChunkIndex + 1
            while (nextIdx < updatedState.chunks.size && initialChunkIndices.size <= preloadWindow.targetAheadPassages) {
                val nextChunk = updatedState.chunks[nextIdx]
                val key = buildCacheKey(
                    text = nextChunk.text,
                    language = updatedState.activeLanguage,
                    voiceId = updatedState.activeVoiceId,
                    pitch = updatedState.speechPitch
                )
                val cachedNext = audioCache.peekCached(key) ?: break
                updateMeasuredChunkDuration(nextIdx, cachedNext.durationMs)
                initialMediaItems.add(buildMediaItem(_playbackState.value, nextIdx, cachedNext.file))
                initialChunkIndices.add(nextIdx)
                nextIdx++
            }

            val clampedOffset = positionInChunkMs.coerceIn(
                0L,
                (timelineIndex.durationOf(startChunkIndex) - 150L).coerceAtLeast(0L)
            )

            isInternalPlaylistMutation = true
            try {
                playlistChunkIndices.clear()
                playlistChunkIndices.addAll(initialChunkIndices)
                player.setMediaItems(initialMediaItems, 0, clampedOffset)
                player.playbackParameters = PlaybackParameters(updatedState.playbackSpeed)
                player.volume = updatedState.playerVolume
                player.prepare()
                player.playWhenReady = autoPlay
            } finally {
                isInternalPlaylistMutation = false
            }

            val totalMs = timelineIndex.totalDurationMs.coerceAtLeast(1L)
            val globalMs = timelineIndex.globalPositionMs(startChunkIndex, clampedOffset)

            _playbackState.update {
                it.copy(
                    activeChunkIndex = startChunkIndex,
                    currentTimeMs = globalMs,
                    totalDurationMs = totalMs,
                    remainingTimeMs = (totalMs - globalMs).coerceAtLeast(0L),
                    progressFraction = (globalMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
                    playbackStatus = if (autoPlay) PlaybackStatus.PLAYING else PlaybackStatus.PAUSED,
                    errorMessage = null
                )
            }

            updateBufferHealthAndProtectedKeys(player)
            if (autoPlay) {
                startTimelineTicker()
            }
            persistCurrentProgressNow()

            // Launch TextToSpeechService's PredictivePlaybackManager (PriorityBlockingQueue) to
            // maintain the next 3+ audio segments synthesized ahead before the current segment ends!
            startPredictivePlaybackManager(
                generation = generation,
                chunks = _playbackState.value.chunks,
                activeIndex = startChunkIndex,
                alreadyQueuedIndices = playlistChunkIndices.toList(),
                window = preloadWindow
            )
        }
    }

    /**
     * Starts [TextToSpeechService]'s [PredictivePlaybackManager] so the next 3+ audio segments
     * are prioritized via [java.util.concurrent.PriorityBlockingQueue] and synthesized on
     * Dispatchers.IO before the active segment finishes playing.
     */
    private fun startPredictivePlaybackManager(
        generation: Long,
        chunks: List<TextChunk>,
        activeIndex: Int,
        alreadyQueuedIndices: List<Int>,
        window: PreloadWindow
    ) {
        val manager = predictivePlaybackManager ?: return
        manager.start(
            generation = generation,
            chunks = chunks,
            activeIndex = activeIndex,
            alreadyQueuedIndices = alreadyQueuedIndices,
            bufferSize = window.targetAheadPassages,
            maxDiskCacheBytes = window.maxDiskCacheBytes
        ) { readyGen, segment ->
            if (readyGen != sessionTokenCounter.get()) return@start
            updateMeasuredChunkDuration(segment.chunkIndex, segment.durationMs)
            appendReadyChunkToPlayerIfContiguous(segment.chunkIndex, segment.file)
        }
    }

    private fun appendReadyChunkToPlayerIfContiguous(chunkIndex: Int, file: File) {
        val player = servicePlayer ?: return
        val state = _playbackState.value
        if (!state.hasActiveDocument) return

        // Enforce strict sequential order — never duplicate or skip a passage.
        val lastQueued = playlistChunkIndices.lastOrNull() ?: return
        if (chunkIndex != lastQueued + 1) return

        val mediaItem = buildMediaItem(state, chunkIndex, file)
        val wasUnderrunWaiting = player.playbackState == Player.STATE_ENDED &&
            state.playbackStatus == PlaybackStatus.PREPARING

        playlistChunkIndices.add(chunkIndex)
        player.addMediaItem(mediaItem)

        if (wasUnderrunWaiting) {
            val newPlaylistIndex = playlistChunkIndices.lastIndex
            isInternalPlaylistMutation = true
            try {
                player.seekTo(newPlaylistIndex, 0L)
                player.playbackParameters = PlaybackParameters(state.playbackSpeed)
                player.volume = state.playerVolume
                player.prepare()
                player.playWhenReady = true
            } finally {
                isInternalPlaylistMutation = false
            }
            val totalMs = timelineIndex.totalDurationMs.coerceAtLeast(1L)
            val globalMs = timelineIndex.globalPositionMs(chunkIndex, 0L)
            _playbackState.update {
                it.copy(
                    activeChunkIndex = chunkIndex,
                    currentTimeMs = globalMs,
                    totalDurationMs = totalMs,
                    remainingTimeMs = (totalMs - globalMs).coerceAtLeast(0L),
                    progressFraction = (globalMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
                    playbackStatus = PlaybackStatus.PLAYING,
                    errorMessage = null
                )
            }
            startTimelineTicker()
        }

        updateBufferHealthAndProtectedKeys(player)
    }

    private fun handlePlaylistEnded() {
        val state = _playbackState.value
        if (!state.hasActiveDocument) return
        val lastQueued = playlistChunkIndices.lastOrNull() ?: state.activeChunkIndex
        val nextIndex = lastQueued + 1

        if (nextIndex < state.chunks.size) {
            // Rare underrun: ExoPlayer finished the last queued chunk before prefetch appended nextIndex.
            // Recover seamlessly by awaiting the already-in-flight/deduplicated synthesis for nextIndex!
            performanceMonitor.recordUnderrun()
            underrunStartedAtNs = System.nanoTime()
            stopTimelineTicker()
            _playbackState.update {
                it.copy(
                    playbackStatus = PlaybackStatus.PREPARING,
                    errorMessage = null
                )
            }

            val generation = sessionTokenCounter.get()
            underrunRecoveryJob?.cancel()
            underrunRecoveryJob = scope.launch {
                val nextChunk = _playbackState.value.chunks.getOrNull(nextIndex) ?: return@launch
                val window = currentPreloadWindow(_playbackState.value.playbackSpeed)
                val result = fetchOrSynthesizeChunk(
                    chunk = nextChunk,
                    language = _playbackState.value.activeLanguage,
                    voiceId = _playbackState.value.activeVoiceId,
                    pitch = _playbackState.value.speechPitch,
                    maxCacheBytes = window.maxDiskCacheBytes
                )
                if (generation != sessionTokenCounter.get()) return@launch

                result.onSuccess { entry ->
                    updateMeasuredChunkDuration(nextIndex, entry.durationMs)
                    appendReadyChunkToPlayerIfContiguous(nextIndex, entry.file)
                    predictivePlaybackManager?.markSegmentDelivered(
                        generation = generation,
                        segment = PreloadedAudioSegment(
                            chunkIndex = nextIndex,
                            file = entry.file,
                            durationMs = entry.durationMs,
                            fromCache = entry.fromCache
                        )
                    )
                    predictivePlaybackManager?.onSegmentStarted(
                        newActiveIndex = nextIndex,
                        bufferSize = window.targetAheadPassages,
                        maxDiskCacheBytes = window.maxDiskCacheBytes
                    )
                }.onFailure { err ->
                    underrunStartedAtNs = 0L
                    _playbackState.update {
                        it.copy(
                            activeChunkIndex = nextIndex,
                            playbackStatus = PlaybackStatus.ERROR,
                            errorMessage = err.message ?: "Passage synthesis failed. Tap play to retry."
                        )
                    }
                }
            }
        } else {
            // Genuine end of audiobook!
            stopTimelineTicker()
            val totalMs = timelineIndex.totalDurationMs
            _playbackState.update {
                it.copy(
                    activeChunkIndex = state.chunks.lastIndex,
                    currentTimeMs = totalMs,
                    totalDurationMs = totalMs,
                    remainingTimeMs = 0L,
                    progressFraction = 1f,
                    playbackStatus = PlaybackStatus.ENDED
                )
            }
            persistProgressExplicit(
                documentId = state.documentId,
                chunkIndex = 0,
                positionInChunkMs = 0L,
                globalPositionMs = 0L,
                totalDurationMs = totalMs
            )
            performanceMonitor.logSummary()
        }
    }

    private fun trimOldPlayedItemsFromPlaylist(player: ExoPlayer) {
        val window = currentPreloadWindow(_playbackState.value.playbackSpeed)
        val currentIdx = player.currentMediaItemIndex
        val excess = currentIdx - window.maxExoQueueBehind
        if (excess > 0 && excess <= playlistChunkIndices.size) {
            isInternalPlaylistMutation = true
            try {
                player.removeMediaItems(0, excess)
                repeat(excess) {
                    if (playlistChunkIndices.isNotEmpty()) {
                        playlistChunkIndices.removeAt(0)
                    }
                }
            } finally {
                isInternalPlaylistMutation = false
            }
        }
    }

    private fun updateBufferHealthAndProtectedKeys(player: ExoPlayer) {
        val state = _playbackState.value
        if (!state.hasActiveDocument || playlistChunkIndices.isEmpty()) {
            performanceMonitor.recordBufferHealth(0, 0L)
            return
        }
        val currentPos = player.currentMediaItemIndex.coerceIn(0, playlistChunkIndices.lastIndex)
        var readyAheadCount = 0
        var bufferedAudioMs = 0L
        val protected = mutableSetOf<String>()

        for (i in playlistChunkIndices.indices) {
            val chunkIdx = playlistChunkIndices[i]
            val chunk = state.chunks.getOrNull(chunkIdx) ?: continue
            protected.add(
                buildCacheKey(chunk.text, state.activeLanguage, state.activeVoiceId, state.speechPitch).hash
            )
            if (i > currentPos) {
                readyAheadCount++
                bufferedAudioMs += timelineIndex.durationOf(chunkIdx)
            }
        }

        audioCache.setProtectedKeys(protected)
        performanceMonitor.recordBufferHealth(readyAheadCount, bufferedAudioMs)
    }

    private suspend fun fetchOrSynthesizeChunk(
        chunk: TextChunk,
        language: DetectedLanguage,
        voiceId: String?,
        pitch: Float,
        maxCacheBytes: Long
    ): Result<CachedAudioEntry> {
        val key = buildCacheKey(chunk.text, language, voiceId, pitch)
        audioCache.protectKey(key.hash)
        return audioCache.getOrSynthesize(
            key = key,
            maxCacheBytes = maxCacheBytes
        ) { tempFile ->
            ttsEngineManager.synthesizeChunkToFile(
                text = chunk.text,
                language = language,
                voiceId = voiceId,
                pitch = pitch,
                outputFile = tempFile,
                synthesisRate = BASE_SYNTHESIS_RATE
            )
        }
    }

    private fun buildCacheKey(
        text: String,
        language: DetectedLanguage,
        voiceId: String?,
        pitch: Float
    ): AudioCacheKey {
        val resolvedVoice = ttsEngineManager.resolveVoiceId(language, voiceId) ?: "default"
        return AudioCacheKey(
            text = text,
            voiceId = resolvedVoice,
            languageCode = language.code,
            synthesisSpeed = BASE_SYNTHESIS_RATE,
            pitch = PlaybackConstants.snapPitch(pitch)
        )
    }

    private fun buildMediaItem(
        state: PlaybackUiState,
        chunkIndex: Int,
        file: File
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(state.documentTitle)
            .setArtist("My Audiobook · ${state.activeLanguage.displayName}")
            .setSubtitle("${chunkIndex + 1} / ${state.chunks.size}")
            .build()

        return MediaItem.Builder()
            .setMediaId("doc_${state.documentId}_chunk_$chunkIndex")
            .setUri(Uri.fromFile(file))
            .setMediaMetadata(metadata)
            .build()
    }

    fun togglePlayPause() {
        val state = _playbackState.value
        if (!state.hasActiveDocument) return

        when (state.playbackStatus) {
            PlaybackStatus.PLAYING -> pause()
            PlaybackStatus.PAUSED -> play()
            PlaybackStatus.ENDED -> {
                val gen = sessionTokenCounter.incrementAndGet()
                startPlaylistFromChunk(gen, 0, 0L, autoPlay = true)
            }
            PlaybackStatus.ERROR, PlaybackStatus.IDLE -> {
                val gen = sessionTokenCounter.incrementAndGet()
                val offsetInChunk = (state.currentTimeMs - timelineIndex.startOffsetOf(state.activeChunkIndex))
                    .coerceAtLeast(0L)
                startPlaylistFromChunk(gen, state.activeChunkIndex, offsetInChunk, autoPlay = true)
            }
            PlaybackStatus.PREPARING -> Unit
        }
    }

    fun play() {
        val state = _playbackState.value
        if (!state.hasActiveDocument) return
        val player = servicePlayer
        if (player != null &&
            player.mediaItemCount > 0 &&
            player.playbackState != Player.STATE_ENDED &&
            state.playbackStatus == PlaybackStatus.PAUSED
        ) {
            player.playbackParameters = PlaybackParameters(state.playbackSpeed)
            player.volume = state.playerVolume
            player.play()
            _playbackState.update { it.copy(playbackStatus = PlaybackStatus.PLAYING) }
            startTimelineTicker()
            val window = currentPreloadWindow(state.playbackSpeed)
            predictivePlaybackManager?.updateBufferTarget(window.targetAheadPassages, window.maxDiskCacheBytes)
        } else {
            val offset = (state.currentTimeMs - timelineIndex.startOffsetOf(state.activeChunkIndex))
                .coerceAtLeast(0L)
            val gen = sessionTokenCounter.incrementAndGet()
            startPlaylistFromChunk(gen, state.activeChunkIndex, offset, autoPlay = true)
        }
    }

    fun pause() {
        servicePlayer?.pause()
        stopTimelineTicker()
        syncTimelineFromPlayer()
        if (_playbackState.value.hasActiveDocument) {
            _playbackState.update { it.copy(playbackStatus = PlaybackStatus.PAUSED) }
            persistCurrentProgressNow()
        }
    }

    fun stopPlayback() {
        sessionTokenCounter.incrementAndGet()
        cancelPlaybackJobsOnly()
        stopTimelineTicker()
        persistCurrentProgressNow()
        isInternalPlaylistMutation = true
        try {
            servicePlayer?.stop()
            servicePlayer?.clearMediaItems()
            playlistChunkIndices.clear()
        } finally {
            isInternalPlaylistMutation = false
        }
        // Keep local AudioChunkCache intact so resuming or replaying avoids redundant synthesis!
        _playbackState.update {
            it.copy(playbackStatus = PlaybackStatus.PAUSED)
        }
    }

    fun seekByDeltaMs(deltaMs: Long) {
        val state = _playbackState.value
        if (!state.hasActiveDocument) return
        syncTimelineFromPlayer()
        val refreshed = _playbackState.value
        val targetGlobal = (refreshed.currentTimeMs + deltaMs).coerceIn(0L, timelineIndex.totalDurationMs)
        seekToGlobalPositionMs(targetGlobal)
    }

    fun seekForward10s() = seekByDeltaMs(PlaybackConstants.SEEK_INCREMENT_MS)

    fun seekBackward10s() = seekByDeltaMs(-PlaybackConstants.SEEK_INCREMENT_MS)

    fun seekToGlobalPositionMs(targetGlobalMs: Long) {
        val state = _playbackState.value
        if (!state.hasActiveDocument || state.chunks.isEmpty()) return

        val totalMs = timelineIndex.totalDurationMs.coerceAtLeast(1L)
        val clampedGlobal = targetGlobalMs.coerceIn(0L, totalMs)
        val (targetChunkIndex, offsetInChunk) = timelineIndex.locateGlobalPosition(clampedGlobal)

        val shouldKeepPlaying = state.playbackStatus == PlaybackStatus.PLAYING ||
            state.playbackStatus == PlaybackStatus.PREPARING ||
            servicePlayer?.playWhenReady == true

        val player = servicePlayer
        val existingPlaylistPos = playlistChunkIndices.indexOf(targetChunkIndex)
        if (player != null &&
            existingPlaylistPos >= 0 &&
            existingPlaylistPos < player.mediaItemCount &&
            state.playbackStatus != PlaybackStatus.ENDED &&
            state.playbackStatus != PlaybackStatus.PREPARING
        ) {
            // Instant zero-reload seek inside already-buffered ExoPlayer playlist (including +/-10s across chunks!)
            val safeSeek = offsetInChunk.coerceIn(
                0L,
                (timelineIndex.durationOf(targetChunkIndex) - 100L).coerceAtLeast(0L)
            )
            isInternalPlaylistMutation = true
            try {
                player.seekTo(existingPlaylistPos, safeSeek)
            } finally {
                isInternalPlaylistMutation = false
            }

            _playbackState.update {
                it.copy(
                    activeChunkIndex = targetChunkIndex,
                    currentTimeMs = clampedGlobal,
                    totalDurationMs = totalMs,
                    remainingTimeMs = (totalMs - clampedGlobal).coerceAtLeast(0L),
                    progressFraction = (clampedGlobal.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
                    errorMessage = null
                )
            }
            updateBufferHealthAndProtectedKeys(player)
            persistCurrentProgressNow()
            val window = currentPreloadWindow(state.playbackSpeed)
            predictivePlaybackManager?.onSegmentStarted(
                newActiveIndex = targetChunkIndex,
                bufferSize = window.targetAheadPassages,
                maxDiskCacheBytes = window.maxDiskCacheBytes
            )
        } else {
            val gen = sessionTokenCounter.incrementAndGet()
            startPlaylistFromChunk(
                generation = gen,
                startChunkIndex = targetChunkIndex,
                positionInChunkMs = offsetInChunk,
                autoPlay = shouldKeepPlaying
            )
        }
    }

    fun jumpToChunk(chunkIndex: Int) {
        val state = _playbackState.value
        if (!state.hasActiveDocument) return
        val clampedIndex = chunkIndex.coerceIn(0, state.chunks.lastIndex)
        val targetGlobal = timelineIndex.startOffsetOf(clampedIndex)

        val player = servicePlayer
        val existingPlaylistPos = playlistChunkIndices.indexOf(clampedIndex)
        if (player != null &&
            existingPlaylistPos >= 0 &&
            existingPlaylistPos < player.mediaItemCount &&
            state.playbackStatus != PlaybackStatus.PREPARING
        ) {
            isInternalPlaylistMutation = true
            try {
                player.seekTo(existingPlaylistPos, 0L)
                player.play()
            } finally {
                isInternalPlaylistMutation = false
            }
            val totalMs = timelineIndex.totalDurationMs.coerceAtLeast(1L)
            _playbackState.update {
                it.copy(
                    activeChunkIndex = clampedIndex,
                    currentTimeMs = targetGlobal,
                    totalDurationMs = totalMs,
                    remainingTimeMs = (totalMs - targetGlobal).coerceAtLeast(0L),
                    progressFraction = (targetGlobal.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
                    playbackStatus = PlaybackStatus.PLAYING,
                    errorMessage = null
                )
            }
            startTimelineTicker()
            updateBufferHealthAndProtectedKeys(player)
            persistCurrentProgressNow()
            val window = currentPreloadWindow(state.playbackSpeed)
            predictivePlaybackManager?.onSegmentStarted(
                newActiveIndex = clampedIndex,
                bufferSize = window.targetAheadPassages,
                maxDiskCacheBytes = window.maxDiskCacheBytes
            )
        } else {
            val gen = sessionTokenCounter.incrementAndGet()
            startPlaylistFromChunk(gen, clampedIndex, 0L, autoPlay = true)
        }
    }

    /**
     * Immediate live speed update (0.5x–4.0x) with zero restart and dynamic preload expansion.
     */
    fun setPlaybackSpeed(speed: Float) {
        val clamped = PlaybackConstants.snapSpeed(speed)
        servicePlayer?.playbackParameters = PlaybackParameters(clamped)
        _playbackState.update { it.copy(playbackSpeed = clamped) }
        // Immediately wake PredictivePlaybackManager so ramping up to 2x/3x/4x expands buffer.
        val window = currentPreloadWindow(clamped)
        predictivePlaybackManager?.updateBufferTarget(window.targetAheadPassages, window.maxDiskCacheBytes)
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0.0f, 1.0f)
        servicePlayer?.volume = clamped
        _playbackState.update { it.copy(playerVolume = clamped) }
    }

    fun updateVoiceOrPitch(
        language: DetectedLanguage,
        voiceId: String?,
        pitch: Float
    ) {
        val clampedPitch = PlaybackConstants.snapPitch(pitch)
        val state = _playbackState.value
        val voiceDisplay = ttsEngineManager.resolveVoiceDisplayName(language, voiceId)

        val needsResynthesis = state.hasActiveDocument && (
            state.activeLanguage != language ||
                state.activeVoiceId != voiceId ||
                kotlin.math.abs(state.speechPitch - clampedPitch) > 0.02f
            )

        _playbackState.update {
            it.copy(
                activeLanguage = language,
                activeVoiceId = voiceId,
                activeVoiceDisplayName = voiceDisplay,
                speechPitch = clampedPitch
            )
        }

        if (needsResynthesis) {
            syncTimelineFromPlayer()
            val refreshed = _playbackState.value
            val offsetInChunk = (refreshed.currentTimeMs - timelineIndex.startOffsetOf(refreshed.activeChunkIndex))
                .coerceAtLeast(0L)
            val wasPlaying = refreshed.playbackStatus == PlaybackStatus.PLAYING ||
                refreshed.playbackStatus == PlaybackStatus.PREPARING

            val newGeneration = sessionTokenCounter.incrementAndGet()
            // Do NOT wipe AudioChunkCache — switching back to a prior voice/pitch hits cache instantly!
            startPlaylistFromChunk(
                generation = newGeneration,
                startChunkIndex = refreshed.activeChunkIndex,
                positionInChunkMs = offsetInChunk,
                autoPlay = wasPlaying
            )
        }
    }

    private fun updateMeasuredChunkDuration(chunkIndex: Int, measuredDurationMs: Long) {
        val changed = timelineIndex.updateDuration(chunkIndex, measuredDurationMs)
        _playbackState.update { state ->
            if (chunkIndex !in state.chunks.indices) return@update state
            val existing = state.chunks[chunkIndex]
            if (!changed && existing.isMeasuredDuration) return@update state
            val mutable = state.chunks.toMutableList()
            mutable[chunkIndex] = existing.copy(
                durationMs = measuredDurationMs,
                isMeasuredDuration = true
            )
            val newTotal = timelineIndex.totalDurationMs.coerceAtLeast(1L)
            val clampedCurrent = state.currentTimeMs.coerceIn(0L, newTotal)
            state.copy(
                chunks = mutable,
                totalDurationMs = newTotal,
                currentTimeMs = clampedCurrent,
                remainingTimeMs = (newTotal - clampedCurrent).coerceAtLeast(0L),
                progressFraction = (clampedCurrent.toFloat() / newTotal.toFloat()).coerceIn(0f, 1f)
            )
        }
    }

    private fun currentPreloadWindow(speed: Float): PreloadWindow {
        val (isLowMem, availRatio) = PreloadPolicy.inspectDeviceMemory(appContext)
        return PreloadPolicy.compute(
            playbackSpeed = speed,
            isLowMemoryDevice = isLowMem,
            availableMemoryRatio = availRatio
        )
    }

    private fun startTimelineTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                syncTimelineFromPlayer()
                val now = System.currentTimeMillis()
                if (now - lastSavedAtMs >= 2_500L) {
                    persistCurrentProgressNow()
                }
                delay(250L)
            }
        }
    }

    private fun stopTimelineTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun cancelPlaybackJobsOnly() {
        activeStartJob?.cancel()
        predictivePlaybackManager?.stop()
        underrunRecoveryJob?.cancel()
    }

    private fun syncTimelineFromPlayer() {
        val player = servicePlayer ?: return
        val state = _playbackState.value
        if (!state.hasActiveDocument || timelineIndex.size == 0) return

        val currentPlaylistPos = player.currentMediaItemIndex
        val syncedChunkIndex = playlistChunkIndices.getOrNull(currentPlaylistPos)
            ?: state.activeChunkIndex
        if (syncedChunkIndex !in state.chunks.indices) return

        val posInChunk = player.currentPosition.coerceAtLeast(0L)
        val globalMs = timelineIndex.globalPositionMs(syncedChunkIndex, posInChunk)
        val totalMs = timelineIndex.totalDurationMs.coerceAtLeast(1L)

        _playbackState.update {
            it.copy(
                activeChunkIndex = syncedChunkIndex,
                currentTimeMs = globalMs,
                totalDurationMs = totalMs,
                remainingTimeMs = (totalMs - globalMs).coerceAtLeast(0L),
                progressFraction = (globalMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
            )
        }
    }

    private fun persistCurrentProgressNow() {
        val state = _playbackState.value
        val docId = state.documentId ?: return
        if (state.chunks.isEmpty()) return

        val chunkStartMs = timelineIndex.startOffsetOf(state.activeChunkIndex)
        val posInChunk = (state.currentTimeMs - chunkStartMs).coerceAtLeast(0L)
        persistProgressExplicit(
            documentId = docId,
            chunkIndex = state.activeChunkIndex,
            positionInChunkMs = posInChunk,
            globalPositionMs = state.currentTimeMs,
            totalDurationMs = timelineIndex.totalDurationMs
        )
    }

    private fun persistProgressExplicit(
        documentId: Long?,
        chunkIndex: Int,
        positionInChunkMs: Long,
        globalPositionMs: Long,
        totalDurationMs: Long
    ) {
        if (documentId == null) return
        lastSavedAtMs = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) {
            runCatching {
                documentRepository.updatePlaybackProgress(
                    documentId = documentId,
                    chunkIndex = chunkIndex,
                    positionInChunkMs = positionInChunkMs,
                    globalPositionMs = globalPositionMs,
                    totalDurationMs = totalDurationMs
                )
            }
        }
    }

    companion object {
        private const val BASE_SYNTHESIS_RATE = 1.0f

        @Volatile
        private var INSTANCE: AudiobookPlaybackCoordinator? = null

        fun getInstance(context: Context): AudiobookPlaybackCoordinator {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AudiobookPlaybackCoordinator(context.applicationContext).also {
                    INSTANCE = it
                }
            }
        }
    }
}
