package com.example

import com.example.domain.DetectedLanguage
import com.example.domain.TextChunk
import com.example.domain.TextProcessor
import com.example.playback.AudioCacheKey
import com.example.playback.AudioChunkCache
import com.example.playback.ChunkTimelineIndex
import com.example.playback.PlaybackPerformanceMonitor
import com.example.playback.PredictivePlaybackManager
import com.example.playback.PreloadPolicy
import com.example.playback.PreloadedAudioSegment
import com.example.playback.SegmentPreloadRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.PriorityBlockingQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class PlaybackOptimizationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // -------------------------------------------------------------------------
    // 1. Long-document chunking: 30-min, 1-hr, 2-hr (Hindi, English, Mixed)
    // -------------------------------------------------------------------------

    @Test
    fun chunks30Min1HrAnd2HrEnglishDocumentsWithoutDroppingOrReorderingText() {
        val englishParagraph =
            "Dr. Sharma arrived at 3.14 p.m. with Mr. Verma to review the quiet audiobook engine. " +
                "Each passage flows naturally into the next, e.g. without awkward mid-sentence pauses! " +
                "Did the double buffer keep playback steady across every single chapter? Yes, seamlessly.\n\n"

        // Approx reading speed ~900 chars/min => 30 min ~27k, 1 hr ~54k, 2 hr ~108k chars
        val targetSizes = listOf(27_000, 54_000, 108_000)
        for (targetChars in targetSizes) {
            val doc = buildDocumentToLength(englishParagraph, targetChars)
            val startNs = System.nanoTime()
            val chunks = TextProcessor.splitIntoChunks(doc, DetectedLanguage.ENGLISH)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

            assertTrue("Chunks should not be empty for $targetChars chars", chunks.size > 100)
            assertTrue("Chunking $targetChars chars took too long (${elapsedMs}ms)", elapsedMs < 2_500L)

            // Verify fast-start first chunk and balanced steady-state sizing
            assertTrue("First chunk should be compact for fast start", chunks.first().text.length <= 200)
            assertTrue("Chunks should stay reasonably sized", chunks.all { it.text.length <= 320 })

            // Verify strict sequential indexing and no dropped words/markers
            chunks.forEachIndexed { idx, chunk ->
                assertEquals(idx, chunk.index)
                assertTrue(chunk.text.isNotBlank())
                assertTrue(chunk.durationMs > 0L)
            }

            // Abbreviations and decimals must NOT be split mid-token
            assertFalse("Should not split after Dr.", chunks.any { it.text.endsWith("Dr.") })
            assertFalse("Should not split after Mr.", chunks.any { it.text.endsWith("Mr.") })
            assertFalse("Should not split decimal 3.14", chunks.any { it.text.endsWith("3.") })

            // Total non-whitespace characters preserved in order
            val inputCompact = doc.filter { !it.isWhitespace() }
            val outputCompact = chunks.joinToString("") { it.text }.filter { !it.isWhitespace() }
            assertEquals("No text lost or duplicated for $targetChars chars", inputCompact, outputCompact)
        }
    }

    @Test
    fun chunksHindiOnlyAndMixedHindiEnglishLongDocumentsOnNaturalBoundaries() {
        val hindiParagraph =
            "नमस्ते दोस्तों, यह मेरी व्यक्तिगत ऑडियोबुक है। आज हम एक शांत और सुंदर कहानी सुनेंगे। " +
                "क्या हर वाक्य बिना किसी रुकावट के अगले वाक्य से जुड़ रहा है? हाँ, बिल्कुल सहजता से॥\n\n"

        val mixedParagraph =
            "आज हम Android Media3 और ExoPlayer के बारे में समझेंगे। " +
                "Double buffering keeps Buffer A playing while Buffer B prepares smoothly. " +
                "इसके बाद हम 2.5x और 4.0x स्पीड पर भी बिना रुके सुन सकते हैं!\n\n"

        val hindi1Hr = buildDocumentToLength(hindiParagraph, 54_000)
        val hindiChunks = TextProcessor.splitIntoChunks(hindi1Hr, DetectedLanguage.HINDI)
        assertTrue(hindiChunks.size > 150)
        assertEquals(DetectedLanguage.HINDI, TextProcessor.detectLanguage(hindi1Hr))
        assertEquals(
            hindi1Hr.filter { !it.isWhitespace() },
            hindiChunks.joinToString("") { it.text }.filter { !it.isWhitespace() }
        )
        // Hindi sentences split cleanly on purna viram / double danda / question mark
        assertTrue(
            hindiChunks.dropLast(1).count {
                it.text.endsWith("।") || it.text.endsWith("॥") || it.text.endsWith("?") || it.text.endsWith("!")
            } > hindiChunks.size * 0.9
        )

        val mixed2Hr = buildDocumentToLength(mixedParagraph, 108_000)
        val mixedChunks = TextProcessor.splitIntoChunks(mixed2Hr, DetectedLanguage.HINDI)
        assertTrue(mixedChunks.size > 300)
        assertEquals(
            mixed2Hr.filter { !it.isWhitespace() },
            mixedChunks.joinToString("") { it.text }.filter { !it.isWhitespace() }
        )
    }

    // -------------------------------------------------------------------------
    // 2. ChunkTimelineIndex: 2-hour timeline + repeated +/-10s seeks
    // -------------------------------------------------------------------------

    @Test
    fun timelineIndexSupportsAccurateFastSeeksAndMeasuredDurationUpdatesOn2HrBook() {
        val doc = buildDocumentToLength(
            "Chapter listening stays continuous across every passage without delay. ",
            108_000
        )
        val chunks = TextProcessor.splitIntoChunks(doc, DetectedLanguage.ENGLISH)
        val index = ChunkTimelineIndex(chunks)

        val initialTotal = index.totalDurationMs
        assertTrue("2-hour doc should have large total duration", initialTotal > 1_000_000L)

        // Update several measured durations and verify prefix sums stay exact
        assertTrue(index.updateDuration(0, 4_250L))
        assertTrue(index.updateDuration(10, 8_800L))
        assertTrue(index.updateDuration(chunks.lastIndex, 5_100L))
        assertEquals(4_250L, index.startOffsetOf(1))

        // Simulate 100 rapid forward/backward 10s seeks and verify exact round-trip invariants
        var cursorMs = 0L
        val totalMs = index.totalDurationMs
        repeat(50) {
            cursorMs = (cursorMs + 10_000L).coerceAtMost(totalMs)
            val (chunkIdx, offset) = index.locateGlobalPosition(cursorMs)
            assertEquals(cursorMs, index.globalPositionMs(chunkIdx, offset))
        }
        repeat(50) {
            cursorMs = (cursorMs - 10_000L).coerceAtLeast(0L)
            val (chunkIdx, offset) = index.locateGlobalPosition(cursorMs)
            assertEquals(cursorMs, index.globalPositionMs(chunkIdx, offset))
        }
        assertEquals(0L, cursorMs)

        // Clamping beyond bounds
        assertEquals(0 to 0L, index.locateGlobalPosition(-5_000L))
        val (endIdx, endOffset) = index.locateGlobalPosition(totalMs + 99_999L)
        assertEquals(chunks.lastIndex, endIdx)
        assertEquals(index.durationOf(chunks.lastIndex), endOffset)
    }

    // -------------------------------------------------------------------------
    // 3. AudioChunkCache: key uniqueness, deduplication, safe LRU eviction
    // -------------------------------------------------------------------------

    @Test
    fun cacheKeyDistinguishesTextVoiceLanguageSpeedAndPitch() {
        val base = AudioCacheKey("Hello world.", "en-voice-1", "en", 1.0f, 1.0f)
        val diffText = AudioCacheKey("Hello world!", "en-voice-1", "en", 1.0f, 1.0f)
        val diffVoice = AudioCacheKey("Hello world.", "en-voice-2", "en", 1.0f, 1.0f)
        val diffLang = AudioCacheKey("Hello world.", "en-voice-1", "hi", 1.0f, 1.0f)
        val diffSpeed = AudioCacheKey("Hello world.", "en-voice-1", "en", 1.25f, 1.0f)
        val diffPitch = AudioCacheKey("Hello world.", "en-voice-1", "en", 1.0f, 1.2f)

        val allHashes = setOf(
            base.hash,
            diffText.hash,
            diffVoice.hash,
            diffLang.hash,
            diffSpeed.hash,
            diffPitch.hash
        )
        assertEquals(6, allHashes.size)
        assertNotEquals(base.hash, diffPitch.hash)
    }

    @Test
    fun cacheDeduplicatesConcurrentSynthesisAndReusesCachedAudio() = runBlocking {
        val cacheDir = tempFolder.newFolder("dedup_cache")
        val monitor = PlaybackPerformanceMonitor()
        val cache = AudioChunkCache(
            cacheDir = cacheDir,
            durationReader = { 3_200L },
            performanceMonitor = monitor
        )
        val key = AudioCacheKey("यह पहला वाक्य है।", "hi-female-1", "hi", 1.0f, 1.0f)
        val synthExecutions = AtomicInteger(0)

        // Fire 6 concurrent callers requesting the exact same passage
        val results = (1..6).map {
            async {
                cache.getOrSynthesize(key, maxCacheBytes = 10L * 1024L * 1024L) { tempFile ->
                    synthExecutions.incrementAndGet()
                    delay(40L)
                    tempFile.writeBytes(ByteArray(1_024) { 0x2A })
                    Result.success(
                        com.example.playback.SynthesizedChunkResult(
                            file = tempFile,
                            durationMs = 3_200L
                        )
                    )
                }
            }
        }.awaitAll()

        assertEquals("Synthesizer must execute strictly once for concurrent callers", 1, synthExecutions.get())
        assertTrue(results.all { it.isSuccess })
        assertTrue(results.all { it.getOrThrow().file.exists() && it.getOrThrow().durationMs == 3_200L })

        // Subsequent replay / seek hits cache with 0 synthesis
        val replayResult = cache.getOrSynthesize(key, maxCacheBytes = 10L * 1024L * 1024L) {
            synthExecutions.incrementAndGet()
            Result.failure(IllegalStateException("Should not re-synthesize cached passage"))
        }
        assertTrue(replayResult.isSuccess)
        assertEquals(1, synthExecutions.get())
        assertTrue("Cache hit rate should reflect hits", monitor.snapshot.value.cacheHits >= 1)
    }

    @Test
    fun cacheLruEvictionRespectsBudgetWhileProtectingActivePassages() = runBlocking {
        val cacheDir = tempFolder.newFolder("lru_cache")
        val monitor = PlaybackPerformanceMonitor()
        val cache = AudioChunkCache(
            cacheDir = cacheDir,
            durationReader = { 2_000L },
            performanceMonitor = monitor
        )

        val keys = (0 until 6).map { idx ->
            AudioCacheKey("Passage number $idx for LRU check.", "en-v1", "en", 1.0f, 1.0f)
        }

        // Protect passage 0 (active) and passage 1 (next buffered)
        cache.setProtectedKeys(setOf(keys[0].hash, keys[1].hash))

        // Write 6 chunks of 10 KB each under a 30 KB budget
        val maxBudget = 30_000L
        keys.forEachIndexed { idx, key ->
            val res = cache.getOrSynthesize(key, maxCacheBytes = maxBudget) { tempFile ->
                tempFile.writeBytes(ByteArray(10_000) { idx.toByte() })
                Result.success(
                    com.example.playback.SynthesizedChunkResult(
                        file = tempFile,
                        durationMs = 2_000L
                    )
                )
            }
            assertTrue(res.isSuccess)
            // Ensure monotonic lastModified ordering on filesystem
            res.getOrThrow().file.setLastModified(1_000_000L + idx * 1_000L)
        }

        cache.trimCacheIfNeeded(maxBudget)

        // Protected chunks MUST survive eviction even though they are oldest!
        assertTrue("Active chunk 0 must never be evicted", cache.isCached(keys[0]))
        assertTrue("Buffered chunk 1 must never be evicted", cache.isCached(keys[1]))

        // Unprotected oldest chunks should be evicted to fit budget
        val remainingFiles = cacheDir.listFiles { f -> f.extension == "wav" }?.toList().orEmpty()
        val remainingBytes = remainingFiles.sumOf { it.length() }
        assertTrue(
            "Cache size ($remainingBytes) should shrink within budget ($maxBudget)",
            remainingBytes <= maxBudget
        )
    }

    // -------------------------------------------------------------------------
    // 4. PreloadPolicy: 0.5x -> 4.0x dynamic preloading & low-memory clamping
    // -------------------------------------------------------------------------

    @Test
    fun preloadPolicyScalesUpForHighSpeedsAndScalesDownOnLowMemoryDevices() {
        val w05 = PreloadPolicy.compute(0.5f, isLowMemoryDevice = false, availableMemoryRatio = 0.6f)
        val w10 = PreloadPolicy.compute(1.0f, isLowMemoryDevice = false, availableMemoryRatio = 0.6f)
        val w20 = PreloadPolicy.compute(2.0f, isLowMemoryDevice = false, availableMemoryRatio = 0.6f)
        val w30 = PreloadPolicy.compute(3.0f, isLowMemoryDevice = false, availableMemoryRatio = 0.6f)
        val w40 = PreloadPolicy.compute(4.0f, isLowMemoryDevice = false, availableMemoryRatio = 0.6f)

        assertTrue(w05.targetAheadPassages >= 3)
        assertTrue(w10.targetAheadPassages >= 3)
        assertTrue("2x speed should buffer more than 1x", w20.targetAheadPassages > w10.targetAheadPassages)
        assertTrue("3x speed should buffer >= 2x", w30.targetAheadPassages >= w20.targetAheadPassages)
        assertTrue("4x speed should buffer >= 3x", w40.targetAheadPassages >= w30.targetAheadPassages)
        assertTrue("4x speed should buffer at least 6 passages", w40.targetAheadPassages >= 6)

        // Low-memory device clamping
        val lowMem1x = PreloadPolicy.compute(1.0f, isLowMemoryDevice = true, availableMemoryRatio = 0.1f)
        val lowMem4x = PreloadPolicy.compute(4.0f, isLowMemoryDevice = true, availableMemoryRatio = 0.1f)
        assertTrue(lowMem1x.targetAheadPassages in 2..3)
        assertTrue(lowMem4x.targetAheadPassages in 2..3)
        assertTrue(lowMem4x.maxDiskCacheBytes < w40.maxDiskCacheBytes)
    }

    // -------------------------------------------------------------------------
    // 5. PlaybackPerformanceMonitor telemetry verification
    // -------------------------------------------------------------------------

    @Test
    fun performanceMonitorTracksSynthesisLatencyBufferUnderrunsAndCacheHitRate() {
        val monitor = PlaybackPerformanceMonitor()

        monitor.recordSynthesisSuccess(120L)
        monitor.recordSynthesisSuccess(240L)
        monitor.recordBufferHealth(readyCount = 4, bufferedDurationMs = 26_000L)
        monitor.recordPassageTransition(0L) // Gapless transition
        monitor.recordPassageTransition(0L)
        monitor.recordCacheHit()
        monitor.recordCacheHit()
        monitor.recordCacheHit()
        monitor.recordCacheMiss()
        monitor.recordTtsRetry()
        monitor.recordTtsError()
        monitor.recordUnderrun()

        val snap = monitor.snapshot.value
        assertEquals(2, snap.totalSynthesizedPassages)
        assertEquals(240L, snap.lastSynthesisTimeMs)
        assertEquals(180L, snap.averageSynthesisTimeMs)
        assertEquals(240L, snap.maxSynthesisTimeMs)
        assertEquals(4, snap.readyPassageCount)
        assertEquals(26_000L, snap.bufferedAudioDurationMs)
        assertEquals(1, snap.underrunCount)
        assertEquals(0L, snap.lastTransitionGapMs)
        assertEquals(0L, snap.averageTransitionGapMs)
        assertEquals(3, snap.cacheHits)
        assertEquals(1, snap.cacheMisses)
        assertEquals(0.75f, snap.cacheHitRate, 0.001f)
        assertEquals(1, snap.ttsRetryCount)
        assertEquals(1, snap.ttsErrorCount)

        monitor.resetSessionMetrics()
        val afterReset = monitor.snapshot.value
        assertEquals(0, afterReset.underrunCount)
        assertEquals(0, afterReset.readyPassageCount)
        assertEquals(0, afterReset.cacheHits)
    }

    // -------------------------------------------------------------------------
    // 6. PredictivePlaybackManager (PriorityBlockingQueue): 3-segment buffer
    // -------------------------------------------------------------------------

    @Test
    fun priorityBlockingQueueOrdersUrgentAndImmediateSegmentsFirst() {
        val queue = PriorityBlockingQueue<SegmentPreloadRequest>()
        fun chunk(i: Int) = TextChunk(i, "Segment $i.", i * 10, (i + 1) * 10, 2_000L)

        // Enqueue out of order with mixed priorities and generations
        queue.offer(SegmentPreloadRequest(generation = 1L, chunkIndex = 3, chunk = chunk(3), priority = 2, maxCacheBytes = 10_000L))
        queue.offer(SegmentPreloadRequest(generation = 1L, chunkIndex = 1, chunk = chunk(1), priority = 0, maxCacheBytes = 10_000L))
        queue.offer(SegmentPreloadRequest(generation = 1L, chunkIndex = 2, chunk = chunk(2), priority = 1, maxCacheBytes = 10_000L))
        queue.offer(SegmentPreloadRequest(generation = 1L, chunkIndex = 5, chunk = chunk(5), priority = PredictivePlaybackManager.PRIORITY_URGENT, maxCacheBytes = 10_000L))
        queue.offer(SegmentPreloadRequest(generation = 2L, chunkIndex = 7, chunk = chunk(7), priority = 0, maxCacheBytes = 10_000L))

        val dequeuedIndices = generateSequence { queue.poll() }.map { it.chunkIndex }.toList()
        // Newer generation (2) first, then urgent (-1), then immediate next (0 -> 1 -> 2)
        assertEquals(listOf(7, 5, 1, 2, 3), dequeuedIndices)
    }

    @Test
    fun predictivePlaybackManagerMaintainsThreeSegmentBufferAndSlidesAhead() = runBlocking {
        val outDir = tempFolder.newFolder("predictive_manager_3")
        val chunks = (0 until 8).map { idx ->
            TextChunk(
                index = idx,
                text = "Sentence number $idx.",
                startCharOffset = idx * 25,
                endCharOffset = (idx + 1) * 25,
                durationMs = 3_000L
            )
        }
        val deliveredOrder = mutableListOf<Int>()
        val synthesizedOrder = mutableListOf<Int>()

        val manager = PredictivePlaybackManager(
            synthesizer = { chunkIdx, _, _ ->
                delay(15L)
                synchronized(synthesizedOrder) { synthesizedOrder.add(chunkIdx) }
                val file = File(outDir, "segment_$chunkIdx.wav").apply {
                    writeBytes(ByteArray(128) { chunkIdx.toByte() })
                }
                Result.success(PreloadedAudioSegment(chunkIdx, file, 3_000L, fromCache = false))
            },
            defaultBufferSize = PredictivePlaybackManager.DEFAULT_BUFFER_SIZE,
            retryDelayMs = 10L,
            workerDispatcher = Dispatchers.Default,
            callbackDispatcher = Dispatchers.Default
        )

        try {
            // While segment 0 plays, PriorityBlockingQueue synthesizes next 3 segments (1, 2, 3) asynchronously
            manager.start(
                generation = 1L,
                chunks = chunks,
                activeIndex = 0,
                alreadyQueuedIndices = listOf(0),
                bufferSize = 3
            ) { _, segment ->
                synchronized(deliveredOrder) { deliveredOrder.add(segment.chunkIndex) }
            }

            withTimeout(3_000L) {
                while (synchronized(deliveredOrder) { deliveredOrder.size < 3 }) {
                    delay(10L)
                }
            }
            // Verify buffer caps at 3 segments ahead until playback advances
            delay(80L)
            assertEquals(listOf(1, 2, 3), synchronized(deliveredOrder) { deliveredOrder.toList() })
            assertEquals(setOf(1, 2, 3), manager.bufferState.value.bufferedSegmentIndices)
            assertTrue(manager.getBufferedSegment(1)?.file?.exists() == true)
            assertTrue(manager.getBufferedSegment(3)?.file?.exists() == true)

            // Segment 0 finishes -> segment 1 starts -> PriorityBlockingQueue immediately buffers segment 4
            manager.onSegmentStarted(newActiveIndex = 1)
            withTimeout(3_000L) {
                while (synchronized(deliveredOrder) { 4 !in deliveredOrder }) {
                    delay(10L)
                }
            }
            assertEquals(listOf(1, 2, 3, 4), synchronized(deliveredOrder) { deliveredOrder.toList() })

            // Speed ramps up -> expanding buffer target to 5 immediately buffers segments 5 and 6
            manager.updateBufferTarget(bufferSize = 5, maxDiskCacheBytes = PreloadPolicy.DEFAULT_CACHE_BYTES)
            withTimeout(3_000L) {
                while (synchronized(deliveredOrder) { deliveredOrder.size < 6 }) {
                    delay(10L)
                }
            }
            assertEquals(listOf(1, 2, 3, 4, 5, 6), synchronized(deliveredOrder) { deliveredOrder.toList() })
            assertEquals(listOf(1, 2, 3, 4, 5, 6), synchronized(synthesizedOrder) { synthesizedOrder.toList() })
        } finally {
            manager.release()
        }
    }

    @Test
    fun predictivePlaybackManagerRequeuesFailedSegmentAndCancelsOnSeek() = runBlocking {
        val outDir = tempFolder.newFolder("predictive_manager_retry")
        val chunks = (0 until 10).map { idx ->
            TextChunk(
                index = idx,
                text = "Passage $idx for retry check.",
                startCharOffset = idx * 30,
                endCharOffset = (idx + 1) * 30,
                durationMs = 2_500L
            )
        }
        val chunk2Attempts = AtomicInteger(0)
        val deliveredGen1 = mutableListOf<Int>()
        val deliveredGen2 = mutableListOf<Int>()

        val manager = PredictivePlaybackManager(
            synthesizer = { chunkIdx, _, _ ->
                delay(10L)
                if (chunkIdx == 2 && chunk2Attempts.incrementAndGet() == 1) {
                    return@PredictivePlaybackManager Result.failure(IllegalStateException("Transient TTS hiccup"))
                }
                val file = File(outDir, "segment_$chunkIdx.wav").apply {
                    writeBytes(ByteArray(128) { chunkIdx.toByte() })
                }
                Result.success(PreloadedAudioSegment(chunkIdx, file, 2_500L, fromCache = false))
            },
            defaultBufferSize = 3,
            retryDelayMs = 15L,
            workerDispatcher = Dispatchers.Default,
            callbackDispatcher = Dispatchers.Default
        )

        try {
            manager.start(
                generation = 1L,
                chunks = chunks,
                activeIndex = 0,
                alreadyQueuedIndices = listOf(0),
                bufferSize = 3
            ) { _, segment ->
                synchronized(deliveredGen1) { deliveredGen1.add(segment.chunkIndex) }
            }

            withTimeout(3_000L) {
                while (synchronized(deliveredGen1) { deliveredGen1.size < 3 }) {
                    delay(10L)
                }
            }
            // Segment 2 re-queued into PriorityBlockingQueue with priority 1 and arrived before segment 3
            assertEquals(2, chunk2Attempts.get())
            assertEquals(listOf(1, 2, 3), synchronized(deliveredGen1) { deliveredGen1.toList() })

            // Seek to segment 6 -> clears old queue items and buffers 7, 8, 9 cleanly
            manager.start(
                generation = 2L,
                chunks = chunks,
                activeIndex = 6,
                alreadyQueuedIndices = listOf(6),
                bufferSize = 3
            ) { gen, segment ->
                if (gen == 2L) {
                    synchronized(deliveredGen2) { deliveredGen2.add(segment.chunkIndex) }
                }
            }

            withTimeout(3_000L) {
                while (synchronized(deliveredGen2) { deliveredGen2.size < 3 }) {
                    delay(10L)
                }
            }
            assertEquals(listOf(7, 8, 9), synchronized(deliveredGen2) { deliveredGen2.toList() })
        } finally {
            manager.release()
        }
    }

    private fun buildDocumentToLength(paragraph: String, minChars: Int): String {
        val sb = StringBuilder(minChars + paragraph.length)
        var chapter = 1
        while (sb.length < minChars) {
            sb.append(paragraph)
            chapter++
        }
        return sb.toString()
    }
}
