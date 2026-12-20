package com.localchat.app

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
    private lateinit var attachmentStore: AttachmentStore

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(LanternDatabase.DATABASE_NAME)
        File(context.filesDir, "attachments").deleteRecursively()
        database = LanternDatabase(context)
        attachmentStore = AttachmentStore(context)
        repository = ConversationRepository(database, attachmentStore)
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

    @Test
    fun failedConversationReplacementRollsBackRowsAndRemovesOnlyNewFiles() {
        val original = StoredConversation(
            id = "rollback-chat",
            title = "Original",
            createdAt = 1L,
            updatedAt = 2L,
            turns = listOf(StoredTurn(user = "Original turn", images = listOf("AQID"), id = "original-message"))
        )
        repository.saveConversation(original)
        val originalReference = repository.loadConversation(original.id)!!
            .turns.single().imageReferences.single()
        val originalFile = File(context.filesDir, originalReference.relativePath)

        val replacement = original.copy(
            title = "Must not commit",
            updatedAt = 3L,
            turns = listOf(
                StoredTurn(user = "New attachment", images = listOf("BAUG"), id = "duplicate-message"),
                StoredTurn(user = "Duplicate primary key", id = "duplicate-message")
            )
        )
        val failure = runCatching { repository.saveConversation(replacement) }.exceptionOrNull()

        assertNotNull(failure)
        assertTrue(originalFile.isFile)
        assertArrayEquals(byteArrayOf(1, 2, 3), attachmentStore.readBytes(
            originalReference.relativePath,
            originalReference.sha256,
            originalReference.byteSize
        ))
        val restored = repository.loadConversation(original.id)
        assertNotNull(restored)
        assertEquals("Original", restored!!.title)
        assertEquals(listOf("Original turn"), restored.turns.map { it.user })
        assertEquals(originalReference.relativePath, restored.turns.single().imageReferences.single().relativePath)
        assertEquals(1, File(context.filesDir, "attachments").listFiles().orEmpty().size)
    }

    @Test
    fun deletingConversationPreservesAttachmentSharedByAnotherConversation() {
        repository.saveConversation(
            StoredConversation(
                id = "attachment-owner",
                title = "Original owner",
                createdAt = 1L,
                updatedAt = 2L,
                turns = listOf(StoredTurn(user = "Image", images = listOf("AQID"), id = "owner-message"))
            )
        )
        val sharedReference = repository.loadConversation("attachment-owner")!!
            .turns.single().imageReferences.single()
        repository.saveConversation(
            StoredConversation(
                id = "attachment-sharing",
                title = "Second reference",
                createdAt = 3L,
                updatedAt = 4L,
                turns = listOf(
                    StoredTurn(
                        user = "Shared image",
                        id = "sharing-message",
                        imageReferences = listOf(sharedReference)
                    )
                )
            )
        )

        assertTrue(repository.deleteConversation("attachment-owner"))

        val surviving = repository.loadConversation("attachment-sharing")
        assertNotNull(surviving)
        val survivingReference = surviving!!.turns.single().imageReferences.single()
        assertEquals(sharedReference.relativePath, survivingReference.relativePath)
        assertArrayEquals(byteArrayOf(1, 2, 3), attachmentStore.readBytes(
            survivingReference.relativePath,
            survivingReference.sha256,
            survivingReference.byteSize
        ))
        assertFalse(repository.deleteConversation("attachment-owner"))
    }

    @Test
    fun restoreImportsLegacyImagePayloadIntoManagedAttachmentStorage() {
        val history = JSONObject().put(
            "legacy-photo-chat",
            JSONArray().put(
                JSONObject()
                    .put("user", "Describe this photo")
                    .put("answer", "A saved answer")
                    .put("image", "AQID")
            )
        )

        assertEquals(
            1,
            repository.restoreBackupHistory(
                history,
                JSONObject().put("legacy-photo-chat", 123L)
            )
        )

        val conversation = repository.listConversations().single()
        val restored = repository.loadConversation(conversation.id)
        assertNotNull(restored)
        val reference = restored!!.turns.single().imageReferences.single()
        assertEquals("image/jpeg", reference.mimeType)
        assertEquals(3L, reference.byteSize)
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            attachmentStore.readBytes(reference.relativePath, reference.sha256, reference.byteSize)
        )
        assertTrue(File(context.filesDir, reference.relativePath).isFile)
    }

    @Test
    fun failedImageBackupRestoreRollsBackExistingConversationAndNewFiles() {
        val key = "stable-image-key"
        val initialHistory = JSONObject().put(
            key,
            JSONObject()
                .put("title", "Original imported chat")
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("user", "Original image")
                            .put("image", "AQID")
                    )
                )
        )
        assertEquals(1, repository.restoreBackupHistory(initialHistory, JSONObject()))

        val original = repository.listConversations().single()
        val originalReference = repository.loadConversation(original.id)!!
            .turns.single().imageReferences.single()
        val originalFile = File(context.filesDir, originalReference.relativePath)

        val invalidReplacement = JSONObject().put(
            key,
            JSONObject()
                .put("title", "Must not replace")
                .put(
                    "turns",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("user", "New valid image")
                                .put("images", JSONArray().put("BAUG"))
                        )
                        .put(
                            JSONObject()
                                .put("user", "Invalid later image")
                                .put("images", JSONArray().put("===="))
                        )
                )
        )
        val failure = runCatching {
            repository.restoreBackupHistory(invalidReplacement, JSONObject())
        }.exceptionOrNull()

        assertNotNull(failure)
        assertTrue(originalFile.isFile)
        val afterFailure = repository.loadConversation(original.id)
        assertNotNull(afterFailure)
        assertEquals("Original imported chat", afterFailure!!.title)
        assertEquals(listOf("Original image"), afterFailure.turns.map { it.user })
        val retainedReference = afterFailure.turns.single().imageReferences.single()
        assertEquals(originalReference.relativePath, retainedReference.relativePath)
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            attachmentStore.readBytes(
                retainedReference.relativePath,
                retainedReference.sha256,
                retainedReference.byteSize
            )
        )
        assertEquals(1, File(context.filesDir, "attachments").listFiles().orEmpty().size)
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
