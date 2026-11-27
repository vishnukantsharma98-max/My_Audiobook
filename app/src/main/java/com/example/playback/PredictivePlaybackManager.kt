package com.example.playback

import com.example.domain.TextChunk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.PriorityBlockingQueue

data class PreloadedAudioSegment(
    val chunkIndex: Int,
    val file: File,
    val durationMs: Long,
    val fromCache: Boolean
)

/**
 * Priority-ordered synthesis request queued inside [PredictivePlaybackManager]'s
 * [PriorityBlockingQueue]. Lower [priority] values are synthesized first (e.g.,
 * immediate next segment = 0, second upcoming = 1, third upcoming = 2).
 */
data class SegmentPreloadRequest(
    val generation: Long,
    val chunkIndex: Int,
    val chunk: TextChunk,
    val priority: Int,
    val maxCacheBytes: Long
) : Comparable<SegmentPreloadRequest> {
    override fun compareTo(other: SegmentPreloadRequest): Int {
        // Newer playback/seek generation always preempts stale items.
        val genCmp = other.generation.compareTo(this.generation)
        if (genCmp != 0) return genCmp
        // Lower priority number = higher urgency (0 = immediate next segment).
        val prioCmp = this.priority.compareTo(other.priority)
        if (prioCmp != 0) return prioCmp
        // Tie-break strictly in reading order.
        return this.chunkIndex.compareTo(other.chunkIndex)
    }
}

data class PredictiveBufferState(
    val generation: Long = 0L,
    val activeSegmentIndex: Int = -1,
    val targetBufferSize: Int = PredictivePlaybackManager.DEFAULT_BUFFER_SIZE,
    val pendingQueueSize: Int = 0,
    val synthesizingSegmentIndex: Int? = null,
    val bufferedSegmentIndices: Set<Int> = emptySet(),
    val isRunning: Boolean = false
)

/**
 * Predictive playback buffer manager owned by [TextToSpeechService].
 *
 * Uses a thread-safe [PriorityBlockingQueue] to schedule and maintain a ready buffer of the
 * next [DEFAULT_BUFFER_SIZE] (3) audio segments — expanding dynamically at high playback speeds —
 * synthesizing each upcoming segment in a background coroutine on [workerDispatcher] before the
 * currently playing segment ends so playback transitions occur without audio gaps.
 */
