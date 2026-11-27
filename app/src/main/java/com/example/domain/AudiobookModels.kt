package com.example.domain

enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    fun next(): ThemeMode = when (this) {
        LIGHT -> DARK
        DARK -> SYSTEM
        SYSTEM -> LIGHT
    }

    companion object {
        fun fromKey(key: String?): ThemeMode =
            entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class LanguageMode(val key: String) {
    AUTO("auto"),
    ENGLISH("en"),
    HINDI("hi");

    companion object {
        fun fromKey(key: String?): LanguageMode =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

enum class DetectedLanguage(val code: String, val displayName: String) {
    ENGLISH("en", "English"),
    HINDI("hi", "हिन्दी");

    companion object {
        fun fromCode(code: String?): DetectedLanguage =
            if (code == "hi") HINDI else ENGLISH
    }
}

enum class SourceType(val code: String, val label: String) {
    TEXT("TEXT", "Text"),
    TXT("TXT", "TXT"),
    PDF("PDF", "PDF"),
    DOCX("DOCX", "DOCX"),
    EPUB("EPUB", "EPUB");

    companion object {
        fun fromCode(code: String?): SourceType =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: TEXT
    }
}

data class TtsVoiceOption(
    val id: String,
    val displayName: String,
    val languageCode: String,
    val accentLabel: String,
    val qualityLabel: String,
    val genderHint: String?,
    val isNatural: Boolean,
    val isNetworkVoice: Boolean
)

data class TextChunk(
    val index: Int,
    val text: String,
    val startCharOffset: Int,
    val endCharOffset: Int,
    val durationMs: Long,
    val isMeasuredDuration: Boolean = false
)

enum class PlaybackStatus {
    IDLE,
    PREPARING,
    PLAYING,
    PAUSED,
    ENDED,
    ERROR
}

data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val languageMode: LanguageMode = LanguageMode.AUTO,
    val selectedEnglishVoiceId: String? = null,
    val selectedHindiVoiceId: String? = null,
    val playbackSpeed: Float = PlaybackConstants.DEFAULT_SPEED,
    val speechPitch: Float = PlaybackConstants.DEFAULT_PITCH,
    val playerVolume: Float = 1.0f
)

data class PlaybackUiState(
    val documentId: Long? = null,
    val documentTitle: String = "",
    val sourceType: SourceType = SourceType.TEXT,
    val activeLanguage: DetectedLanguage = DetectedLanguage.ENGLISH,
    val activeVoiceId: String? = null,
    val activeVoiceDisplayName: String = "",
    val chunks: List<TextChunk> = emptyList(),
    val activeChunkIndex: Int = 0,
    val currentTimeMs: Long = 0L,
    val totalDurationMs: Long = 0L,
    val remainingTimeMs: Long = 0L,
    val progressFraction: Float = 0f,
    val playbackStatus: PlaybackStatus = PlaybackStatus.IDLE,
    val playbackSpeed: Float = PlaybackConstants.DEFAULT_SPEED,
    val speechPitch: Float = PlaybackConstants.DEFAULT_PITCH,
    val playerVolume: Float = 1.0f,
    val errorMessage: String? = null
) {
    val hasActiveDocument: Boolean
        get() = documentId != null && chunks.isNotEmpty()

    val isPlaying: Boolean
        get() = playbackStatus == PlaybackStatus.PLAYING

    val isPreparing: Boolean
        get() = playbackStatus == PlaybackStatus.PREPARING

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)
}

object PlaybackConstants {
    const val MIN_SPEED = 0.5f
    const val MAX_SPEED = 4.0f
    const val DEFAULT_SPEED = 1.0f
    const val SPEED_STEP = 0.05f

    const val MIN_PITCH = 0.5f
    const val MAX_PITCH = 2.0f
    const val DEFAULT_PITCH = 1.0f
    const val PITCH_STEP = 0.05f

    const val SEEK_INCREMENT_MS = 10_000L

    fun snapSpeed(raw: Float): Float {
        val clamped = raw.coerceIn(MIN_SPEED, MAX_SPEED)
        return (kotlin.math.round(clamped / SPEED_STEP) * SPEED_STEP)
            .coerceIn(MIN_SPEED, MAX_SPEED)
    }

    fun snapPitch(raw: Float): Float {
        val clamped = raw.coerceIn(MIN_PITCH, MAX_PITCH)
        return (kotlin.math.round(clamped / PITCH_STEP) * PITCH_STEP)
            .coerceIn(MIN_PITCH, MAX_PITCH)
    }
}
