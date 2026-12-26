package com.localchat.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardActions
import androidx.compose.ui.text.input.KeyboardOptions
import androidx.compose.ui.unit.dp

internal const val CHAT_COMPOSER_ROW_TEST_TAG = "chat-composer-controls-row"
internal const val VOICE_INPUT_STATUS_TEST_TAG = "voice-input-status"

/**
 * The production message composer controls, extracted so layout and
 * accessibility regressions can be exercised in Compose instrumentation tests.
 *
 * Voice recognition, sending, and attachment handling remain owned by the
 * calling screen. This component only renders the controls and reports user
 * actions through callbacks.
 */
@Composable
internal fun ChatComposerControls(
    input: String,
    onInputChange: (String) -> Unit,
    voiceInputActive: Boolean,
    onVoiceButtonClick: () -> Unit,
    onSubmitClick: () -> Unit,
    busy: Boolean,
    recordingAudio: Boolean,
    imageBatchCount: Int,
    modifier: Modifier = Modifier,
    leadingActions: @Composable RowScope.() -> Unit = {}
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .testTag(CHAT_COMPOSER_ROW_TEST_TAG),
            verticalAlignment = Alignment.CenterVertically
        ) {
            leadingActions()

            BasicTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .padding(8.dp)
                    .semantics { contentDescription = "Message input" },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSubmitClick() }),
                singleLine = false,
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (input.isEmpty()) {
                            Text("Message", modifier = Modifier.clearAndSetSemantics {})
                        }
                        inner()
                    }
                }
            )

            IconButton(
                onClick = onVoiceButtonClick,
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics {
                        contentDescription = if (voiceInputActive) {
                            "Stop voice input and keep captured speech"
                        } else {
                            "Start voice input"
                        }
                    }
            ) {
                Icon(
                    if (voiceInputActive) Icons.Default.Stop else Icons.Default.Mic,
                    if (voiceInputActive) "Stop voice input" else "Voice input"
                )
            }

            IconButton(
                onClick = onSubmitClick,
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics {
                        contentDescription = when {
                            voiceInputActive -> "Stop voice input and send captured speech"
                            busy -> "Stop generation"
                            recordingAudio -> "Stop recording"
                            imageBatchCount > 0 -> "Preparing photos"
                            else -> "Send message"
                        }
                    }
            ) {
                Icon(
                    if (busy || recordingAudio || voiceInputActive) {
                        Icons.Default.Stop
                    } else {
                        Icons.Default.Send
                    },
                    if (busy || recordingAudio || voiceInputActive) "Stop" else "Send"
                )
            }
        }

        if (voiceInputActive) {
            Text(
                "Voice input is active. Pause whenever you need. Use Stop voice input to keep the captured words in the message, or Stop and send to submit them.",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "Voice input active. You may pause. Stop voice input keeps the captured speech in the message. Stop voice input and send submits the captured speech."
                    }
                    .testTag(VOICE_INPUT_STATUS_TEST_TAG)
            )
        }
    }
}
