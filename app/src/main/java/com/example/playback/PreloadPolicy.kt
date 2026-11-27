package com.example.playback

import android.app.ActivityManager
import android.content.Context

data class PreloadWindow(
    val targetAheadPassages: Int,
    val targetAheadWallClockMs: Long,
    val maxExoQueueBehind: Int,
    val maxDiskCacheBytes: Long
)

/**
 * Dynamically adapts preload depth and cache limits based on playback speed (0.5x–4.0x)
 * and device memory constraints.
 */
object PreloadPolicy {

    const val DEFAULT_CACHE_BYTES = 64L * 1024L * 1024L
    const val LOW_MEMORY_CACHE_BYTES = 24L * 1024L * 1024L

    fun compute(
        playbackSpeed: Float,
        isLowMemoryDevice: Boolean,
        availableMemoryRatio: Float = 0.5f
    ): PreloadWindow {
        val speed = playbackSpeed.coerceIn(0.5f, 4.0f)
        val constrained = isLowMemoryDevice || availableMemoryRatio < 0.15f

        val baseAhead = when {
            speed >= 3.25f -> 8
            speed >= 2.25f -> 6
            speed >= 1.5f -> 4
            else -> 3
        }

        val targetAhead = if (constrained) {
            when {
                speed >= 2.5f -> 3
                else -> 2
            }
        } else {
            baseAhead
        }

        // Aim for at least ~25–35s of wall-clock buffered playback ahead so TTS synthesis
        // never stalls playback even during temporary engine slowdowns or 4x speed.
        val wallClockAheadMs = if (constrained) {
            16_000L
        } else {
            when {
                speed >= 3.0f -> 28_000L
                speed >= 2.0f -> 26_000L
                else -> 30_000L
            }
        }

        val behindKeep = if (constrained) 1 else 2
        val cacheBytes = if (constrained) LOW_MEMORY_CACHE_BYTES else DEFAULT_CACHE_BYTES

        return PreloadWindow(
            targetAheadPassages = targetAhead,
            targetAheadWallClockMs = wallClockAheadMs,
            maxExoQueueBehind = behindKeep,
            maxDiskCacheBytes = cacheBytes
        )
    }

    fun inspectDeviceMemory(context: Context): Pair<Boolean, Float> {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return@runCatching false to 0.5f
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            val ratio = if (info.totalMem > 0L) {
                info.availMem.toFloat() / info.totalMem.toFloat()
            } else {
                0.5f
            }
            (am.isLowRamDevice || info.lowMemory) to ratio
        }.getOrDefault(false to 0.5f)
    }
}
