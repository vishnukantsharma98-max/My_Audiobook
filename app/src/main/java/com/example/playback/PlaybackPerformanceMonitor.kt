package com.example.playback

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class PlaybackPerformanceSnapshot(
    val lastSynthesisTimeMs: Long = 0L,
    val averageSynthesisTimeMs: Long = 0L,
    val maxSynthesisTimeMs: Long = 0L,
    val totalSynthesizedPassages: Int = 0,
    val bufferedAudioDurationMs: Long = 0L,
    val readyPassageCount: Int = 0,
    val underrunCount: Int = 0,
    val lastTransitionGapMs: Long = 0L,
    val averageTransitionGapMs: Long = 0L,
    val cacheHits: Int = 0,
    val cacheMisses: Int = 0,
    val cacheHitRate: Float = 0f,
    val ttsErrorCount: Int = 0,
    val ttsRetryCount: Int = 0
)

/**
 * Internal lock-free performance monitor for measuring TTS synthesis latency,
 * queued buffer health, transition gaps, cache efficiency, underruns, and errors.
 */
class PlaybackPerformanceMonitor {

    private val totalSynthTimeMs = AtomicLong(0L)
    private val synthCount = AtomicInteger(0)
    private val lastSynthTimeMs = AtomicLong(0L)
    private val maxSynthTimeMs = AtomicLong(0L)

    private val bufferedAudioMs = AtomicLong(0L)
    private val readyPassages = AtomicInteger(0)

    private val underruns = AtomicInteger(0)

    private val totalTransitionGapMs = AtomicLong(0L)
    private val transitionCount = AtomicInteger(0)
    private val lastTransitionGapMs = AtomicLong(0L)

    private val cacheHits = AtomicInteger(0)
    private val cacheMisses = AtomicInteger(0)

    private val ttsErrors = AtomicInteger(0)
    private val ttsRetries = AtomicInteger(0)

    private val _snapshot = MutableStateFlow(PlaybackPerformanceSnapshot())
    val snapshot: StateFlow<PlaybackPerformanceSnapshot> = _snapshot.asStateFlow()

    fun recordSynthesisSuccess(durationMs: Long) {
        val safeMs = durationMs.coerceAtLeast(0L)
        lastSynthTimeMs.set(safeMs)
        totalSynthTimeMs.addAndGet(safeMs)
        synthCount.incrementAndGet()
        maxSynthTimeMs.updateAndGet { current -> maxOf(current, safeMs) }
        publishSnapshot()
    }

    fun recordCacheHit() {
        cacheHits.incrementAndGet()
        publishSnapshot()
    }

    fun recordCacheMiss() {
        cacheMisses.incrementAndGet()
        publishSnapshot()
    }

    fun recordBufferHealth(readyCount: Int, bufferedDurationMs: Long) {
        readyPassages.set(readyCount.coerceAtLeast(0))
        bufferedAudioMs.set(bufferedDurationMs.coerceAtLeast(0L))
        publishSnapshot()
    }

    fun recordPassageTransition(gapMs: Long) {
        val safeGap = gapMs.coerceAtLeast(0L)
        lastTransitionGapMs.set(safeGap)
        totalTransitionGapMs.addAndGet(safeGap)
        transitionCount.incrementAndGet()
        publishSnapshot()
    }

    fun recordUnderrun() {
        underruns.incrementAndGet()
        publishSnapshot()
    }

    fun recordTtsRetry() {
        ttsRetries.incrementAndGet()
        publishSnapshot()
    }

    fun recordTtsError() {
        ttsErrors.incrementAndGet()
        publishSnapshot()
    }

    fun resetSessionMetrics() {
        totalSynthTimeMs.set(0L)
        synthCount.set(0)
        lastSynthTimeMs.set(0L)
        maxSynthTimeMs.set(0L)
        bufferedAudioMs.set(0L)
        readyPassages.set(0)
        underruns.set(0)
        totalTransitionGapMs.set(0L)
        transitionCount.set(0)
        lastTransitionGapMs.set(0L)
        cacheHits.set(0)
        cacheMisses.set(0)
        ttsErrors.set(0)
        ttsRetries.set(0)
        publishSnapshot()
    }

    fun logSummary(tag: String = "AudiobookPerf") {
        val s = _snapshot.value
        runCatching {
            Log.d(
                tag,
                "synthAvg=${s.averageSynthesisTimeMs}ms(last=${s.lastSynthesisTimeMs}ms) " +
                    "ready=${s.readyPassageCount} buf=${s.bufferedAudioDurationMs}ms " +
                    "gapAvg=${s.averageTransitionGapMs}ms underruns=${s.underrunCount} " +
                    "cacheHit=${(s.cacheHitRate * 100).toInt()}%(${s.cacheHits}/${s.cacheHits + s.cacheMisses}) " +
                    "err=${s.ttsErrorCount} retry=${s.ttsRetryCount}"
            )
        }
    }

    private fun publishSnapshot() {
        val sCount = synthCount.get()
        val tCount = transitionCount.get()
        val hits = cacheHits.get()
        val misses = cacheMisses.get()
        val totalLookups = hits + misses

        _snapshot.value = PlaybackPerformanceSnapshot(
            lastSynthesisTimeMs = lastSynthTimeMs.get(),
            averageSynthesisTimeMs = if (sCount > 0) totalSynthTimeMs.get() / sCount else 0L,
            maxSynthesisTimeMs = maxSynthTimeMs.get(),
            totalSynthesizedPassages = sCount,
            bufferedAudioDurationMs = bufferedAudioMs.get(),
            readyPassageCount = readyPassages.get(),
            underrunCount = underruns.get(),
            lastTransitionGapMs = lastTransitionGapMs.get(),
            averageTransitionGapMs = if (tCount > 0) totalTransitionGapMs.get() / tCount else 0L,
            cacheHits = hits,
            cacheMisses = misses,
            cacheHitRate = if (totalLookups > 0) hits.toFloat() / totalLookups.toFloat() else 0f,
            ttsErrorCount = ttsErrors.get(),
            ttsRetryCount = ttsRetries.get()
        )
    }
}
