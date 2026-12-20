package com.localchat.app

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ConversationRepositoryTest {
    private lateinit var context: Context
    private lateinit var database: LanternDatabase
    private lateinit var repository: ConversationRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(LanternDatabase.DATABASE_NAME)
        File(context.filesDir, "attachments").deleteRecursively()
        database = LanternDatabase(context)
        repository = ConversationRepository(database, AttachmentStore(context))
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(LanternDatabase.DATABASE_NAME)
        File(context.filesDir, "attachments").deleteRecursively()
    }

    @Test
    fun saveAndLoadConversationPreservesTurnOrderAndMetadata() {
        val original = StoredConversation(
            id = "conversation-1",
            title = "A saved chat",
            createdAt = 100L,
            updatedAt = 200L,
            systemPrompt = "Be concise",
            promptPresetId = "preset-1",
            turns = listOf(
                StoredTurn(
                    id = "message-1",
                    user = "First question",
                    answer = "First answer",
                    tokenCount = 12,
                    speedTps = 3.5,
                    createdAt = 110L
                ),
                StoredTurn(
                    id = "message-2",
                    user = "Second question",
                    answer = "Second answer",
                    tokenCount = 20,
                    speedTps = 4.25,
                    createdAt = 120L
                )
            )
        )

        repository.saveConversation(original)

        val loaded = repository.loadConversation(original.id)
        assertNotNull(loaded)
        assertEquals(original.id, loaded!!.id)
        assertEquals(original.title, loaded.title)
        assertEquals(original.createdAt, loaded.createdAt)
        assertEquals(original.systemPrompt, loaded.systemPrompt)
        assertEquals(original.promptPresetId, loaded.promptPresetId)
        assertEquals(listOf("message-1", "message-2"), loaded.turns.map { it.id })
        assertEquals(listOf("First question", "Second question"), loaded.turns.map { it.user })
        assertEquals(listOf("First answer", "Second answer"), loaded.turns.map { it.answer })
        assertEquals(2, repository.listConversations().single().turnCount)
    }

    @Test
    fun textExportKeepsDuplicateTitlesDistinctAndMarksAttachments() {
        repository.saveConversation(
            StoredConversation(
                id = "chat-a",
                title = "Same title",
                createdAt = 1L,
                updatedAt = 10L,
                turns = listOf(StoredTurn(user = "Photo and audio", images = listOf("AQID"), audio = "BAUG"))
            )
        )
        repository.saveConversation(
            StoredConversation(
                id = "chat-b",
                title = "Same title",
                createdAt = 2L,
                updatedAt = 20L,
                turns = listOf(StoredTurn(user = "Text only"))
            )
        )

        val (history, historyTimes) = repository.exportTextHistory()

        assertEquals(2, history.length())
        assertTrue(history.has("chat-a"))
        assertTrue(history.has("chat-b"))
        assertEquals(10L, historyTimes.getLong("chat-a"))
        val exportedTurn = history.getJSONObject("chat-a")
            .getJSONArray("turns")
            .getJSONObject(0)
        assertEquals("Photo and audio [Photo attached] [Audio attached]", exportedTurn.getString("user"))
        assertFalse(exportedTurn.has("images"))
        assertFalse(exportedTurn.has("audio"))
    }

    @Test
    fun restoreIsIdempotentAndPreservesConversationsMissingFromBackup() {
        repository.saveConversation(
            StoredConversation(
                id = "local-chat",
                title = "Keep me",
                createdAt = 1L,
                updatedAt = 2L,
                turns = listOf(StoredTurn(user = "Local message"))
            )
        )
        val initialHistory = historyWithTurn("Imported title", "Question", "Original answer")
        val times = JSONObject().put("stable-key", 123L)

        assertEquals(1, repository.restoreBackupHistory(initialHistory, times))
        val importedId = repository.listConversations()
            .single { it.title == "Imported title" }.id

        val updatedHistory = historyWithTurn("Imported title revised", "Question revised", "Updated answer")
        assertEquals(1, repository.restoreBackupHistory(updatedHistory, times))

        val conversations = repository.listConversations()
        assertEquals(2, conversations.size)
        assertEquals(1, conversations.count { it.id == importedId })
        assertTrue(conversations.any { it.id == "local-chat" && it.title == "Keep me" })
        val imported = repository.loadConversation(importedId)
        assertNotNull(imported)
        assertEquals("Imported title revised", imported!!.title)
        assertEquals("Question revised", imported.turns.single().user)
        assertEquals("Updated answer", imported.turns.single().answer)
    }

    @Test
    fun invalidLaterTurnRollsBackEntireRestoreTransaction() {
        val turns = JSONArray()
            .put(JSONObject().put("user", "Valid first turn").put("answer", "Saved temporarily"))
            .put("not-a-turn")
        val history = JSONObject().put(
            "atomic-key",
            JSONObject().put("title", "Must roll back").put("turns", turns)
        )

        val error = runCatching {
            repository.restoreBackupHistory(history, JSONObject())
        }.exceptionOrNull()

        assertNotNull(error)
        assertTrue(error is IllegalArgumentException)
        assertTrue(repository.listConversations().isEmpty())
        assertNull(repository.loadConversation("missing"))
    }

    private fun historyWithTurn(title: String, user: String, answer: String): JSONObject =
        JSONObject().put(
            "stable-key",
            JSONObject()
                .put("title", title)
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("user", user)
                            .put("answer", answer)
                            .put("tokens", 8)
                            .put("speed", 2.5)
                    )
                )
        )
}
