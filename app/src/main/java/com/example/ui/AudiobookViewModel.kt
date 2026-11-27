package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AudiobookDatabase
import com.example.data.DocumentEntity
import com.example.data.DocumentRepository
import com.example.data.PreferencesRepository
import com.example.domain.DetectedLanguage
import com.example.domain.DocumentImporter
import com.example.domain.LanguageMode
import com.example.domain.PlaybackConstants
import com.example.domain.PlaybackUiState
import com.example.domain.SourceType
import com.example.domain.TextProcessor
import com.example.domain.ThemeMode
import com.example.domain.TtsVoiceOption
import com.example.domain.UserPreferences
import com.example.playback.AudiobookPlaybackCoordinator
import com.example.playback.PlaybackPerformanceSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ActiveScreen {
    HOME,
    FULL_PLAYER
}

data class HomeEditorState(
    val draftTitle: String = "",
    val draftText: String = "",
    val sourceType: SourceType = SourceType.TEXT,
    val isImporting: Boolean = false,
    val editingDocumentId: Long? = null
) {
    val detectedScriptLanguage: DetectedLanguage
        get() = TextProcessor.detectLanguage(draftText)
}

class AudiobookViewModel(application: Application) : AndroidViewModel(application) {

    private val coordinator = AudiobookPlaybackCoordinator.getInstance(application)
    private val documentRepository = DocumentRepository(
        AudiobookDatabase.getInstance(application).documentDao()
    )
    private val preferencesRepository = PreferencesRepository(application)
    private val documentImporter = DocumentImporter(application)

    val playbackState: StateFlow<PlaybackUiState> = coordinator.playbackState
    val performanceSnapshot: StateFlow<PlaybackPerformanceSnapshot> = coordinator.performanceSnapshot
    val availableVoices: StateFlow<List<TtsVoiceOption>> = coordinator.ttsEngineManager.availableVoices
    val previewingVoiceId: StateFlow<String?> = coordinator.ttsEngineManager.previewingVoiceId
    val isTtsReady: StateFlow<Boolean> = coordinator.ttsEngineManager.isEngineReady
    val isPitchSupported: StateFlow<Boolean> = coordinator.ttsEngineManager.isPitchSupported

