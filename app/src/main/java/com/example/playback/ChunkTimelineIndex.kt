package com.example.playback

import com.example.domain.TextChunk

/**
 * O(1) prefix-sum & O(log N) binary-search timeline index over document chunks.
 * Eliminates repeated O(N) list allocations on 250ms ticks and rapid seeks on multi-hour books.
 */
class ChunkTimelineIndex(chunks: List<TextChunk>) {

    private var durationsMs: LongArray = LongArray(chunks.size) { chunks[it].durationMs.coerceAtLeast(1L) }
    private var startOffsetsMs: LongArray = LongArray(chunks.size)
    var totalDurationMs: Long = 0L
        private set

    init {
        rebuildOffsetsFrom(0)
    }

    val size: Int get() = durationsMs.size

    fun startOffsetOf(chunkIndex: Int): Long {
        if (chunkIndex !in startOffsetsMs.indices) return 0L
        return startOffsetsMs[chunkIndex]
    }

    fun durationOf(chunkIndex: Int): Long {
        if (chunkIndex !in durationsMs.indices) return 0L
        return durationsMs[chunkIndex]
    }

    fun updateDuration(chunkIndex: Int, measuredDurationMs: Long): Boolean {
        if (chunkIndex !in durationsMs.indices) return false
        val safe = measuredDurationMs.coerceAtLeast(1L)
        if (durationsMs[chunkIndex] == safe) return false
        durationsMs[chunkIndex] = safe
        rebuildOffsetsFrom(chunkIndex)
        return true
    }

    fun globalPositionMs(chunkIndex: Int, positionInChunkMs: Long): Long {
        if (durationsMs.isEmpty()) return 0L
        val idx = chunkIndex.coerceIn(0, durationsMs.lastIndex)
        val clampedInChunk = positionInChunkMs.coerceIn(0L, durationsMs[idx])
        return (startOffsetsMs[idx] + clampedInChunk).coerceIn(0L, totalDurationMs)
    }

    /**
     * Maps a global millisecond offset to (chunkIndex, offsetInChunkMs) in O(log N) time.
     */
    fun locateGlobalPosition(targetGlobalMs: Long): Pair<Int, Long> {
        if (durationsMs.isEmpty()) return 0 to 0L
        val clamped = targetGlobalMs.coerceIn(0L, totalDurationMs)
        if (clamped >= totalDurationMs) {
            val last = durationsMs.lastIndex
            return last to durationsMs[last]
        }

        var low = 0
        var high = startOffsetsMs.lastIndex
        var match = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (startOffsetsMs[mid] <= clamped) {
                match = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        val offset = (clamped - startOffsetsMs[match]).coerceIn(0L, durationsMs[match])
        return match to offset
    }

    private fun rebuildOffsetsFrom(startIndex: Int) {
        var acc = if (startIndex > 0 && startIndex < startOffsetsMs.size) {
            startOffsetsMs[startIndex - 1] + durationsMs[startIndex - 1]
        } else {
            0L
        }
        for (i in startIndex until durationsMs.size) {
            startOffsetsMs[i] = acc
            acc += durationsMs[i]
        }
        totalDurationMs = acc
    }
}
