package com.example.domain

import kotlin.math.max

object TextProcessor {

    // Balanced chunk sizing: fast synthesis (~250-600ms) + natural multi-clause narration flow.
    private const val FIRST_CHUNK_TARGET_CHARS = 155
    private const val TARGET_CHUNK_CHARS = 225
    private const val HARD_MAX_CHUNK_CHARS = 280
    private const val MIN_CHUNK_CHARS = 70

    private val NON_TERMINATING_ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "etc",
        "no", "ch", "vol", "fig", "inc", "ltd", "dept", "approx", "jan",
        "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct",
        "nov", "dec", "e.g", "i.e", "u.s", "u.k"
    )

    /**
     * Detects Hindi (Devanagari script \u0900-\u097F) vs English from the text content.
     */
    fun detectLanguage(text: String): DetectedLanguage {
        var devanagariCount = 0
        var latinCount = 0
        val sampleLimit = minOf(text.length, 4000)
        for (i in 0 until sampleLimit) {
            val ch = text[i]
            when {
                ch in '\u0900'..'\u097F' -> devanagariCount++
                ch in 'A'..'Z' || ch in 'a'..'z' -> latinCount++
            }
        }
        return if (devanagariCount > 0 && devanagariCount >= latinCount / 3) {
            DetectedLanguage.HINDI
        } else {
            DetectedLanguage.ENGLISH
        }
    }

    fun resolveLanguage(mode: LanguageMode, text: String): DetectedLanguage = when (mode) {
        LanguageMode.HINDI -> DetectedLanguage.HINDI
        LanguageMode.ENGLISH -> DetectedLanguage.ENGLISH
        LanguageMode.AUTO -> detectLanguage(text)
    }

    fun containsDevanagari(text: String): Boolean {
        val sampleLimit = minOf(text.length, 600)
        for (i in 0 until sampleLimit) {
            if (text[i] in '\u0900'..'\u097F') return true
        }
        return false
    }

    fun deriveTitle(text: String, fallback: String = "Untitled"): String {
        val firstMeaningfulLine = text
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: return fallback
        val clean = firstMeaningfulLine.replace(Regex("\\s+"), " ")
        return if (clean.length <= 48) clean else clean.take(45).trimEnd() + "…"
    }

    /**
     * Splits unlimited-length Hindi, English, or mixed Hindi-English text into sentence-safe,
     * natural narration chunks optimized for zero-gap streaming TTS synthesis.
     */
    fun splitIntoChunks(rawText: String, language: DetectedLanguage): List<TextChunk> {
        val normalized = rawText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val result = mutableListOf<TextChunk>()
        val paragraphs = normalized.split(Regex("\n\\s*\n+"))
        var runningOffset = 0

        for (rawParagraph in paragraphs) {
            val paragraph = rawParagraph
                .replace(Regex("[ \t]+"), " ")
                .replace(Regex("\n+"), " ")
                .trim()
            if (paragraph.isEmpty()) continue

            val sentences = splitIntoSentences(paragraph)
            val buffer = StringBuilder()
            var chunkStart = runningOffset

            fun currentTargetLimit(): Int =
                if (result.isEmpty()) FIRST_CHUNK_TARGET_CHARS else TARGET_CHUNK_CHARS

            fun flushBuffer() {
                if (buffer.isEmpty()) return
                val content = buffer.toString().trim()
                if (content.isNotEmpty()) {
                    result.add(
                        TextChunk(
                            index = result.size,
                            text = content,
                            startCharOffset = chunkStart,
                            endCharOffset = chunkStart + content.length,
                            durationMs = estimateChunkDurationMs(content, language)
                        )
                    )
                    chunkStart += content.length + 1
                }
                buffer.clear()
            }

            for (sentence in sentences) {
                val piece = sentence.trim()
                if (piece.isEmpty()) continue

                if (piece.length > HARD_MAX_CHUNK_CHARS) {
                    flushBuffer()
                    for (sub in splitLongSentence(piece, HARD_MAX_CHUNK_CHARS)) {
                        result.add(
                            TextChunk(
                                index = result.size,
                                text = sub,
                                startCharOffset = chunkStart,
                                endCharOffset = chunkStart + sub.length,
                                durationMs = estimateChunkDurationMs(sub, language)
                            )
                        )
                        chunkStart += sub.length + 1
                    }
                } else {
                    val limit = currentTargetLimit()
                    val wouldExceedLimit = buffer.isNotEmpty() && (buffer.length + 1 + piece.length > limit)
                    if (wouldExceedLimit && (buffer.length >= MIN_CHUNK_CHARS || buffer.length + 1 + piece.length > HARD_MAX_CHUNK_CHARS)) {
                        flushBuffer()
                        buffer.append(piece)
                    } else {
                        if (buffer.isNotEmpty()) buffer.append(' ')
                        buffer.append(piece)
                    }
                }
            }

            flushBuffer()
            runningOffset += paragraph.length + 2
        }

        return result
    }

    internal fun splitIntoSentences(paragraph: String): List<String> {
        val sentences = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        val len = paragraph.length

        while (i < len) {
            val ch = paragraph[i]
            current.append(ch)

            val isPotentialEnd = ch == '.' || ch == '!' || ch == '?' || ch == '।' || ch == '॥'
            if (isPotentialEnd) {
                // Consume repeated punctuation (e.g., "...", "?!", "।।")
                while (i + 1 < len && (paragraph[i + 1] == '.' || paragraph[i + 1] == '!' || paragraph[i + 1] == '?' || paragraph[i + 1] == '।' || paragraph[i + 1] == '॥')) {
                    i++
                    current.append(paragraph[i])
                }
                // Consume closing quotation marks or brackets belonging to this sentence
                while (i + 1 < len && paragraph[i + 1] in charArrayOf('"', '”', '’', '\'', ')', ']')) {
                    i++
                    current.append(paragraph[i])
                }

                val nextIsBoundary = (i == len - 1) || paragraph[i + 1].isWhitespace()
                val isDecimal = ch == '.' && i > 0 && i + 1 < len &&
                    paragraph[i - 1].isDigit() && paragraph[i + 1].isDigit()
                val isAbbreviation = ch == '.' && isTrailingAbbreviation(current)

                if (nextIsBoundary && !isDecimal && !isAbbreviation) {
                    val sentence = current.toString().trim()
                    if (sentence.isNotEmpty()) sentences.add(sentence)
                    current.clear()
                }
            }
            i++
        }

        val trailing = current.toString().trim()
        if (trailing.isNotEmpty()) sentences.add(trailing)
        return sentences
    }

    private fun isTrailingAbbreviation(buffer: StringBuilder): Boolean {
        val trimmed = buffer.toString().trimEnd('"', '”', '’', '\'', ')', ']')
        if (!trimmed.endsWith('.')) return false
        val withoutDot = trimmed.dropLast(1)
        val lastToken = withoutDot.substringAfterLast(' ').lowercase()
        if (lastToken.isEmpty()) return false
        if (lastToken.length == 1 && lastToken[0].isLetter()) return true
        return lastToken in NON_TERMINATING_ABBREVIATIONS
    }

    private fun splitLongSentence(sentence: String, maxLen: Int): List<String> {
        val parts = mutableListOf<String>()
        var remaining = sentence.trim()
        while (remaining.length > maxLen) {
            val minSplit = maxLen / 2
            var splitIdx = findBestClauseSplit(remaining, maxLen, minSplit)
            if (splitIdx <= 0) splitIdx = maxLen
            val head = remaining.substring(0, splitIdx + 1).trim()
            if (head.isNotEmpty()) parts.add(head)
            remaining = remaining.substring(splitIdx + 1).trim()
        }
        if (remaining.isNotEmpty()) parts.add(remaining)
        return parts
    }

    private fun findBestClauseSplit(text: String, maxLen: Int, minSplit: Int): Int {
        val delimiters = charArrayOf(';', '—', '–', ':', ',', ' ')
        for (delim in delimiters) {
            val idx = text.lastIndexOf(delim, maxLen)
            if (idx >= minSplit) return idx
        }
        return text.lastIndexOf(' ', maxLen)
    }

    /**
     * Estimates 1.0x spoken duration in milliseconds. Replaced with exact measured WAV duration
     * as soon as each chunk is synthesized or loaded from cache.
     */
    fun estimateChunkDurationMs(text: String, language: DetectedLanguage): Long {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 800L
        val charsPerSecond = if (language == DetectedLanguage.HINDI) 13.5 else 15.2
        val rawMs = ((trimmed.length / charsPerSecond) * 1000.0).toLong()
        return max(900L, rawMs)
    }

    fun formatDuration(ms: Long): String {
        val safeSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = safeSeconds / 3600L
        val minutes = (safeSeconds % 3600L) / 60L
        val seconds = safeSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%02d:%02d".format(minutes, seconds)
        }
    }

    fun formatSpeed(speed: Float): String {
        val rounded = kotlin.math.round(speed * 100f) / 100f
        val hundredths = kotlin.math.round(rounded * 100f).toInt()
        return when {
            hundredths % 10 == 0 -> "%.1fx".format(rounded)
            else -> "%.2fx".format(rounded)
        }
    }

    fun formatPitch(pitch: Float): String = formatSpeed(pitch)
}
