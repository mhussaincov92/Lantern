package com.localchat.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises one complete user-authored OpenAI-compatible chat exchange through
 * the real MainActivity: model discovery, composer submission, SSE rendering,
 * SQLite checkpointing and restoration after reopening the Activity.
 *
 * The loopback endpoint and generated conversation are removed after the test.
 * Existing SharedPreferences and the prior active-conversation pointer are
 * restored; the test never clears app data or uses a user's server credentials.
 */
@RunWith(AndroidJUnit4::class)
class ChatConversationFlowInstrumentationTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun sendsMessageStreamsReplyAndRestoresCompletedConversationFromSqlite() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val application = context.applicationContext as LanternApplication
        val repository = application.conversationRepository
        val originalPreferences = preferences.all.toMap()
        val originalActiveConversationId = repository.getAppState("active_conversation_id")
        val userPrompt = "Lantern chat flow ${UUID.randomUUID()}"
        val modelId = "lantern-chat-flow-model"
        val assistantReply = "Hello from the loopback model."
        var createdConversationId: String? = null

        try {
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
            ) {
                grantNotificationPermissionForTest(context)
            }
            LoopbackChatServer().use { server ->
                repository.setAppState("active_conversation_id", null)
                check(
                    preferences.edit()
                        .clear()
                        .putString("url", server.baseUrl)
                        .putBoolean("server_url_explicitly_configured", true)
                        .putString("model", modelId)
                        .putString("key", "")
                        .putString("saved_servers", "[]")
                        .commit()
                ) {
                    "Could not isolate Lantern settings for the chat-flow test."
                }

                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(modelId, substring = true)
                            .fetchSemanticsNodes()
                            .isNotEmpty()
                    }

                    val messageInput = composeRule.onNodeWithContentDescription("Message input")
                    messageInput.assertIsDisplayed()
                    messageInput.performTextInput(userPrompt)
                    messageInput.assertTextEquals(userPrompt)
                    // The isolated composer test covers the keyboard Send action. For this
                    // full-Activity journey, use the actual accessible send control so the
                    // test exercises the screen's normal user-facing submission path.
                    composeRule.onNodeWithContentDescription("Send message")
                        .assertIsDisplayed()
                        .performClick()

                    assertTrue(
                        "The Activity did not submit to the fake model server. " +
                            "Received HTTP paths: ${server.requestPaths}",
                        server.awaitFirstStreamEvent()
                    )
                    composeRule.waitUntil(timeoutMillis = 10_000) {
                        composeRule.onAllNodesWithContentDescription("Stop generation")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithText("Hello", substring = true)
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    composeRule.onNodeWithContentDescription("Stop generation").assertIsDisplayed()

                    // Hold the second event until the first token is visible. This verifies
                    // that the real Activity renders a response while the HTTP stream is open.
                    server.releaseRemainingStream()
                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithText(assistantReply, substring = true)
                            .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithContentDescription("Send message")
                                .fetchSemanticsNodes().isNotEmpty()
                    }
                }

                val chatRequest = server.chatRequest
                assertNotNull("The Activity must POST a chat-completion request.", chatRequest)
                val payload = JSONObject(chatRequest!!.body)
                assertEquals(modelId, payload.getString("model"))
                assertEquals(true, payload.getBoolean("stream"))
                val messages = payload.getJSONArray("messages")
                assertTrue(
                    "The user's submitted text must be included in the chat request.",
                    (0 until messages.length()).any { index ->
                        val message = messages.getJSONObject(index)
                        message.optString("role") == "user" &&
                            message.optString("content") == userPrompt
                    }
                )
                assertTrue(server.requestPaths.contains("/v1/models"))
                assertTrue(server.requestPaths.contains("/v1/chat/completions"))

                createdConversationId = repository.getAppState("active_conversation_id")
                assertNotNull(
                    "A successful chat turn must select a durable SQLite conversation.",
                    createdConversationId
                )
                val saved = repository.loadConversation(createdConversationId!!)
                assertNotNull("The completed conversation must exist in SQLite.", saved)
                assertEquals(userPrompt, saved!!.turns.single().user)
                assertEquals(assistantReply, saved.turns.single().answer)

                // Remove the legacy SharedPreferences transcript before reopening.
                // The next Activity must recover the conversation from SQLite instead.
                check(preferences.edit().remove("current_chat").commit()) {
                    "Could not isolate the SQLite-only restore assertion."
                }
                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(userPrompt)
                            .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(assistantReply, substring = true)
                                .fetchSemanticsNodes().isNotEmpty()
                    }
                    composeRule.onNodeWithContentDescription("Message input").assertIsDisplayed()
                }
            }
        } finally {
            try {
                val candidateId = createdConversationId
                    ?: repository.getAppState("active_conversation_id")
                if (!candidateId.isNullOrBlank() && candidateId != originalActiveConversationId) {
                    val candidate = runCatching { repository.loadConversation(candidateId) }.getOrNull()
                    if (candidate?.turns?.any { it.user == userPrompt } == true) {
                        repository.deleteConversation(candidateId)
                    }
                }
            } finally {
                repository.setAppState("active_conversation_id", originalActiveConversationId)
                restorePreferences(preferences, originalPreferences)
            }
        }
    }

    @Test
    fun stoppingGenerationSavesAndRestoresThePartialAssistantReply() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val application = context.applicationContext as LanternApplication
        val repository = application.conversationRepository
        val originalPreferences = preferences.all.toMap()
        val originalActiveConversationId = repository.getAppState("active_conversation_id")
        val userPrompt = "Lantern stopped stream " + UUID.randomUUID()
        val modelId = "lantern-chat-flow-model"
        var createdConversationId: String? = null

        try {
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
            ) {
                grantNotificationPermissionForTest(context)
            }
            LoopbackChatServer().use { server ->
                repository.setAppState("active_conversation_id", null)
                check(
                    preferences.edit()
                        .clear()
                        .putString("url", server.baseUrl)
                        .putBoolean("server_url_explicitly_configured", true)
                        .putString("model", modelId)
                        .putString("key", "")
                        .putString("saved_servers", "[]")
                        .commit()
                ) {
                    "Could not isolate Lantern settings for the stopped-stream test."
                }

                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(modelId, substring = true)
                            .fetchSemanticsNodes().isNotEmpty()
                    }

                    val messageInput = composeRule.onNodeWithContentDescription("Message input")
                    messageInput.assertIsDisplayed()
                    messageInput.performTextInput(userPrompt)
                    messageInput.assertTextEquals(userPrompt)
                    composeRule.onNodeWithContentDescription("Send message")
                        .assertIsDisplayed()
                        .performClick()

                    assertTrue(
                        "The Activity did not begin the fake streaming response. " +
                            "Received HTTP paths: " + server.requestPaths,
                        server.awaitFirstStreamEvent()
                    )
                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithText("Hello", substring = true)
                            .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithContentDescription("Stop generation")
                                .fetchSemanticsNodes().isNotEmpty()
                    }

                    // Stop while the fake server is deliberately holding back the
                    // rest of the response. Only the already-rendered token is valid.
                    composeRule.onNodeWithContentDescription("Stop generation")
                        .assertIsDisplayed()
                        .performClick()
                    server.releaseRemainingStream()

                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithContentDescription("Send message")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    assertEquals(
                        "Stopping generation must not automatically resend the user's prompt.",
                        1,
                        server.requestPaths.count { it == "/v1/chat/completions" }
                    )
                }

                createdConversationId = repository.getAppState("active_conversation_id")
                assertNotNull(
                    "The stopped turn must retain its SQLite conversation.",
                    createdConversationId
                )
                val saved = repository.loadConversation(createdConversationId!!)
                assertNotNull("The stopped conversation must remain in SQLite.", saved)
                assertEquals(userPrompt, saved!!.turns.single().user)
                assertEquals(
                    "Hello",
                    saved.turns.single().answer
                )

                // Reopening must recover the partial answer from SQLite, not rely
                // on an in-memory stream or the legacy SharedPreferences transcript.
                check(preferences.edit().remove("current_chat").commit()) {
                    "Could not isolate the SQLite-only partial-reply restore assertion."
                }
                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(userPrompt)
                            .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText("Hello", substring = true)
                                .fetchSemanticsNodes().isNotEmpty()
                    }
                    composeRule.onNodeWithContentDescription("Message input").assertIsDisplayed()
                }
            }
        } finally {
            try {
                val candidateId = createdConversationId
                    ?: repository.getAppState("active_conversation_id")
                if (!candidateId.isNullOrBlank() && candidateId != originalActiveConversationId) {
                    val candidate = runCatching { repository.loadConversation(candidateId) }.getOrNull()
                    if (candidate?.turns?.any { it.user == userPrompt } == true) {
                        repository.deleteConversation(candidateId)
                    }
                }
            } finally {
                repository.setAppState("active_conversation_id", originalActiveConversationId)
                restorePreferences(preferences, originalPreferences)
            }
        }
    }

    @Test
    fun interruptedConnectionSavesPartialReplyShowsRecoveryAndDoesNotResend() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val application = context.applicationContext as LanternApplication
        val repository = application.conversationRepository
        val originalPreferences = preferences.all.toMap()
        val originalActiveConversationId = repository.getAppState("active_conversation_id")
        val userPrompt = "Lantern interrupted stream " + UUID.randomUUID()
        val modelId = "lantern-chat-flow-model"
        var createdConversationId: String? = null

        try {
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
            ) {
                grantNotificationPermissionForTest(context)
            }
            LoopbackChatServer(dropAfterFirstStreamEvent = true).use { server ->
                repository.setAppState("active_conversation_id", null)
                check(
                    preferences.edit()
                        .clear()
                        .putString("url", server.baseUrl)
                        .putBoolean("server_url_explicitly_configured", true)
                        .putString("model", modelId)
                        .putString("key", "")
                        .putString("saved_servers", "[]")
                        .commit()
                ) {
                    "Could not isolate Lantern settings for the interrupted-stream test."
                }

                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(modelId, substring = true)
                            .fetchSemanticsNodes().isNotEmpty()
                    }

                    val messageInput = composeRule.onNodeWithContentDescription("Message input")
                    messageInput.assertIsDisplayed()
                    messageInput.performTextInput(userPrompt)
                    messageInput.assertTextEquals(userPrompt)
                    composeRule.onNodeWithContentDescription("Send message")
                        .assertIsDisplayed()
                        .performClick()

                    assertTrue(
                        "The Activity did not begin the fake streaming response. " +
                            "Received HTTP paths: " + server.requestPaths,
                        server.awaitFirstStreamEvent()
                    )
                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithText("Hello", substring = true)
                            .fetchSemanticsNodes().isNotEmpty()
                    }

                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(
                            "Connection lost during the response",
                            substring = true
                        ).fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithContentDescription("Reconnect now")
                                .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithContentDescription("Send message")
                                .fetchSemanticsNodes().isNotEmpty()
                    }

                    composeRule.onAllNodesWithText(
                        "Your question and partial reply were saved",
                        substring = true
                    ).fetchSemanticsNodes().let {
                        assertTrue("The recovery banner must explain that the partial reply was saved.", it.isNotEmpty())
                    }
                    composeRule.onNodeWithContentDescription("Reconnect now").assertIsDisplayed()
                    composeRule.onNodeWithContentDescription("Send message").assertIsDisplayed()
                }

                assertEquals(
                    "A dropped stream must not automatically submit the prompt a second time.",
                    1,
                    server.requestPaths.count { it == "/v1/chat/completions" }
                )
                createdConversationId = repository.getAppState("active_conversation_id")
                assertNotNull(
                    "The interrupted turn must retain its SQLite conversation.",
                    createdConversationId
                )
                val saved = repository.loadConversation(createdConversationId!!)
                assertNotNull("The interrupted conversation must remain in SQLite.", saved)
                assertEquals(userPrompt, saved!!.turns.single().user)
                assertEquals("Hello", saved.turns.single().answer)
            }
        } finally {
            try {
                val candidateId = createdConversationId
                    ?: repository.getAppState("active_conversation_id")
                if (!candidateId.isNullOrBlank() && candidateId != originalActiveConversationId) {
                    val candidate = runCatching { repository.loadConversation(candidateId) }.getOrNull()
                    if (candidate?.turns?.any { it.user == userPrompt } == true) {
                        repository.deleteConversation(candidateId)
                    }
                }
            } finally {
                repository.setAppState("active_conversation_id", originalActiveConversationId)
                restorePreferences(preferences, originalPreferences)
            }
        }
    }

    @Test
    fun opensSavedConversationFromHistoryAndPersistsSelection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val application = context.applicationContext as LanternApplication
        val repository = application.conversationRepository
        val originalPreferences = preferences.all.toMap()
        val originalActiveConversationId = repository.getAppState("active_conversation_id")

        val activeConversationId = "history-active-" + UUID.randomUUID()
        val savedConversationId = "history-saved-" + UUID.randomUUID()
        val modelId = "lantern-chat-flow-model"
        val now = System.currentTimeMillis()
        val activeTitle = "Current history " + UUID.randomUUID()
        val savedTitle = "Older history " + UUID.randomUUID()
        val activePrompt = "Current conversation prompt " + UUID.randomUUID()
        val activeReply = "Current conversation reply " + UUID.randomUUID()
        val savedPrompt = "Previously saved prompt " + UUID.randomUUID()
        val savedReply = "Previously saved reply " + UUID.randomUUID()

        try {
            LoopbackChatServer().use { server ->
                repository.saveConversation(
                    StoredConversation(
                        id = activeConversationId,
                        title = activeTitle,
                        createdAt = now - 10_000,
                        updatedAt = now,
                        turns = listOf(
                            StoredTurn(
                                user = activePrompt,
                                answer = activeReply,
                                createdAt = now - 10_000
                            )
                        )
                    )
                )
                repository.saveConversation(
                    StoredConversation(
                        id = savedConversationId,
                        title = savedTitle,
                        createdAt = now - 60_000,
                        updatedAt = now - 60_000,
                        turns = listOf(
                            StoredTurn(
                                user = savedPrompt,
                                answer = savedReply,
                                createdAt = now - 60_000
                            )
                        )
                    )
                )
                repository.setAppState("active_conversation_id", activeConversationId)
                check(
                    preferences.edit()
                        .clear()
                        .putString("url", server.baseUrl)
                        .putBoolean("server_url_explicitly_configured", true)
                        .putString("model", modelId)
                        .putString("key", "")
                        .putString("saved_servers", "[]")
                        .commit()
                ) {
                    "Could not isolate Lantern settings for the chat-history test."
                }

                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(modelId, substring = true)
                            .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(activePrompt)
                                .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(activeReply)
                                .fetchSemanticsNodes().isNotEmpty()
                    }

                    composeRule.onNodeWithContentDescription("Chat history")
                        .assertIsDisplayed()
                        .performClick()

                    val savedConversationButton =
                        composeRule.onNodeWithContentDescription("Open conversation $savedTitle")
                    savedConversationButton.assertIsDisplayed()
                    savedConversationButton.performClick()

                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithText(savedPrompt)
                            .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(savedReply)
                                .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithContentDescription("Message input")
                                .fetchSemanticsNodes().isNotEmpty()
                    }
                    assertTrue(
                        "Opening the saved conversation must replace the previously active transcript.",
                        composeRule.onAllNodesWithText(activePrompt)
                            .fetchSemanticsNodes().isEmpty()
                    )
                }

                assertEquals(
                    "Opening a history item must persist it as the active SQLite conversation.",
                    savedConversationId,
                    repository.getAppState("active_conversation_id")
                )
                val reopened = repository.loadConversation(savedConversationId)
                assertNotNull("The selected history conversation must remain in SQLite.", reopened)
                assertEquals(savedPrompt, reopened!!.turns.single().user)
                assertEquals(savedReply, reopened.turns.single().answer)
            }
        } finally {
            try {
                runCatching { repository.deleteConversation(activeConversationId) }
                runCatching { repository.deleteConversation(savedConversationId) }
            } finally {
                repository.setAppState("active_conversation_id", originalActiveConversationId)
                restorePreferences(preferences, originalPreferences)
            }
        }
    }

    @Test
    fun deletingActiveConversationFromHistoryClearsChatButPreservesOtherSavedHistory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val application = context.applicationContext as LanternApplication
        val repository = application.conversationRepository
        val originalPreferences = preferences.all.toMap()
        val originalActiveConversationId = repository.getAppState("active_conversation_id")

        val activeConversationId = "history-delete-active-" + UUID.randomUUID()
        val retainedConversationId = "history-delete-retained-" + UUID.randomUUID()
        val modelId = "lantern-chat-flow-model"
        val now = System.currentTimeMillis()
        val activeTitle = "Delete active history " + UUID.randomUUID()
        val retainedTitle = "Retained history " + UUID.randomUUID()
        val activePrompt = "Prompt to delete " + UUID.randomUUID()
        val activeReply = "Reply to delete " + UUID.randomUUID()
        val retainedPrompt = "Prompt to retain " + UUID.randomUUID()
        val retainedReply = "Reply to retain " + UUID.randomUUID()

        try {
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
            ) {
                grantNotificationPermissionForTest(context)
            }
            LoopbackChatServer().use { server ->
                repository.saveConversation(
                    StoredConversation(
                        id = activeConversationId,
                        title = activeTitle,
                        createdAt = now - 10_000,
                        updatedAt = now,
                        turns = listOf(
                            StoredTurn(
                                user = activePrompt,
                                answer = activeReply,
                                createdAt = now - 10_000
                            )
                        )
                    )
                )
                repository.saveConversation(
                    StoredConversation(
                        id = retainedConversationId,
                        title = retainedTitle,
                        createdAt = now - 60_000,
                        updatedAt = now - 60_000,
                        turns = listOf(
                            StoredTurn(
                                user = retainedPrompt,
                                answer = retainedReply,
                                createdAt = now - 60_000
                            )
                        )
                    )
                )
                repository.setAppState("active_conversation_id", activeConversationId)
                check(
                    preferences.edit()
                        .clear()
                        .putString("url", server.baseUrl)
                        .putBoolean("server_url_explicitly_configured", true)
                        .putString("model", modelId)
                        .putString("key", "")
                        .putString("saved_servers", "[]")
                        .commit()
                ) {
                    "Could not isolate Lantern settings for the history-deletion test."
                }

                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(modelId, substring = true)
                            .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(activePrompt)
                                .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(activeReply)
                                .fetchSemanticsNodes().isNotEmpty()
                    }

                    composeRule.onNodeWithContentDescription("Chat history")
                        .assertIsDisplayed()
                        .performClick()

                    val activeDeleteButton =
                        composeRule.onNodeWithContentDescription("Delete conversation $activeTitle")
                    activeDeleteButton.assertIsDisplayed()
                    composeRule.onNodeWithContentDescription(
                        "Open conversation $retainedTitle"
                    ).assertIsDisplayed()

                    activeDeleteButton.performClick()

                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithContentDescription(
                            "Delete conversation $activeTitle"
                        ).fetchSemanticsNodes().isEmpty() &&
                            composeRule.onAllNodesWithContentDescription(
                                "Open conversation $retainedTitle"
                            ).fetchSemanticsNodes().isNotEmpty()
                    }

                    assertEquals(
                        "Deleting the active history item must clear the persisted active-conversation pointer.",
                        null,
                        repository.getAppState("active_conversation_id")
                    )
                    assertTrue(
                        "The deleted conversation must no longer exist in SQLite.",
                        repository.loadConversation(activeConversationId) == null
                    )
                    val remainingIds = repository.listConversations().map { it.id }
                    assertTrue(
                        "Deleting one conversation must preserve other saved conversations.",
                        retainedConversationId in remainingIds
                    )
                    assertTrue(
                        "The deleted conversation must be absent from the saved-conversation index.",
                        activeConversationId !in remainingIds
                    )
                    assertEquals(
                        "The legacy current-chat mirror must be cleared with the active conversation.",
                        "[]",
                        preferences.getString("current_chat", null)
                    )

                    composeRule.onNodeWithContentDescription("Back")
                        .assertIsDisplayed()
                        .performClick()
                    composeRule.onNodeWithContentDescription("Message input").assertIsDisplayed()
                    assertTrue(
                        "The deleted transcript must not remain visible in the current chat.",
                        composeRule.onAllNodesWithText(activePrompt)
                            .fetchSemanticsNodes().isEmpty() &&
                            composeRule.onAllNodesWithText(activeReply)
                                .fetchSemanticsNodes().isEmpty()
                    )
                }

                // A fresh Activity must not restore the deleted transcript, while
                // the other saved conversation must still be available in History.
                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithContentDescription("Message input")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    assertTrue(
                        "Reopening Lantern must not resurrect a deleted active conversation.",
                        composeRule.onAllNodesWithText(activePrompt)
                            .fetchSemanticsNodes().isEmpty() &&
                            composeRule.onAllNodesWithText(activeReply)
                                .fetchSemanticsNodes().isEmpty()
                    )
                    assertEquals(
                        "The active-conversation pointer must remain empty after Activity recreation.",
                        null,
                        repository.getAppState("active_conversation_id")
                    )

                    composeRule.onNodeWithContentDescription("Chat history")
                        .assertIsDisplayed()
                        .performClick()
                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithContentDescription(
                            "Open conversation $retainedTitle"
                        ).fetchSemanticsNodes().isNotEmpty()
                    }
                    assertTrue(
                        "The deleted conversation must stay absent after reopening History.",
                        composeRule.onAllNodesWithContentDescription(
                            "Open conversation $activeTitle"
                        ).fetchSemanticsNodes().isEmpty()
                    )
                }
            }
        } finally {
            try {
                runCatching { repository.deleteConversation(activeConversationId) }
                runCatching { repository.deleteConversation(retainedConversationId) }
            } finally {
                repository.setAppState("active_conversation_id", originalActiveConversationId)
                restorePreferences(preferences, originalPreferences)
            }
        }
    }

    @Test
    fun deletingNonActiveConversationFromHistoryPreservesActiveChatAndSelection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val application = context.applicationContext as LanternApplication
        val repository = application.conversationRepository
        val originalPreferences = preferences.all.toMap()
        val originalActiveConversationId = repository.getAppState("active_conversation_id")

        val activeConversationId = "history-retain-active-" + UUID.randomUUID()
        val deletedConversationId = "history-delete-inactive-" + UUID.randomUUID()
        val modelId = "lantern-chat-flow-model"
        val now = System.currentTimeMillis()
        val activeTitle = "Keep active history " + UUID.randomUUID()
        val deletedTitle = "Delete older history " + UUID.randomUUID()
        val activePrompt = "Keep this active prompt " + UUID.randomUUID()
        val activeReply = "Keep this active reply " + UUID.randomUUID()
        val deletedPrompt = "Remove older prompt " + UUID.randomUUID()
        val deletedReply = "Remove older reply " + UUID.randomUUID()

        try {
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
            ) {
                grantNotificationPermissionForTest(context)
            }
            LoopbackChatServer().use { server ->
                repository.saveConversation(
                    StoredConversation(
                        id = activeConversationId,
                        title = activeTitle,
                        createdAt = now,
                        updatedAt = now,
                        turns = listOf(
                            StoredTurn(
                                user = activePrompt,
                                answer = activeReply,
                                createdAt = now
                            )
                        )
                    )
                )
                repository.saveConversation(
                    StoredConversation(
                        id = deletedConversationId,
                        title = deletedTitle,
                        createdAt = now - 60_000,
                        updatedAt = now - 60_000,
                        turns = listOf(
                            StoredTurn(
                                user = deletedPrompt,
                                answer = deletedReply,
                                createdAt = now - 60_000
                            )
                        )
                    )
                )
                repository.setAppState("active_conversation_id", activeConversationId)
                check(
                    preferences.edit()
                        .clear()
                        .putString("url", server.baseUrl)
                        .putBoolean("server_url_explicitly_configured", true)
                        .putString("model", modelId)
                        .putString("key", "")
                        .putString("saved_servers", "[]")
                        .commit()
                ) {
                    "Could not isolate Lantern settings for the non-active history-deletion test."
                }

                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(modelId, substring = true)
                            .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(activePrompt)
                                .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(activeReply)
                                .fetchSemanticsNodes().isNotEmpty()
                    }

                    composeRule.onNodeWithContentDescription("Chat history")
                        .assertIsDisplayed()
                        .performClick()

                    val inactiveDeleteButton = composeRule.onNodeWithContentDescription(
                        "Delete conversation $deletedTitle"
                    )
                    inactiveDeleteButton.assertIsDisplayed()
                    composeRule.onNodeWithContentDescription(
                        "Open conversation $activeTitle"
                    ).assertIsDisplayed()
                    inactiveDeleteButton.performClick()

                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithContentDescription(
                            "Delete conversation $deletedTitle"
                        ).fetchSemanticsNodes().isEmpty() &&
                            composeRule.onAllNodesWithContentDescription(
                                "Open conversation $activeTitle"
                            ).fetchSemanticsNodes().isNotEmpty()
                    }

                    assertEquals(
                        "Deleting a non-active item must not change the selected SQLite conversation.",
                        activeConversationId,
                        repository.getAppState("active_conversation_id")
                    )
                    assertNotNull(
                        "The active conversation must remain stored.",
                        repository.loadConversation(activeConversationId)
                    )
                    assertTrue(
                        "Only the selected older conversation must be deleted.",
                        repository.loadConversation(deletedConversationId) == null
                    )

                    composeRule.onNodeWithContentDescription("Back")
                        .assertIsDisplayed()
                        .performClick()
                    composeRule.onNodeWithContentDescription("Message input").assertIsDisplayed()
                    composeRule.onAllNodesWithText(activePrompt)
                        .onFirst().assertIsDisplayed()
                    composeRule.onAllNodesWithText(activeReply)
                        .onFirst().assertIsDisplayed()
                    assertTrue(
                        "Deleting a non-active item must not replace the visible active transcript.",
                        composeRule.onAllNodesWithText(deletedPrompt)
                            .fetchSemanticsNodes().isEmpty() &&
                            composeRule.onAllNodesWithText(deletedReply)
                                .fetchSemanticsNodes().isEmpty()
                    )
                }

                // Activity recreation must restore the untouched active conversation.
                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(modelId, substring = true)
                            .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(activePrompt)
                                .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(activeReply)
                                .fetchSemanticsNodes().isNotEmpty()
                    }
                    assertEquals(
                        "Activity recreation must retain the same active conversation pointer.",
                        activeConversationId,
                        repository.getAppState("active_conversation_id")
                    )
                    assertTrue(
                        "The deleted non-active transcript must not be restored.",
                        composeRule.onAllNodesWithText(deletedPrompt)
                            .fetchSemanticsNodes().isEmpty() &&
                            composeRule.onAllNodesWithText(deletedReply)
                                .fetchSemanticsNodes().isEmpty()
                    )

                    composeRule.onNodeWithContentDescription("Chat history")
                        .assertIsDisplayed()
                        .performClick()
                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithContentDescription(
                            "Open conversation $activeTitle"
                        ).fetchSemanticsNodes().isNotEmpty()
                    }
                    assertTrue(
                        "The deleted non-active item must stay absent after reopening History.",
                        composeRule.onAllNodesWithContentDescription(
                            "Open conversation $deletedTitle"
                        ).fetchSemanticsNodes().isEmpty()
                    )
                }
            }
        } finally {
            try {
                runCatching { repository.deleteConversation(activeConversationId) }
                runCatching { repository.deleteConversation(deletedConversationId) }
            } finally {
                repository.setAppState("active_conversation_id", originalActiveConversationId)
                restorePreferences(preferences, originalPreferences)
            }
        }
    }

    private fun grantNotificationPermissionForTest(context: Context) {
        // The emulator runner installs this dedicated Lantern Dev package only
        // for the instrumentation job and uninstalls it after the suite. Grant
        // before launching MainActivity; do not revoke while the test runner is
        // still executing, because PackageManager may terminate its process.
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(
                "pm grant ${context.packageName} ${Manifest.permission.POST_NOTIFICATIONS}"
            )
        ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
        check(
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        ) {
            "Could not grant notification permission for the isolated chat test."
        }
    }

    private fun launcherIntent(context: Context) = Intent(context, MainActivity::class.java).apply {
        action = Intent.ACTION_MAIN
        addCategory(Intent.CATEGORY_LAUNCHER)
    }

    private fun restorePreferences(
        preferences: SharedPreferences,
        original: Map<String, *>
    ) {
        val restore = preferences.edit().clear()
        original.forEach { (name, value) ->
            when (value) {
                is String -> restore.putString(name, value)
                is Boolean -> restore.putBoolean(name, value)
                is Int -> restore.putInt(name, value)
                is Long -> restore.putLong(name, value)
                is Float -> restore.putFloat(name, value)
                is Set<*> -> restore.putStringSet(name, value.filterIsInstance<String>().toSet())
                else -> error("Unexpected SharedPreferences type for '$name': ${value?.javaClass}")
            }
        }
        check(restore.commit()) {
            "Could not restore the original Lantern settings after the chat-flow test."
        }
    }

    private class LoopbackChatServer(
        private val dropAfterFirstStreamEvent: Boolean = false
    ) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val firstStreamEvent = CountDownLatch(1)
        private val remainingStream = CountDownLatch(1)
        private val requests = java.util.concurrent.ConcurrentLinkedQueue<Request>()
        private val serverSocket = ServerSocket(
            0,
            8,
            InetAddress.getByName("127.0.0.1")
        )
        private val worker = Thread(
            { serveRequests() },
            "lantern-chat-flow-loopback-server"
        ).apply {
            isDaemon = true
            start()
        }

        val baseUrl: String = "http://127.0.0.1:${serverSocket.localPort}"

        val requestPaths: List<String>
            get() = requests.map { it.path }

        val chatRequest: Request?
            get() = requests.firstOrNull { it.method == "POST" && it.path == "/v1/chat/completions" }

        fun awaitFirstStreamEvent(): Boolean =
            firstStreamEvent.await(20, TimeUnit.SECONDS)

        fun releaseRemainingStream() {
            remainingStream.countDown()
        }

        private fun serveRequests() {
            while (!closed.get()) {
                try {
                    serverSocket.accept().use { socket ->
                        socket.soTimeout = 20_000
                        val request = readRequest(socket.getInputStream()) ?: return@use
                        requests.add(request)
                        when {
                            request.method == "GET" && request.path == "/v1/models" -> {
                                val chatAlreadyStarted = requests.any {
                                    it.method == "POST" && it.path == "/v1/chat/completions"
                                }
                                if (dropAfterFirstStreamEvent && chatAlreadyStarted) {
                                    // The fixture represents a server that has gone offline,
                                    // not one that remains reachable and returns an HTTP error.
                                    // Closing this probe socket keeps automatic reconnect from
                                    // replacing the original in-flight interruption message.
                                    return@use
                                } else {
                                    respond(
                                        socket,
                                        status = 200,
                                        contentType = "application/json",
                                        body = """{"data":[{"id":"lantern-chat-flow-model"}]}"""
                                    )
                                }
                            }
                            request.method == "POST" && request.path == "/v1/chat/completions" -> {
                                streamChatReply(socket)
                            }
                            else -> respond(
                                socket,
                                status = 404,
                                contentType = "application/json",
                                body = """{"error":"not found"}"""
                            )
                        }
                    }
                } catch (error: SocketException) {
                    if (!closed.get()) break
                } catch (_: Exception) {
                    if (!closed.get()) break
                }
            }
        }

        private fun streamChatReply(socket: Socket) {
            val first = (
                """data: {"choices":[{"delta":{"content":"Hello"}}]}"""
                    + "\n\n"
                ).toByteArray(Charsets.UTF_8)
            val remainder = (
                """data: {"choices":[{"delta":{"content":" from the loopback model."}}]}"""
                    + "\n"
                    + "data: [DONE]\n\n"
                ).toByteArray(Charsets.UTF_8)
            val headers = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: text/event-stream; charset=utf-8\r\n")
                append("Cache-Control: no-cache\r\n")
                append("Content-Length: ").append(first.size + remainder.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(Charsets.US_ASCII)

            val output = socket.getOutputStream()
            output.write(headers)
            output.write(first)
            output.flush()
            firstStreamEvent.countDown()
            if (dropAfterFirstStreamEvent) {
                // Return without the advertised remainder. Closing the accepted socket
                // simulates a genuine mid-stream network interruption for OkHttp.
                return
            }
            remainingStream.await(20, TimeUnit.SECONDS)
            output.write(remainder)
            output.flush()
        }

        private fun respond(
            socket: Socket,
            status: Int,
            contentType: String,
            body: String
        ) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            val reason = when (status) {
                200 -> "OK"
                503 -> "Service Unavailable"
                else -> "Not Found"
            }
            val headers = buildString {
                append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Content-Length: ").append(bytes.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(Charsets.US_ASCII)
            socket.getOutputStream().apply {
                write(headers)
                write(bytes)
                flush()
            }
        }

        private fun readRequest(input: InputStream): Request? {
            val requestLine = readLine(input) ?: return null
            val parts = requestLine.split(' ')
            if (parts.size < 2) return null
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val separator = line.indexOf(':')
                if (separator > 0) {
                    headers[line.substring(0, separator).trim().lowercase()] =
                        line.substring(separator + 1).trim()
                }
            }
            val length = headers["content-length"]?.toIntOrNull() ?: 0
            val body = ByteArray(length)
            var offset = 0
            while (offset < length) {
                val count = input.read(body, offset, length - offset)
                if (count < 0) throw EOFException("Request body ended early.")
                offset += count
            }
            return Request(
                method = parts[0],
                path = parts[1],
                body = String(body, Charsets.UTF_8)
            )
        }

        private fun readLine(input: InputStream): String? {
            val bytes = ByteArrayOutputStream()
            while (true) {
                val next = input.read()
                if (next < 0) {
                    return if (bytes.size() == 0) null
                    else String(bytes.toByteArray(), Charsets.US_ASCII)
                }
                if (next == 10) break
                if (next != 13) bytes.write(next)
            }
            return String(bytes.toByteArray(), Charsets.US_ASCII)
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                remainingStream.countDown()
                runCatching { serverSocket.close() }
                worker.join(2_000)
            }
        }

        data class Request(
            val method: String,
            val path: String,
            val body: String
        )
    }
}
