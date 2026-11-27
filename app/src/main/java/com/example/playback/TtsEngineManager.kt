package com.example.playback

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.domain.DetectedLanguage
import com.example.domain.PlaybackConstants
import com.example.domain.TtsVoiceOption
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class SynthesizedChunkResult(
    val file: File,
    val durationMs: Long
)

class TtsEngineManager(
    context: Context,
    private val performanceMonitor: PlaybackPerformanceMonitor? = null
) {

    private val appContext = context.applicationContext
    private val synthesisMutex = Mutex()
    private val pendingUtterances = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    @Volatile
    private var synthesisTts: TextToSpeech? = null
    @Volatile
    private var previewTts: TextToSpeech? = null

    @Volatile
    private var synthesisInitDeferred = CompletableDeferred<Boolean>()
    private val previewInitDeferred = CompletableDeferred<Boolean>()

    private val _isEngineReady = MutableStateFlow(false)
    val isEngineReady: StateFlow<Boolean> = _isEngineReady.asStateFlow()

    private val _isPitchSupported = MutableStateFlow(true)
    val isPitchSupported: StateFlow<Boolean> = _isPitchSupported.asStateFlow()

    private val _availableVoices = MutableStateFlow<List<TtsVoiceOption>>(emptyList())
    val availableVoices: StateFlow<List<TtsVoiceOption>> = _availableVoices.asStateFlow()

    private val _defaultHindiVoiceId = MutableStateFlow<String?>(null)
    val defaultHindiVoiceId: StateFlow<String?> = _defaultHindiVoiceId.asStateFlow()

    private val _defaultEnglishVoiceId = MutableStateFlow<String?>(null)
    val defaultEnglishVoiceId: StateFlow<String?> = _defaultEnglishVoiceId.asStateFlow()

    private val _previewingVoiceId = MutableStateFlow<String?>(null)
    val previewingVoiceId: StateFlow<String?> = _previewingVoiceId.asStateFlow()

    private val voiceLookup = ConcurrentHashMap<String, Voice>()

    init {
        initSynthesisEngine()
        initPreviewEngine()
    }

    private fun initSynthesisEngine() {
        val deferred = CompletableDeferred<Boolean>()
        synthesisInitDeferred = deferred
        synthesisTts = TextToSpeech(appContext) { status ->
            val ok = status == TextToSpeech.SUCCESS
            if (ok) {
                val tts = synthesisTts
                if (tts != null) {
                    val pitchCheck = runCatching {
                        tts.setPitch(1.0f) == TextToSpeech.SUCCESS
                    }.getOrDefault(false)
                    _isPitchSupported.value = pitchCheck

                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit

                        override fun onDone(utteranceId: String?) {
                            if (utteranceId != null) {
                                pendingUtterances.remove(utteranceId)?.complete(true)
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            if (utteranceId != null) {
                                pendingUtterances.remove(utteranceId)?.complete(false)
                            }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            if (utteranceId != null) {
                                pendingUtterances.remove(utteranceId)?.complete(false)
                            }
                        }
                    })
                }
                refreshVoicesInternal()
            } else {
                _isPitchSupported.value = false
            }
            _isEngineReady.value = ok
            if (!deferred.isCompleted) {
                deferred.complete(ok)
            }
        }
    }

    private fun reinitializeSynthesisEngineLocked() {
        runCatching {
            synthesisTts?.stop()
            synthesisTts?.shutdown()
        }
        synthesisTts = null
        pendingUtterances.values.forEach { it.complete(false) }
        pendingUtterances.clear()
        initSynthesisEngine()
    }

    private fun initPreviewEngine() {
        previewTts = TextToSpeech(appContext) { status ->
            val ok = status == TextToSpeech.SUCCESS
            if (ok) {
                previewTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit

                    override fun onDone(utteranceId: String?) {
                        _previewingVoiceId.value = null
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _previewingVoiceId.value = null
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        _previewingVoiceId.value = null
                    }
                })
            }
            if (!previewInitDeferred.isCompleted) {
                previewInitDeferred.complete(ok)
            }
        }
    }

    fun refreshVoices() {
        refreshVoicesInternal()
    }

    private fun refreshVoicesInternal() {
        val tts = synthesisTts ?: return
        val rawVoices = runCatching { tts.voices }.getOrNull().orEmpty()
        voiceLookup.clear()

        val eligible = rawVoices.filter { voice ->
            val lang = voice.locale?.language?.lowercase(Locale.ROOT)
            val isSupportedLang = lang == "hi" || lang == "en"
            val notInstalled = voice.features?.contains(
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED
            ) == true
            isSupportedLang && !notInstalled
        }

        val sorted = eligible.sortedWith(
            compareBy<Voice>(
                { if (it.locale?.language?.equals("hi", ignoreCase = true) == true) 0 else 1 },
                { -voicePriorityScore(it) },
                { it.locale?.country ?: "" },
                { it.name }
            )
        )

        val counterByGroup = mutableMapOf<String, Int>()
        val mapped = sorted.map { voice ->
            voiceLookup[voice.name] = voice
            val langCode = voice.locale?.language?.lowercase(Locale.ROOT) ?: "en"
            val countryName = voice.locale?.getDisplayCountry(Locale.ENGLISH).orEmpty()
                .ifBlank { if (langCode == "hi") "India" else "International" }
            val isNatural = voice.quality >= Voice.QUALITY_HIGH
            val qualityLabel = if (isNatural) "Natural" else "Standard"
            val genderHint = inferGenderHint(voice)
            val groupKey = "$langCode-$countryName-${genderHint ?: "voice"}"
            val index = (counterByGroup[groupKey] ?: 0) + 1
            counterByGroup[groupKey] = index

            val languageLabel = if (langCode == "hi") "हिन्दी" else "English"
            val displayName = buildString {
                append("$languageLabel ($countryName)")
                append(" · ")
                if (genderHint != null) {
                    append("$genderHint ")
                }
                append("$index")
            }

            TtsVoiceOption(
                id = voice.name,
                displayName = displayName,
                languageCode = langCode,
                accentLabel = countryName,
                qualityLabel = qualityLabel,
                genderHint = genderHint,
                isNatural = isNatural,
                isNetworkVoice = voice.isNetworkConnectionRequired
            )
        }

        _availableVoices.value = mapped
        _defaultHindiVoiceId.value = mapped.firstOrNull { it.languageCode == "hi" }?.id
        _defaultEnglishVoiceId.value = mapped.firstOrNull { it.languageCode == "en" }?.id
    }

    private fun voicePriorityScore(voice: Voice): Int {
        val lang = voice.locale?.language?.lowercase(Locale.ROOT).orEmpty()
        val country = voice.locale?.country?.uppercase(Locale.ROOT).orEmpty()
        val gender = inferGenderHint(voice)
        var score = 0

        score += when {
            voice.quality >= Voice.QUALITY_VERY_HIGH -> 420
            voice.quality >= Voice.QUALITY_HIGH -> 320
            voice.quality >= Voice.QUALITY_NORMAL -> 160
            else -> 40
        }

        if (!voice.isNetworkConnectionRequired) {
            score += 90
        }

        if (voice.latency <= Voice.LATENCY_NORMAL) {
            score += 25
        }

        if (lang == "hi") {
            if (country == "IN") score += 120
            when (gender) {
                "Female" -> score += 260
                "Male" -> score += 60
                else -> score += 20
            }
        } else if (lang == "en") {
            score += when (country) {
                "IN" -> 115
                "US" -> 105
                "GB" -> 100
                "AU" -> 85
                else -> 65
            }
            if (gender == "Female") score += 35
        }

        return score
    }

    private fun inferGenderHint(voice: Voice): String? {
        val features = voice.features.orEmpty().joinToString(" ").lowercase(Locale.ROOT)
        val name = voice.name.lowercase(Locale.ROOT)

        if (features.contains("female") || name.contains("female")) return "Female"
        if ((features.contains("male") && !features.contains("female")) ||
            name.contains("_male") || name.contains("-male")
        ) {
            return "Male"
        }

        if (name.startsWith("hi-in-x-")) {
            return when {
                name.contains("-hia-") || name.contains("-hic-") || name.contains("-hie-") -> "Female"
                name.contains("-hib-") || name.contains("-hid-") -> "Male"
                else -> null
            }
        }

        if (name.startsWith("en-in-x-")) {
            return when {
                name.contains("-ena-") || name.contains("-enc-") || name.contains("-ene-") -> "Female"
                name.contains("-end-") || name.contains("-enf-") -> "Male"
                else -> null
            }
        }

        if (name.startsWith("en-us-x-")) {
            return when {
                name.contains("-tpf-") || name.contains("-sfg-") || name.contains("-iob-") || name.contains("-iog-") -> "Female"
                name.contains("-tpd-") || name.contains("-iol-") || name.contains("-iom-") || name.contains("-tpc-") -> "Male"
                else -> null
            }
        }
        if (name.startsWith("en-gb-x-")) {
            return when {
                name.contains("-gba-") || name.contains("-gbc-") || name.contains("-rjs-") -> "Female"
                name.contains("-gbb-") || name.contains("-gbd-") || name.contains("-fis-") -> "Male"
                else -> null
            }
        }

        return null
    }

    fun resolveVoiceId(language: DetectedLanguage, preferredVoiceId: String?): String? {
        val voices = _availableVoices.value
        val exact = preferredVoiceId?.let { id ->
            voices.firstOrNull { it.id == id && it.languageCode == language.code }
        }
        if (exact != null) return exact.id
        return if (language == DetectedLanguage.HINDI) {
            _defaultHindiVoiceId.value
        } else {
            _defaultEnglishVoiceId.value
        }
    }

    fun resolveVoiceDisplayName(language: DetectedLanguage, selectedVoiceId: String?): String {
        val resolvedId = resolveVoiceId(language, selectedVoiceId)
        val voices = _availableVoices.value
        val matched = resolvedId?.let { id -> voices.firstOrNull { it.id == id } }
        if (matched != null) return matched.displayName
        return if (language == DetectedLanguage.HINDI) "हिन्दी" else "English"
    }

    suspend fun previewVoice(
        voiceOption: TtsVoiceOption,
        speed: Float,
        pitch: Float
    ) {
        val ready = withTimeoutOrNull(4_000L) { previewInitDeferred.await() } ?: false
        if (!ready) return
        val tts = previewTts ?: return

        if (_previewingVoiceId.value == voiceOption.id) {
            stopPreview()
            return
        }

        tts.stop()
        val nativeVoice = voiceLookup[voiceOption.id]
        if (nativeVoice != null) {
            tts.voice = nativeVoice
        } else {
            tts.language = if (voiceOption.languageCode == "hi") {
                Locale.Builder().setLanguage("hi").setRegion("IN").build()
            } else {
                Locale.US
            }
        }
        tts.setSpeechRate(speed.coerceIn(PlaybackConstants.MIN_SPEED, PlaybackConstants.MAX_SPEED))
        if (_isPitchSupported.value) {
            tts.setPitch(pitch.coerceIn(PlaybackConstants.MIN_PITCH, PlaybackConstants.MAX_PITCH))
        }

        val sampleText = if (voiceOption.languageCode == "hi") {
            "नमस्ते, यह आपकी ऑडियोबुक की आवाज़ का नमूना है।"
        } else {
            "Hello, this is a preview of your audiobook voice."
        }

        _previewingVoiceId.value = voiceOption.id
        val utteranceId = "preview_${UUID.randomUUID()}"
        tts.speak(sampleText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }

    fun stopPreview() {
        previewTts?.stop()
        _previewingVoiceId.value = null
    }

    /**
     * Synthesizes a passage into [outputFile] with intelligent retries, transient engine
     * recovery, local voice fallback, and accurate synthesis latency instrumentation.
     */
    suspend fun synthesizeChunkToFile(
        text: String,
        language: DetectedLanguage,
        voiceId: String?,
        pitch: Float,
        outputFile: File,
        synthesisRate: Float = 1.0f,
        maxRetries: Int = 2
    ): Result<SynthesizedChunkResult> = withContext(Dispatchers.IO) {
        val ready = withTimeoutOrNull(6_000L) { synthesisInitDeferred.await() } ?: false
        if (!ready) {
            performanceMonitor?.recordTtsError()
            return@withContext Result.failure(
                IllegalStateException("TTS engine unavailable.")
            )
        }

        var lastError: Throwable? = null
        val totalAttempts = maxRetries + 1

        for (attempt in 0 until totalAttempts) {
            if (!isActive) {
                return@withContext Result.failure(IllegalStateException("Synthesis cancelled"))
            }
            if (attempt > 0) {
                performanceMonitor?.recordTtsRetry()
                delay(150L * attempt)
            }

            val startNs = System.nanoTime()
            val result = synthesisMutex.withLock {
                var tts = synthesisTts
                if (tts == null) {
                    reinitializeSynthesisEngineLocked()
                    val reReady = withTimeoutOrNull(5_000L) { synthesisInitDeferred.await() } ?: false
                    if (!reReady) {
                        return@withLock Result.failure<SynthesizedChunkResult>(
                            IllegalStateException("TTS engine not ready.")
                        )
                    }
                    tts = synthesisTts
                }

                val activeTts = tts
                    ?: return@withLock Result.failure<SynthesizedChunkResult>(
                        IllegalStateException("TTS engine unavailable.")
                    )

                val chosenVoice = resolveBestNativeVoice(language, voiceId)
                val primary = runSynthesisAttempt(
                    tts = activeTts,
                    text = text,
                    language = language,
                    voice = chosenVoice,
                    pitch = pitch,
                    synthesisRate = synthesisRate,
                    outputFile = outputFile
                )
                if (primary.isSuccess) return@withLock primary

                // Fallback to highest-ranked local on-device voice if network/chosen voice failed.
                val fallbackLocal = voiceLookup.values
                    .filter { it.locale?.language == language.code && !it.isNetworkConnectionRequired }
                    .maxByOrNull { voicePriorityScore(it) }
                if (fallbackLocal != null && fallbackLocal.name != chosenVoice?.name) {
                    val secondary = runSynthesisAttempt(
                        tts = activeTts,
                        text = text,
                        language = language,
                        voice = fallbackLocal,
                        pitch = pitch,
                        synthesisRate = synthesisRate,
                        outputFile = outputFile
                    )
                    if (secondary.isSuccess) return@withLock secondary
                }

                // Final locale-default attempt on this cycle
                val fallbackDefault = runSynthesisAttempt(
                    tts = activeTts,
                    text = text,
                    language = language,
                    voice = null,
                    pitch = pitch,
                    synthesisRate = synthesisRate,
                    outputFile = outputFile
                )
                if (fallbackDefault.isFailure && attempt == 1) {
                    // Recover from stuck TTS binder service before final retry
                    reinitializeSynthesisEngineLocked()
                }
                fallbackDefault
            }

            if (result.isSuccess) {
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                performanceMonitor?.recordSynthesisSuccess(elapsedMs)
                return@withContext result
            } else {
                lastError = result.exceptionOrNull()
                performanceMonitor?.recordTtsError()
            }
        }

        Result.failure(lastError ?: IllegalStateException("TTS synthesis failed."))
    }

    private fun resolveBestNativeVoice(language: DetectedLanguage, voiceId: String?): Voice? {
        val resolvedId = resolveVoiceId(language, voiceId)
        if (resolvedId != null) {
            voiceLookup[resolvedId]?.let { return it }
        }
        return voiceLookup.values
            .filter { it.locale?.language == language.code }
            .maxByOrNull { voicePriorityScore(it) }
    }

    private suspend fun runSynthesisAttempt(
        tts: TextToSpeech,
        text: String,
        language: DetectedLanguage,
        voice: Voice?,
        pitch: Float,
        synthesisRate: Float,
        outputFile: File
    ): Result<SynthesizedChunkResult> {
        return runCatching {
            outputFile.parentFile?.mkdirs()
            if (outputFile.exists()) outputFile.delete()

            if (voice != null) {
                tts.voice = voice
            } else {
                val targetLocale = if (language == DetectedLanguage.HINDI) {
                    Locale.Builder().setLanguage("hi").setRegion("IN").build()
                } else {
                    Locale.US
                }
                tts.language = targetLocale
            }
            tts.setSpeechRate(synthesisRate.coerceIn(PlaybackConstants.MIN_SPEED, PlaybackConstants.MAX_SPEED))
            if (_isPitchSupported.value) {
                tts.setPitch(pitch.coerceIn(PlaybackConstants.MIN_PITCH, PlaybackConstants.MAX_PITCH))
            }

            val utteranceId = "chunk_${UUID.randomUUID()}"
            val deferred = CompletableDeferred<Boolean>()
            pendingUtterances[utteranceId] = deferred

            val params = Bundle()
            val queueResult = tts.synthesizeToFile(text, params, outputFile, utteranceId)
            if (queueResult != TextToSpeech.SUCCESS) {
                pendingUtterances.remove(utteranceId)
                throw IllegalStateException("TTS queue error ($queueResult).")
            }

            val succeeded = withTimeoutOrNull(18_000L) { deferred.await() } ?: false
            pendingUtterances.remove(utteranceId)

            if (!succeeded || !outputFile.exists() || outputFile.length() <= 44L) {
                runCatching { tts.stop() }
                throw IllegalStateException("TTS produced empty audio.")
            }

            val measuredDurationMs = readAudioDurationMs(outputFile)
            SynthesizedChunkResult(
                file = outputFile,
                durationMs = measuredDurationMs.coerceAtLeast(300L)
            )
        }
    }

    fun readAudioDurationMs(file: File): Long {
        readWavHeaderDurationMs(file)?.let { if (it > 0L) return it }
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: 1_000L
        } catch (_: Exception) {
            1_000L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun readWavHeaderDurationMs(file: File): Long? {
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 44L) return@runCatching null
                val header = ByteArray(12)
                raf.readFully(header)
                val riff = String(header, 0, 4, Charsets.US_ASCII)
                val wave = String(header, 8, 4, Charsets.US_ASCII)
                if (riff != "RIFF" || wave != "WAVE") return@runCatching null

                var byteRate = 0
                var dataSize = 0L
                val chunkHeader = ByteArray(8)
                while (raf.filePointer + 8 <= raf.length()) {
                    raf.readFully(chunkHeader)
                    val chunkId = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                    val chunkSize = ByteBuffer.wrap(chunkHeader, 4, 4)
                        .order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                    when (chunkId) {
                        "fmt " -> {
                            val fmtSize = minOf(chunkSize, 32L).toInt()
                            val fmt = ByteArray(fmtSize)
                            raf.readFully(fmt)
                            if (fmtSize >= 12) {
                                byteRate = ByteBuffer.wrap(fmt, 8, 4)
                                    .order(ByteOrder.LITTLE_ENDIAN).int
                            }
                            val skip = chunkSize - fmtSize
                            if (skip > 0) raf.seek(raf.filePointer + skip)
                        }
                        "data" -> {
                            dataSize = chunkSize
                            break
                        }
                        else -> {
                            val nextPos = raf.filePointer + chunkSize + (chunkSize % 2)
                            if (nextPos > raf.length()) break
                            raf.seek(nextPos)
                        }
                    }
                }
                if (byteRate > 0 && dataSize > 0) {
                    (dataSize * 1000L) / byteRate.toLong()
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    fun release() {
        stopPreview()
        synthesisTts?.stop()
        synthesisTts?.shutdown()
        previewTts?.shutdown()
        synthesisTts = null
        previewTts = null
    }
}