    val preferences: StateFlow<UserPreferences> = preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = UserPreferences()
        )

    val recentDocuments: StateFlow<List<DocumentEntity>> = documentRepository.recentDocuments
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val lastPlayedDocument: StateFlow<DocumentEntity?> = documentRepository.lastPlayedDocument
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    private val _editorState = MutableStateFlow(HomeEditorState())
    val editorState: StateFlow<HomeEditorState> = _editorState.asStateFlow()

    private val _activeScreen = MutableStateFlow(ActiveScreen.HOME)
    val activeScreen: StateFlow<ActiveScreen> = _activeScreen.asStateFlow()

    private val _showVoiceSheet = MutableStateFlow(false)
    val showVoiceSheet: StateFlow<Boolean> = _showVoiceSheet.asStateFlow()

    private val _showSettingsSheet = MutableStateFlow(false)
    val showSettingsSheet: StateFlow<Boolean> = _showSettingsSheet.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    init {
        coordinator.ensureMediaControllerBound()
        autoPreselectPreferredVoices()
    }

    /**
     * Automatically preselects and remembers the highest-ranked natural Hindi female voice
     * and natural English voice whenever no saved preference exists yet (or saved voice was removed).
     */
    private fun autoPreselectPreferredVoices() {
        viewModelScope.launch {
            combine(
                availableVoices,
                preferencesRepository.preferencesFlow
            ) { voices, prefs -> voices to prefs }
                .collect { (voices, prefs) ->
                    if (voices.isEmpty()) return@collect

                    val validHindiSaved = prefs.selectedHindiVoiceId?.let { id ->
                        voices.any { it.id == id && it.languageCode == "hi" }
                    } == true
                    if (!validHindiSaved) {
                        val bestHindi = coordinator.ttsEngineManager.defaultHindiVoiceId.value
                        if (bestHindi != null) {
                            preferencesRepository.setSelectedVoice("hi", bestHindi)
                        }
                    }

                    val validEnglishSaved = prefs.selectedEnglishVoiceId?.let { id ->
                        voices.any { it.id == id && it.languageCode == "en" }
                    } == true
                    if (!validEnglishSaved) {
                        val bestEnglish = coordinator.ttsEngineManager.defaultEnglishVoiceId.value
                        if (bestEnglish != null) {
                            preferencesRepository.setSelectedVoice("en", bestEnglish)
                        }
                    }
                }
        }
    }

    fun updateDraftText(text: String) {
        _editorState.update { current ->
            current.copy(
                draftText = text,
                sourceType = if (text.isBlank()) SourceType.TEXT else current.sourceType,
                editingDocumentId = if (text.isBlank()) null else current.editingDocumentId
            )
        }
    }

    fun updateDraftTitle(title: String) {
        _editorState.update { it.copy(draftTitle = title) }
    }

    fun clearDraft() {
        _editorState.value = HomeEditorState()
    }

    fun notifyMessage(message: String) {
        _snackbarMessages.tryEmit(message)
    }

    fun importDocument(uri: Uri) {
        viewModelScope.launch {
            _editorState.update { it.copy(isImporting = true) }
            val result = documentImporter.importFromUri(uri)
            result.onSuccess { imported ->
                _editorState.update {
                    it.copy(
                        draftTitle = imported.title,
                        draftText = imported.text,
                        sourceType = imported.sourceType,
                        isImporting = false,
                        editingDocumentId = null
                    )
                }
            }.onFailure { error ->
                _editorState.update { it.copy(isImporting = false) }
                _snackbarMessages.tryEmit(error.message ?: "Import failed")
            }
        }
    }

    fun startListeningFromEditor() {
        val draft = _editorState.value
        val trimmed = draft.draftText.trim()
        if (trimmed.isEmpty()) {
            _snackbarMessages.tryEmit("Enter text or import a file")
            return
        }

        viewModelScope.launch {
            val prefs = preferences.value
            val (resolvedLanguage, title, estimatedDuration) = withContext(Dispatchers.Default) {
                val lang = TextProcessor.resolveLanguage(prefs.languageMode, trimmed)
                val derivedTitle = draft.draftTitle.trim().ifEmpty { TextProcessor.deriveTitle(trimmed) }
                val chunks = TextProcessor.splitIntoChunks(trimmed, lang)
                val duration = chunks.sumOf { it.durationMs }
                Triple(lang, derivedTitle, duration)
            }
            val now = System.currentTimeMillis()

            val existing = draft.editingDocumentId?.let { documentRepository.getById(it) }
            val entityToSave = if (existing != null && existing.fullText == trimmed) {
                existing.copy(
                    title = title,
                    detectedLanguage = resolvedLanguage.code,
                    estimatedTotalDurationMs = estimatedDuration,
                    lastPlayedAt = now
                )
            } else {
                DocumentEntity(
                    title = title,
                    sourceType = draft.sourceType.code,
                    fullText = trimmed,
                    detectedLanguage = resolvedLanguage.code,
                    totalCharacters = trimmed.length,
                    lastChunkIndex = 0,
                    lastPositionInChunkMs = 0L,
                    lastGlobalPositionMs = 0L,
                    estimatedTotalDurationMs = estimatedDuration,
                    lastPlayedAt = now,
                    createdAt = now
                )
            }

            val savedId = documentRepository.saveDocument(entityToSave)
            val savedEntity = entityToSave.copy(id = savedId)
            _editorState.update { it.copy(editingDocumentId = savedId, draftTitle = title) }

            val voiceId = resolvedVoiceForLanguage(prefs, resolvedLanguage)
            coordinator.startDirectPlayback(
                document = savedEntity,
                language = resolvedLanguage,
                voiceId = voiceId,
                speed = prefs.playbackSpeed,
                pitch = prefs.speechPitch,
                volume = prefs.playerVolume,
                resumeFromSavedPosition = false
            )
            _activeScreen.value = ActiveScreen.FULL_PLAYER
        }
    }

    fun resumeDocument(document: DocumentEntity, fromBeginning: Boolean = false) {
        viewModelScope.launch {
            val fresh = documentRepository.getById(document.id) ?: document
            val prefs = preferences.value
            val resolvedLanguage = when (prefs.languageMode) {
                LanguageMode.AUTO -> DetectedLanguage.fromCode(fresh.detectedLanguage)
                LanguageMode.HINDI -> DetectedLanguage.HINDI
                LanguageMode.ENGLISH -> DetectedLanguage.ENGLISH
            }
            val voiceId = resolvedVoiceForLanguage(prefs, resolvedLanguage)

            val currentPlayback = playbackState.value
            if (!fromBeginning && currentPlayback.documentId == fresh.id && currentPlayback.hasActiveDocument) {
                if (!currentPlayback.isPlaying) {
                    coordinator.play()
                }
                _activeScreen.value = ActiveScreen.FULL_PLAYER
                return@launch
            }

            coordinator.startDirectPlayback(
                document = fresh,
                language = resolvedLanguage,
                voiceId = voiceId,
                speed = prefs.playbackSpeed,
                pitch = prefs.speechPitch,
                volume = prefs.playerVolume,
                resumeFromSavedPosition = !fromBeginning
            )
            _activeScreen.value = ActiveScreen.FULL_PLAYER
        }
    }

    fun loadDocumentIntoEditor(document: DocumentEntity) {
        _editorState.value = HomeEditorState(
            draftTitle = document.title,
            draftText = document.fullText,
            sourceType = SourceType.fromCode(document.sourceType),
            isImporting = false,
            editingDocumentId = document.id
        )
    }

    fun deleteDocument(document: DocumentEntity) {
        viewModelScope.launch {
            if (playbackState.value.documentId == document.id) {
                coordinator.stopPlayback()
            }
            documentRepository.deleteById(document.id)
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            coordinator.stopPlayback()
            documentRepository.clearAll()
            _snackbarMessages.tryEmit("History cleared")
        }
    }

    fun openFullPlayer() {
        if (playbackState.value.hasActiveDocument) {
            _activeScreen.value = ActiveScreen.FULL_PLAYER
        }
    }

    fun minimizePlayer() {
        _activeScreen.value = ActiveScreen.HOME
    }

    fun openVoiceSheet() {
        coordinator.ttsEngineManager.refreshVoices()
        _showVoiceSheet.value = true
    }

    fun closeVoiceSheet() {
        coordinator.ttsEngineManager.stopPreview()
        _showVoiceSheet.value = false
    }

    fun openSettingsSheet() {
        _showSettingsSheet.value = true
    }

    fun closeSettingsSheet() {
        _showSettingsSheet.value = false
    }

    fun togglePlayPause() = coordinator.togglePlayPause()

    fun stopPlayback() = coordinator.stopPlayback()

    fun rewind10s() = coordinator.seekBackward10s()

    fun forward10s() = coordinator.seekForward10s()

    fun seekToGlobalPositionMs(targetMs: Long) = coordinator.seekToGlobalPositionMs(targetMs)

    fun jumpToChunk(chunkIndex: Int) = coordinator.jumpToChunk(chunkIndex)

    fun cycleThemeMode() {
        setThemeMode(preferences.value.themeMode.next())
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            preferencesRepository.setThemeMode(mode)
        }
    }

    fun setLanguageMode(mode: LanguageMode) {
        viewModelScope.launch {
            preferencesRepository.setLanguageMode(mode)
            val currentPlayback = playbackState.value
            if (currentPlayback.hasActiveDocument) {
                val sampleText = currentPlayback.chunks.firstOrNull()?.text.orEmpty()
                val resolved = TextProcessor.resolveLanguage(mode, sampleText)
                val prefs = preferences.value
                val voiceId = resolvedVoiceForLanguage(prefs, resolved)
                coordinator.updateVoiceOrPitch(resolved, voiceId, prefs.speechPitch)
            }
        }
    }

    fun selectVoice(voice: TtsVoiceOption) {
        viewModelScope.launch {
            preferencesRepository.setSelectedVoice(voice.languageCode, voice.id)
            val targetLang = DetectedLanguage.fromCode(voice.languageCode)
            if (preferences.value.languageMode != LanguageMode.AUTO) {
                val targetMode = if (targetLang == DetectedLanguage.HINDI) LanguageMode.HINDI else LanguageMode.ENGLISH
                preferencesRepository.setLanguageMode(targetMode)
            }
            val currentPlayback = playbackState.value
            if (currentPlayback.hasActiveDocument) {
                coordinator.updateVoiceOrPitch(targetLang, voice.id, preferences.value.speechPitch)
            }
        }
    }

    fun previewVoice(voice: TtsVoiceOption) {
        viewModelScope.launch {
            val prefs = preferences.value
            coordinator.ttsEngineManager.previewVoice(
                voiceOption = voice,
                speed = prefs.playbackSpeed,
                pitch = prefs.speechPitch
            )
        }
    }

    /**
     * Immediately updates live ExoPlayer playback speed during slider drag with zero I/O stutter.
     */
    fun updatePlaybackSpeedLive(speed: Float) {
        val snapped = PlaybackConstants.snapSpeed(speed)
        coordinator.setPlaybackSpeed(snapped)
    }

    /**
     * Persists finalized playback speed to DataStore when slider drag ends.
     */
    fun commitPlaybackSpeed(speed: Float) {
        val snapped = PlaybackConstants.snapSpeed(speed)
        coordinator.setPlaybackSpeed(snapped)
        viewModelScope.launch {
            preferencesRepository.setPlaybackSpeed(snapped)
        }
    }

    /**
     * Persists finalized pitch and updates TTS synthesis cleanly on drag finish.
     */
    fun commitSpeechPitch(pitch: Float) {
        if (!isPitchSupported.value) return
        val snapped = PlaybackConstants.snapPitch(pitch)
        val currentPlayback = playbackState.value
        coordinator.updateVoiceOrPitch(
            language = currentPlayback.activeLanguage,
            voiceId = currentPlayback.activeVoiceId,
            pitch = snapped
        )
        viewModelScope.launch {
            preferencesRepository.setSpeechPitch(snapped)
        }
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0.0f, 1.0f)
        coordinator.setVolume(clamped)
        viewModelScope.launch {
            preferencesRepository.setPlayerVolume(clamped)
        }
    }

    fun resolveCurrentEditorLanguage(): DetectedLanguage {
        return TextProcessor.resolveLanguage(
            preferences.value.languageMode,
            _editorState.value.draftText
        )
    }

    fun resolveCurrentEditorVoiceName(): String {
        val lang = resolveCurrentEditorLanguage()
        val voiceId = resolvedVoiceForLanguage(preferences.value, lang)
        return coordinator.ttsEngineManager.resolveVoiceDisplayName(lang, voiceId)
    }

    private fun resolvedVoiceForLanguage(prefs: UserPreferences, language: DetectedLanguage): String? {
        val saved = if (language == DetectedLanguage.HINDI) {
            prefs.selectedHindiVoiceId
        } else {
            prefs.selectedEnglishVoiceId
        }
        return coordinator.ttsEngineManager.resolveVoiceId(language, saved)
    }
}