class PredictivePlaybackManager(
    private val synthesizer: suspend (chunkIndex: Int, chunk: TextChunk, maxCacheBytes: Long) -> Result<PreloadedAudioSegment>,
    private val defaultBufferSize: Int = DEFAULT_BUFFER_SIZE,
    private val retryDelayMs: Long = 350L,
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val callbackDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) {
    private val scope = CoroutineScope(SupervisorJob() + workerDispatcher)
    private val stateLock = Any()

    /**
     * Thread-safe priority queue ordering upcoming TTS synthesis tasks by urgency
     * (immediate next segment first, then +2, then +3, etc.).
     */
    private val synthesisQueue = PriorityBlockingQueue<SegmentPreloadRequest>()

    private var workerJob: Job? = null
    private var wakeSignal = Channel<Unit>(Channel.CONFLATED)

    private var currentGeneration: Long = 0L
    private var documentChunks: List<TextChunk> = emptyList()
    private var activeSegmentIndex: Int = -1
    private var targetBufferSize: Int = defaultBufferSize.coerceAtLeast(1)
    private var maxCacheBytes: Long = PreloadPolicy.DEFAULT_CACHE_BYTES

    private val deliveredIndices = mutableSetOf<Int>()
    private val bufferedSegments = mutableMapOf<Int, PreloadedAudioSegment>()
    private var synthesizingIndex: Int? = null
    private var onSegmentReadyCallback: (suspend (generation: Long, segment: PreloadedAudioSegment) -> Unit)? = null

    private val _bufferState = MutableStateFlow(
        PredictiveBufferState(targetBufferSize = targetBufferSize)
    )
    val bufferState: StateFlow<PredictiveBufferState> = _bufferState.asStateFlow()

    /**
     * Starts predictive buffering for a playback session at [activeIndex], enqueueing the next
     * [bufferSize] (default 3) audio segments into the [PriorityBlockingQueue] so background
     * synthesis runs immediately while [activeIndex] plays.
     */
    fun start(
        generation: Long,
        chunks: List<TextChunk>,
        activeIndex: Int,
        alreadyQueuedIndices: Collection<Int>,
        bufferSize: Int = defaultBufferSize,
        maxDiskCacheBytes: Long = PreloadPolicy.DEFAULT_CACHE_BYTES,
        onSegmentReady: suspend (generation: Long, segment: PreloadedAudioSegment) -> Unit
    ) {
        val prevJob: Job?
        val signal = Channel<Unit>(Channel.CONFLATED)

        synchronized(stateLock) {
            prevJob = workerJob
            currentGeneration = generation
            documentChunks = chunks
            activeSegmentIndex = activeIndex
            targetBufferSize = bufferSize.coerceAtLeast(1)
            maxCacheBytes = maxDiskCacheBytes
            deliveredIndices.clear()
            deliveredIndices.addAll(alreadyQueuedIndices)
            bufferedSegments.clear()
            synthesizingIndex = null
            onSegmentReadyCallback = onSegmentReady
            wakeSignal = signal

            synthesisQueue.clear()
            rebuildPriorityQueueLocked(generation)
            publishStateLocked(isRunning = true)
        }
        prevJob?.cancel()

        val launchedJob = scope.launch {
            runBackgroundSynthesisLoop(generation, signal)
        }
        synchronized(stateLock) {
            if (currentGeneration == generation) {
                workerJob = launchedJob
            } else {
                launchedJob.cancel()
            }
        }
        signal.trySend(Unit)
    }

    /**
     * Advances the sliding 3-segment buffer when ExoPlayer transitions to [newActiveIndex],
     * pruning old references and enqueueing the newly exposed upcoming segment into the
     * [PriorityBlockingQueue] immediately.
     */
    fun onSegmentStarted(
        newActiveIndex: Int,
        bufferSize: Int? = null,
        maxDiskCacheBytes: Long? = null
    ) {
        val signalToWake: Channel<Unit>
        synchronized(stateLock) {
            activeSegmentIndex = newActiveIndex
            if (bufferSize != null) {
                targetBufferSize = bufferSize.coerceAtLeast(1)
            }
            if (maxDiskCacheBytes != null) {
                maxCacheBytes = maxDiskCacheBytes
            }
            val minKeep = (newActiveIndex - 2).coerceAtLeast(0)
            bufferedSegments.keys.removeAll { it < minKeep }
            deliveredIndices.removeAll { it < minKeep }

            rebuildPriorityQueueLocked(currentGeneration)
            signalToWake = wakeSignal
            publishStateLocked(isRunning = workerJob?.isActive == true)
        }
        signalToWake.trySend(Unit)
    }

    /**
     * Dynamically adjusts the lookahead buffer size (e.g., expanding when speed rises from 1x
     * to 2x–4x) and enqueues additional upcoming segments into the [PriorityBlockingQueue].
     */
    fun updateBufferTarget(bufferSize: Int, maxDiskCacheBytes: Long) {
        val signalToWake: Channel<Unit>
        synchronized(stateLock) {
            targetBufferSize = bufferSize.coerceAtLeast(1)
            maxCacheBytes = maxDiskCacheBytes
            rebuildPriorityQueueLocked(currentGeneration)
            signalToWake = wakeSignal
            publishStateLocked(isRunning = workerJob?.isActive == true)
        }
        signalToWake.trySend(Unit)
    }

    /**
     * Enqueues a specific segment with [PRIORITY_URGENT] so the [PriorityBlockingQueue]
     * synthesizes it ahead of regular lookahead segments (e.g., imminent seek or underrun recovery).
     */
    fun enqueueUrgentSegment(segmentIndex: Int) {
        val signalToWake: Channel<Unit>?
        synchronized(stateLock) {
            val chunk = documentChunks.getOrNull(segmentIndex) ?: return
            if (segmentIndex in deliveredIndices || synthesizingIndex == segmentIndex) return
            synthesisQueue.removeIf { it.chunkIndex == segmentIndex }
            synthesisQueue.offer(
                SegmentPreloadRequest(
                    generation = currentGeneration,
                    chunkIndex = segmentIndex,
                    chunk = chunk,
                    priority = PRIORITY_URGENT,
                    maxCacheBytes = maxCacheBytes
                )
            )
            signalToWake = wakeSignal
            publishStateLocked(isRunning = workerJob?.isActive == true)
        }
        signalToWake?.trySend(Unit)
    }

    /**
     * Records a segment already queued externally (e.g., via underrun recovery) so it is not
     * synthesized or delivered twice.
     */
    fun markSegmentDelivered(generation: Long, segment: PreloadedAudioSegment) {
        val signalToWake: Channel<Unit>?
        synchronized(stateLock) {
            if (generation != currentGeneration) return
            deliveredIndices.add(segment.chunkIndex)
            bufferedSegments[segment.chunkIndex] = segment
            synthesisQueue.removeIf { it.chunkIndex == segment.chunkIndex }
            rebuildPriorityQueueLocked(generation)
            signalToWake = wakeSignal
            publishStateLocked(isRunning = workerJob?.isActive == true)
        }
        signalToWake?.trySend(Unit)
    }

    fun getBufferedSegment(chunkIndex: Int): PreloadedAudioSegment? = synchronized(stateLock) {
        bufferedSegments[chunkIndex]
    }

    fun pendingRequestSnapshot(): List<SegmentPreloadRequest> = synchronized(stateLock) {
        synthesisQueue.toList().sorted()
    }

    fun stop() {
        val jobToCancel: Job?
        synchronized(stateLock) {
            currentGeneration++
            jobToCancel = workerJob
            workerJob = null
            synthesizingIndex = null
            synthesisQueue.clear()
            deliveredIndices.clear()
            bufferedSegments.clear()
            onSegmentReadyCallback = null
            publishStateLocked(isRunning = false)
        }
        jobToCancel?.cancel()
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private suspend fun runBackgroundSynthesisLoop(generation: Long, signal: Channel<Unit>) {
        while (scope.isActive) {
            val request = pollNextValidRequest(generation)
            if (request == null) {
                if (!isCurrentGeneration(generation)) break
                // Buffer of next 3+ segments is full — suspend at 0% CPU until woken.
                signal.receive()
                continue
            }

            val result = try {
                synthesizer(request.chunkIndex, request.chunk, request.maxCacheBytes)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Result.failure(t)
            }

            if (!scope.isActive || !isCurrentGeneration(generation)) break

            result.onSuccess { segment ->
                val callback = synchronized(stateLock) {
                    if (generation != currentGeneration) {
                        null
                    } else {
                        synthesizingIndex = null
                        deliveredIndices.add(segment.chunkIndex)
                        bufferedSegments[segment.chunkIndex] = segment
                        rebuildPriorityQueueLocked(generation)
                        publishStateLocked(isRunning = true)
                        onSegmentReadyCallback
                    }
                }
                if (callback != null) {
                    withContext(callbackDispatcher) {
                        if (isCurrentGeneration(generation)) {
                            callback(generation, segment)
                        }
                    }
                }
            }.onFailure {
                synchronized(stateLock) {
                    if (generation == currentGeneration) {
                        synthesizingIndex = null
                        // Re-enqueue failed segment into PriorityBlockingQueue with its priority intact
                        // so transient TTS errors recover without ever skipping a segment.
                        if (request.chunkIndex !in deliveredIndices) {
                            synthesisQueue.offer(request)
                        }
                        publishStateLocked(isRunning = true)
                    }
                }
                delay(retryDelayMs)
            }
        }
    }

    private fun pollNextValidRequest(generation: Long): SegmentPreloadRequest? {
        synchronized(stateLock) {
            if (generation != currentGeneration) return null
            while (true) {
                val head = synthesisQueue.poll() ?: run {
                    synthesizingIndex = null
                    publishStateLocked(isRunning = true)
                    return null
                }
                if (head.generation != generation) continue
                if (head.chunkIndex in deliveredIndices) continue
                synthesizingIndex = head.chunkIndex
                publishStateLocked(isRunning = true)
                return head
            }
        }
    }

    private fun rebuildPriorityQueueLocked(generation: Long) {
        if (generation != currentGeneration) return
        if (documentChunks.isEmpty() || activeSegmentIndex < 0) {
            synthesisQueue.clear()
            return
        }

        val windowStart = activeSegmentIndex + 1
        val windowEnd = minOf(documentChunks.lastIndex, activeSegmentIndex + targetBufferSize)

        // Preserve any explicit urgent requests that haven't been delivered yet.
        val urgentPending = synthesisQueue.filter {
            it.generation == generation &&
                it.priority == PRIORITY_URGENT &&
                it.chunkIndex !in deliveredIndices &&
                it.chunkIndex != synthesizingIndex
        }
        synthesisQueue.clear()
        urgentPending.forEach { synthesisQueue.offer(it) }
        val urgentIndices = urgentPending.mapTo(mutableSetOf()) { it.chunkIndex }

        if (windowStart <= windowEnd) {
            for (idx in windowStart..windowEnd) {
                if (idx in deliveredIndices || idx == synthesizingIndex || idx in urgentIndices) continue
                synthesisQueue.offer(
                    SegmentPreloadRequest(
                        generation = generation,
                        chunkIndex = idx,
                        chunk = documentChunks[idx],
                        priority = idx - windowStart, // 0 = next segment, 1 = +2, 2 = +3
                        maxCacheBytes = maxCacheBytes
                    )
                )
            }
        }
    }

    private fun isCurrentGeneration(generation: Long): Boolean = synchronized(stateLock) {
        generation == currentGeneration
    }

    private fun publishStateLocked(isRunning: Boolean) {
        val aheadBuffered = deliveredIndices
            .filter { it > activeSegmentIndex }
            .toSet()
        _bufferState.value = PredictiveBufferState(
            generation = currentGeneration,
            activeSegmentIndex = activeSegmentIndex,
            targetBufferSize = targetBufferSize,
            pendingQueueSize = synthesisQueue.size,
            synthesizingSegmentIndex = synthesizingIndex,
            bufferedSegmentIndices = aheadBuffered,
            isRunning = isRunning
        )
    }

    companion object {
        /** Default lookahead buffer depth: maintain the next 3 audio segments ready ahead. */
        const val DEFAULT_BUFFER_SIZE = 3
        /** Priority assigned to urgent on-demand preload requests. */
        const val PRIORITY_URGENT = -1
    }
}
