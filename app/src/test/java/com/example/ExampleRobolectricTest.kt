package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.domain.UserPreferences
import com.example.ui.HomeEditorState
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.MyAudiobookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("My Audiobook", appName)
    }

    @Test
    fun `floating scroll to bottom button hides on short text and shows without modifying long text`() {
        val longText = buildString {
            repeat(40) { idx ->
                append("Paragraph ${idx + 1}: Smooth audiobook listening without pauses or stutter.\n\n")
            }
        }
        var currentDraft by mutableStateOf("Short text")

        composeRule.setContent {
            MyAudiobookTheme {
                HomeScreen(
                    editorState = HomeEditorState(draftText = currentDraft),
                    preferences = UserPreferences(),
                    activeVoiceName = "Hindi Natural",
                    isPitchSupported = true,
                    lastPlayedDocument = null,
                    recentDocuments = emptyList(),
                    hasMiniPlayer = false,
                    onDraftTitleChange = {},
                    onDraftTextChange = { currentDraft = it },
                    onClearDraft = { currentDraft = "" },
                    onCopiedNotice = {},
                    onImportDocumentClick = {},
                    onStartListeningClick = {},
                    onOpenVoiceSheet = {},
                    onSpeedLiveChange = {},
                    onSpeedCommit = {},
                    onPitchCommit = {},
                    onCycleThemeMode = {},
                    onOpenSettings = {},
                    onResumeDocument = {},
                    onLoadIntoEditor = {},
                    onDeleteDocument = {}
                )
            }
        }

        composeRule.waitForIdle()
        // Hidden when editor text fits without scrolling
        composeRule.onNodeWithTag("editor_scroll_to_bottom_button").assertDoesNotExist()

        // Load long multi-paragraph text — button appears at bottom-right of text editor
        currentDraft = longText
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("editor_scroll_to_bottom_button").assertIsDisplayed()

        // Tap button — must smoothly scroll to bottom, hide once at bottom, and NEVER modify text
        composeRule.onNodeWithTag("editor_scroll_to_bottom_button").performClick()
        composeRule.waitForIdle()
        assertEquals(longText, currentDraft)
        composeRule.onNodeWithTag("editor_scroll_to_bottom_button").assertDoesNotExist()
    }
}
