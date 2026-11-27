package com.example

import com.example.domain.DetectedLanguage
import com.example.domain.LanguageMode
import com.example.domain.PlaybackConstants
import com.example.domain.TextProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextProcessorTest {

    @Test
    fun detectsHindiAndEnglishAccurately() {
        val hindi = "नमस्ते दोस्तों, यह मेरी व्यक्तिगत ऑडियोबुक है। हम आज एक नई कहानी सुनेंगे।"
        val english = "Hello friends, this is my personal audiobook player designed for calm listening."

        assertEquals(DetectedLanguage.HINDI, TextProcessor.detectLanguage(hindi))
        assertEquals(DetectedLanguage.ENGLISH, TextProcessor.detectLanguage(english))
        assertEquals(DetectedLanguage.ENGLISH, TextProcessor.resolveLanguage(LanguageMode.ENGLISH, hindi))
        assertEquals(DetectedLanguage.HINDI, TextProcessor.resolveLanguage(LanguageMode.HINDI, english))
    }

    @Test
    fun splitsLongHindiAndEnglishDocumentsIntoManageableChunks() {
        val longHindi = buildString {
            repeat(12) { idx ->
                append("यह अध्याय संख्या ${idx + 1} का एक सुंदर वाक्य है जो ऑडियोबुक के लिए लिखा गया है। ")
            }
        }
        val chunks = TextProcessor.splitIntoChunks(longHindi, DetectedLanguage.HINDI)
        assertTrue("Expected multiple chunks for long document", chunks.size >= 2)
        assertTrue(chunks.all { it.text.isNotBlank() && it.durationMs > 0L })
        assertEquals(0, chunks.first().index)
        assertEquals(chunks.lastIndex, chunks.last().index)
    }

    @Test
    fun formatsPlaybackTimersAndFineSpeedsCorrectly() {
        assertEquals("00:45", TextProcessor.formatDuration(45_000L))
        assertEquals("12:30", TextProcessor.formatDuration(750_000L))
        assertEquals("1:05:09", TextProcessor.formatDuration(3_909_000L))
        assertEquals("0.5x", TextProcessor.formatSpeed(0.5f))
        assertEquals("0.75x", TextProcessor.formatSpeed(0.75f))
        assertEquals("1.0x", TextProcessor.formatSpeed(1.0f))
        assertEquals("1.25x", TextProcessor.formatSpeed(1.25f))
        assertEquals("2.0x", TextProcessor.formatSpeed(2.0f))
        assertEquals("3.55x", TextProcessor.formatSpeed(3.55f))
        assertEquals("4.0x", TextProcessor.formatSpeed(4.0f))
    }

    @Test
    fun snapsSpeedAndPitchWithinConfiguredRanges() {
        assertEquals(0.5f, PlaybackConstants.snapSpeed(0.1f), 0.001f)
        assertEquals(4.0f, PlaybackConstants.snapSpeed(5.0f), 0.001f)
        assertEquals(1.35f, PlaybackConstants.snapSpeed(1.34f), 0.001f)
        assertEquals(1.0f, PlaybackConstants.snapPitch(1.01f), 0.001f)
        assertEquals(0.5f, PlaybackConstants.snapPitch(0.2f), 0.001f)
        assertEquals(2.0f, PlaybackConstants.snapPitch(3.0f), 0.001f)
    }
}
