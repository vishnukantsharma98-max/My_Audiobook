package com.example.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class AudioCacheKey(
    val text: String,
    val voiceId: String,
    val languageCode: String,
    val synthesisSpeed: Float,
    val pitch: Float
) {
    val hash: String by lazy {
        val canonical = buildString {
            append("v2|lang=").append(languageCode.lowercase(Locale.ROOT))
            append("|voice=").append(voiceId)
            append("|speed=").append(String.format(Locale.US, "%.2f", synthesisSpeed))
            append("|pitch=").append(String.format(Locale.US, "%.2f", pitch))
            append("|text=").append(text)
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        digest.joinToString("") { "%02x".format(it) }
    }
}

data class CachedAudioEntry(
    val keyHash: String,
    val file: File,
    val durationMs: Long,
    val fromCache: Boolean
)

/**
 * Content-addressed local disk cache for synthesized TTS passages with:
 * - Deterministic SHA-256 keys covering text, voice, language, speed, and pitch
 * - Concurrent in-flight request deduplication (prevents duplicate synthesis)
 * - Protected active/queued keys so LRU cleanup never deletes playing audio
 * - Storage-aware LRU eviction when cache exceeds budget or free space is low
 */
class AudioChunkCache(
    private val cacheDir: File,
    private val durationReader: (File) -> Long,
    private val performanceMonitor: PlaybackPerformanceMonitor? = null
) {
    private val durationIndex = ConcurrentHashMap<String, Long>()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Result<CachedAudioEntry>>>()
    private val protectedKeys = ConcurrentHashMap.newKeySet<String>()
    private val evictionLock = Any()

    init {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
    }

    fun setProtectedKeys(keys: Set<String>) {
        protectedKeys.clear()
        protectedKeys.addAll(keys)
    }

    fun protectKey(keyHash: String) {
        protectedKeys.add(keyHash)
    }

    fun peekCached(key: AudioCacheKey): CachedAudioEntry? {
        val file = fileForHash(key.hash)
        if (!isValidAudioFile(file)) return null
        val duration = durationIndex[key.hash] ?: durationReader(file).also {
            durationIndex[key.hash] = it
        }
        touchFile(file)
        return CachedAudioEntry(
            keyHash = key.hash,
            file = file,
            durationMs = duration,
            fromCache = true
        )
    }

    fun isCached(key: AudioCacheKey): Boolean = isValidAudioFile(fileForHash(key.hash))

    /**
     * Returns an existing cached entry immediately, joins an in-flight synthesis if one is
     * already running for the exact same key, or runs [synthesizer] once into a temp file
     * and atomically commits it into the cache.
     */
    suspend fun getOrSynthesize(
        key: AudioCacheKey,
        maxCacheBytes: Long,
        synthesizer: suspend (outputFile: File) -> Result<SynthesizedChunkResult>
    ): Result<CachedAudioEntry> {
        peekCached(key)?.let { hit ->
            performanceMonitor?.recordCacheHit()
            return Result.success(hit)
        }

        val myDeferred = CompletableDeferred<Result<CachedAudioEntry>>()
        val existingDeferred = inFlight.putIfAbsent(key.hash, myDeferred)
        if (existingDeferred != null) {
            // Another coroutine is already synthesizing this exact passage; share its result.
            val sharedResult = existingDeferred.await()
            if (sharedResult.isSuccess) {
                performanceMonitor?.recordCacheHit()
            }
            return sharedResult
        }

        performanceMonitor?.recordCacheMiss()
        return try {
            // Re-check disk inside leader in case it finished right before putIfAbsent.
            peekCached(key)?.let { hit ->
                myDeferred.complete(Result.success(hit))
                return Result.success(hit)
            }

            val finalFile = fileForHash(key.hash)
            val tempFile = File(cacheDir, "${key.hash}_${System.nanoTime()}.tmp.wav")
            if (!cacheDir.exists()) cacheDir.mkdirs()

            val synthResult = synthesizer(tempFile)
            val entryResult = synthResult.mapCatching { synthesized ->
                if (!isValidAudioFile(synthesized.file)) {
                    throw IllegalStateException("Synthesized audio file is invalid.")
                }
                if (finalFile.exists()) finalFile.delete()
                val moved = synthesized.file.renameTo(finalFile)
                val targetFile = if (moved) {
                    finalFile
                } else {
                    synthesized.file.copyTo(finalFile, overwrite = true)
                    synthesized.file.delete()
                    finalFile
                }
                touchFile(targetFile)
                durationIndex[key.hash] = synthesized.durationMs
                CachedAudioEntry(
                    keyHash = key.hash,
                    file = targetFile,
                    durationMs = synthesized.durationMs,
                    fromCache = false
                )
            }

            if (entryResult.isFailure && tempFile.exists()) {
                tempFile.delete()
            }

            myDeferred.complete(entryResult)
            if (entryResult.isSuccess) {
                trimCacheIfNeeded(maxCacheBytes)
            }
            entryResult
        } catch (t: Throwable) {
            val failure = Result.failure<CachedAudioEntry>(t)
            myDeferred.complete(failure)
            failure
        } finally {
            inFlight.remove(key.hash, myDeferred)
        }
    }

    suspend fun trimCacheIfNeeded(maxCacheBytes: Long) = withContext(Dispatchers.IO) {
        synchronized(evictionLock) {
            if (!cacheDir.exists()) return@withContext
            val files = cacheDir.listFiles { f ->
                f.isFile && f.name.endsWith(".wav") && !f.name.endsWith(".tmp.wav")
            } ?: return@withContext

            // Tighten effective budget if device storage is getting tight (< 200MB free).
            val usableSpace = runCatching { cacheDir.usableSpace }.getOrDefault(Long.MAX_VALUE)
            val effectiveBudget = if (usableSpace < 200L * 1024L * 1024L) {
                minOf(maxCacheBytes, 16L * 1024L * 1024L)
            } else {
                maxCacheBytes
            }

            var totalBytes = files.sumOf { it.length() }
            if (totalBytes <= effectiveBudget) return@withContext

            // LRU eviction: oldest lastModified first, skipping protected active/queued files.
            val candidates = files.sortedBy { it.lastModified() }
            val targetBytes = (effectiveBudget * 80L) / 100L
            for (file in candidates) {
                if (totalBytes <= targetBytes) break
                val keyHash = file.name.removeSuffix(".wav")
                if (protectedKeys.contains(keyHash) || inFlight.containsKey(keyHash)) continue
                val size = file.length()
                if (file.delete()) {
                    totalBytes -= size
                    durationIndex.remove(keyHash)
                }
            }
        }
    }

    fun currentDiskUsageBytes(): Long {
        if (!cacheDir.exists()) return 0L
        return cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".wav") }
            ?.sumOf { it.length() }
            ?: 0L
    }

    private fun fileForHash(hash: String): File = File(cacheDir, "$hash.wav")

    private fun isValidAudioFile(file: File): Boolean = file.exists() && file.length() > 44L

    private fun touchFile(file: File) {
        runCatching { file.setLastModified(System.currentTimeMillis()) }
    }
}
