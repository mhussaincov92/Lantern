package com.localchat.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatComposerControlsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun idleComposerExposesMessageInputMicrophoneAndSend() {
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    ChatComposerControls(
                        input = "",
                        onInputChange = {},
                        voiceInputActive = false,
                        onVoiceButtonClick = {},
                        onSubmitClick = {},
                        busy = false,
                        recordingAudio = false,
                        imageBatchCount = 0,
                        leadingActions = { crowdedLeadingActions() }
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription("Message input").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Start voice input")
            .assertIsDisplayed()
            .assertHasClickAction()
        composeRule.onNodeWithContentDescription("Send message")
            .assertIsDisplayed()
            .assertHasClickAction()
    }

    @Test
    fun idleComposerForwardsTypedTextChanges() {
        val changedValues = mutableListOf<String>()

        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    ChatComposerControls(
                        input = "",
                        onInputChange = { changedValues += it },
                        voiceInputActive = false,
                        onVoiceButtonClick = {},
                        onSubmitClick = {},
                        busy = false,
                        recordingAudio = false,
                        imageBatchCount = 0,
                        leadingActions = { crowdedLeadingActions() }
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription("Message input")
            .assertIsDisplayed()
            .performTextInput("typed message")

        assertTrue(
            "Typed text must reach the owning screen callback.",
            changedValues.lastOrNull() == "typed message"
        )
    }
    @Test
    fun messageFieldSendImeActionSubmitsThroughTheOwningScreenCallback() {
        var submitCalls = 0

        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    ChatComposerControls(
                        input = "send this with the keyboard",
                        onInputChange = {},
                        voiceInputActive = false,
                        onVoiceButtonClick = {},
                        onSubmitClick = { submitCalls++ },
                        busy = false,
                        recordingAudio = false,
                        imageBatchCount = 0
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription("Message input")
            .performClick()
            .assertIsFocused()
            .performImeAction()

        assertTrue(
            "The Send IME action must call the owning screen submit callback.",
            submitCalls == 1
        )
    }

    @Test
    fun submitActionDescriptionReflectsBusyRecordingAndPhotoPreparationState() {
        val busy = mutableStateOf(false)
        val recordingAudio = mutableStateOf(false)
        val imageBatchCount = mutableStateOf(0)

        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    ChatComposerControls(
                        input = "",
                        onInputChange = {},
                        voiceInputActive = false,
                        onVoiceButtonClick = {},
                        onSubmitClick = {},
                        busy = busy.value,
                        recordingAudio = recordingAudio.value,
                        imageBatchCount = imageBatchCount.value
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription("Send message")
            .assertIsDisplayed()
            .assertHasClickAction()

        composeRule.runOnIdle { busy.value = true }
        composeRule.onNodeWithContentDescription("Stop generation")
            .assertIsDisplayed()
            .assertHasClickAction()

        composeRule.runOnIdle {
            busy.value = false
            recordingAudio.value = true
        }
        composeRule.onNodeWithContentDescription("Stop recording")
            .assertIsDisplayed()
            .assertHasClickAction()

        composeRule.runOnIdle {
            recordingAudio.value = false
            imageBatchCount.value = 2
        }
        composeRule.onNodeWithContentDescription("Preparing photos")
            .assertIsDisplayed()
            .assertHasClickAction()
    }

    @Test
    fun activeVoiceInputKeepsComposerAndBothStopActionsVisibleOnNarrowWidth() {
        var stopVoiceCalls = 0
        var stopAndSendCalls = 0

        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    ChatComposerControls(
                        input = "The dictated words are still here",
                        onInputChange = {},
                        voiceInputActive = true,
                        onVoiceButtonClick = { stopVoiceCalls++ },
                        onSubmitClick = { stopAndSendCalls++ },
                        busy = false,
                        recordingAudio = false,
                        imageBatchCount = 0,
                        leadingActions = { crowdedLeadingActions() }
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription("Message input")
            .assertIsDisplayed()
            .assertTextEquals("The dictated words are still here")
        composeRule.onNodeWithContentDescription("Stop voice input and keep captured speech")
            .assertIsDisplayed()
            .assertHasClickAction()
        composeRule.onNodeWithContentDescription("Stop voice input and send captured speech")
            .assertIsDisplayed()
            .assertHasClickAction()
        composeRule.onNodeWithTag(VOICE_INPUT_STATUS_TEST_TAG)
            .assertIsDisplayed()
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.LiveRegion,
                    LiveRegionMode.Polite
                )
            )

        val composerBounds = composeRule
            .onNodeWithTag(CHAT_COMPOSER_ROW_TEST_TAG)
            .fetchSemanticsNode()
            .boundsInRoot
        val statusBounds = composeRule
            .onNodeWithTag(VOICE_INPUT_STATUS_TEST_TAG)
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "Voice status must be laid out below the composer row, not inside it.",
            statusBounds.top >= composerBounds.bottom
        )

        composeRule.onNodeWithContentDescription(
            "Stop voice input and keep captured speech"
        ).performClick()
        composeRule.onNodeWithContentDescription(
            "Stop voice input and send captured speech"
        ).performClick()

        assertTrue("Stop voice input callback should be invoked.", stopVoiceCalls == 1)
        assertTrue("Stop and send callback should be invoked.", stopAndSendCalls == 1)
    }


    @Test
    fun livePartialTranscriptUpdatesMessageFieldAndPreservesSharedDraft() {
        val originalDraft = "Text shared from Google Keep"
        val input = mutableStateOf(originalDraft)

        composeRule.setContent {
            MaterialTheme {
                ChatComposerControls(
                    input = input.value,
                    onInputChange = { input.value = it },
                    voiceInputActive = true,
                    onVoiceButtonClick = {},
                    onSubmitClick = {},
                    busy = false,
                    recordingAudio = false,
                    imageBatchCount = 0
                )
            }
        }

        composeRule.onNodeWithContentDescription("Message input")
            .assertIsDisplayed()
            .assertTextEquals(originalDraft)

        composeRule.runOnIdle {
            input.value = VoiceTranscriptDraft.append(
                originalDraft,
                "the first recognised words"
            )
        }
        composeRule.onNodeWithContentDescription("Message input")
            .assertTextEquals("$originalDraft the first recognised words")

        composeRule.runOnIdle {
            input.value = VoiceTranscriptDraft.append(
                originalDraft,
                "the corrected interim words"
            )
        }
        composeRule.onNodeWithContentDescription("Message input")
            .assertTextEquals("$originalDraft the corrected interim words")
    }


    @Test
    fun activeVoiceComposerKeepsTalkBackActionsAvailableAtDoubleFontScale() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 2f)
            ) {
                MaterialTheme {
                    Box(Modifier.width(320.dp)) {
                        ChatComposerControls(
                            input = "Text shared from Google Keep",
                            onInputChange = {},
                            voiceInputActive = true,
                            onVoiceButtonClick = {},
                            onSubmitClick = {},
                            busy = false,
                            recordingAudio = false,
                            imageBatchCount = 0,
                            leadingActions = { crowdedLeadingActions() }
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithContentDescription("Message input")
            .assertIsDisplayed()
            .assertTextEquals("Text shared from Google Keep")
        composeRule.onNodeWithContentDescription("Stop voice input and keep captured speech")
            .assertIsDisplayed()
            .assertHasClickAction()
        composeRule.onNodeWithContentDescription("Stop voice input and send captured speech")
            .assertIsDisplayed()
            .assertHasClickAction()
        composeRule.onNodeWithTag(VOICE_INPUT_STATUS_TEST_TAG)
            .assertIsDisplayed()
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.LiveRegion,
                    LiveRegionMode.Polite
                )
            )
    }


    @Composable
    private fun androidx.compose.foundation.layout.RowScope.crowdedLeadingActions() {
        repeat(3) {
            Spacer(Modifier.size(48.dp))
        }
    }
}
