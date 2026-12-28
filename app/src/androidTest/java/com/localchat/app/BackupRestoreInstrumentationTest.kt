package com.localchat.app

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real Settings > Backup & Restore import journey.
 *
 * The backup file is created in the emulator's Downloads collection, selected
 * through Android's document picker, and imported by MainActivity's registered
 * OpenDocument result callback. The test verifies that the imported conversation
 * is committed to SQLite, can be opened from History, and survives Activity
 * recreation. Only uniquely generated test data and the test document are removed.
 */
@RunWith(AndroidJUnit4::class)
class BackupRestoreInstrumentationTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun restoringBackupImportsChatHistoryIntoSqliteAndSurvivesActivityRecreation() {
        assumeTrue(
            "The Downloads document picker used by this journey requires Android 10 or newer.",
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        )

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val resolver = context.contentResolver
        val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val application = context.applicationContext as LanternApplication
        val repository = application.conversationRepository
        val originalPreferences = preferences.all.toMap()
        val originalActiveConversationId = repository.getAppState("active_conversation_id")

        val id = UUID.randomUUID().toString()
        val backupKey = "android_restore_$id"
        val backupTitle = "Restored conversation $id"
        val userPrompt = "Imported user question $id"
        val assistantReply = "Imported assistant answer $id"
        val backupFileName = "lantern-restore-$id.json"
        val now = System.currentTimeMillis()
        var backupUri: Uri? = null
        var importedConversationId: String? = null

        try {
            val historyTurns = JSONArray().put(
                JSONObject()
                    .put("user", userPrompt)
                    .put("answer", assistantReply)
                    .put("tokens", 23)
                    .put("speed", 11.5)
            )
            val history = JSONObject().put(
                backupKey,
                JSONObject()
                    .put("title", backupTitle)
                    .put("turns", historyTurns)
            )
            val backup = JSONObject()
                .put("history", history)
                .put("history_times", JSONObject().put(backupKey, now - 30_000L))
                .toString(2)

            val downloadValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, backupFileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            backupUri = resolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                downloadValues
            )
            assertNotNull("Could not create the isolated backup file in Downloads.", backupUri)
            resolver.openOutputStream(backupUri!!, "w")?.use { output ->
                output.write(backup.toByteArray(Charsets.UTF_8))
            } ?: throw AssertionError("Could not write the isolated backup file.")
            val publishValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            assertTrue(
                "Could not publish the isolated backup file to the document picker.",
                resolver.update(backupUri!!, publishValues, null, null) == 1
            )

            // This test package starts with its own isolated app state. Restore it
            // afterwards rather than clearing the application database or user data.
            repository.setAppState("active_conversation_id", null)
            check(
                preferences.edit()
                    .clear()
                    .putString("url", "http://127.0.0.1:0")
                    .putBoolean("server_url_explicitly_configured", false)
                    .putString("model", "")
                    .putString("key", "")
                    .putString("saved_servers", "[]")
                    .commit()
            ) {
                "Could not isolate Lantern settings for the backup-restore test."
            }

            LoopbackModelServer().use { server ->
                check(
                    preferences.edit()
                        .putString("url", server.baseUrl)
                        .putBoolean("server_url_explicitly_configured", true)
                        .putString("model", MODEL_ID)
                        .commit()
                ) {
                    "Could not configure the loopback model endpoint for the restore journey."
                }
                if (Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                ) {
                    grantNotificationPermissionForTest(context)
                }

                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use { scenario ->
                    waitForChat()

                    composeRule.onNodeWithContentDescription("Settings")
                        .assertIsDisplayed()
                        .performClick()
                    composeRule.onNodeWithText("Backup & Restore")
                        .assertIsDisplayed()
                        .performClick()
                    composeRule.onNodeWithContentDescription(
                        "Import credential-free settings from JSON; server keys are not imported"
                    ).assertIsDisplayed().performClick()

                    selectBackupFileThroughDocumentPicker(backupFileName)

                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        repository.listConversations().any {
                            it.title == backupTitle && it.turnCount == 1
                        } &&
                            composeRule.onAllNodesWithContentDescription("Message input")
                                .fetchSemanticsNodes().isNotEmpty()
                    }

                    composeRule.onNodeWithContentDescription("Chat history")
                        .assertIsDisplayed()
                        .performClick()

                    val importedHistoryItem =
                        composeRule.onNodeWithContentDescription("Open conversation $backupTitle")
                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithContentDescription(
                            "Open conversation $backupTitle"
                        ).fetchSemanticsNodes().isNotEmpty()
                    }
                    importedHistoryItem.assertIsDisplayed().performClick()

                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithText(userPrompt)
                            .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(assistantReply)
                                .fetchSemanticsNodes().isNotEmpty()
                    }

                    val importedSummary = repository.listConversations()
                        .singleOrNull { it.title == backupTitle }
                    assertNotNull(
                        "The imported conversation must be represented by one SQLite record.",
                        importedSummary
                    )
                    importedConversationId = importedSummary!!.id
                    val importedConversation =
                        repository.loadConversation(importedConversationId!!)
                    assertNotNull(
                        "The imported conversation and its turns must be readable from SQLite.",
                        importedConversation
                    )
                    assertEquals(userPrompt, importedConversation!!.turns.single().user)
                    assertEquals(assistantReply, importedConversation.turns.single().answer)
                    assertEquals(
                        "Opening the imported item must select it as the active conversation.",
                        importedConversationId,
                        repository.getAppState("active_conversation_id")
                    )

                    // Recreate the actual Activity after selecting the restored chat.
                    // SQLite, not the previous Compose state, must supply the transcript.
                    scenario.recreate()
                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(userPrompt)
                            .fetchSemanticsNodes().isNotEmpty() &&
                            composeRule.onAllNodesWithText(assistantReply)
                                .fetchSemanticsNodes().isNotEmpty()
                    }
                    assertEquals(
                        "Activity recreation must retain the imported conversation selection.",
                        importedConversationId,
                        repository.getAppState("active_conversation_id")
                    )
                    composeRule.onNodeWithContentDescription("Message input").assertIsDisplayed()
                }
            }
        } finally {
            try {
                val candidates = runCatching { repository.listConversations() }
                    .getOrDefault(emptyList())
                    .filter { it.title == backupTitle }
                candidates.forEach { summary ->
                    runCatching { repository.deleteConversation(summary.id) }
                }
            } finally {
                repository.setAppState("active_conversation_id", originalActiveConversationId)
                restorePreferences(preferences, originalPreferences)
                backupUri?.let { uri ->
                    runCatching { resolver.delete(uri, null, null) }
                }
            }
        }
    }

    @Test
    fun restoringBackupRejectsSuppliedCredentialsAndRetainsMatchingLocalCredentials() {
        assumeTrue(
            "The Downloads document picker used by this journey requires Android 10 or newer.",
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        )

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val resolver = context.contentResolver
        val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val originalPreferences = preferences.all.toMap()

        val id = UUID.randomUUID().toString()
        val backupFileName = "lantern-credentials-$id.json"
        val importedMatchingName = "Imported matching server $id"
        val importedOtherName = "Imported other server $id"
        // Keep the saved-profile credential separate from the active server credential.
        // Both credentials are local, but they intentionally belong to different endpoints.
        val savedServerBase = "http://192.0.2.43:11434"
        val activeLocalSecret = "local-active-secret-$id"
        val savedLocalSecret = "local-saved-secret-$id"
        val attackerActiveSecret = "backup-active-secret-$id"
        val attackerMatchingSecret = "backup-matching-secret-$id"
        val attackerOtherSecret = "backup-other-secret-$id"
        val activeLocalCiphertext = CredentialVault.encrypt(activeLocalSecret)
        val savedLocalCiphertext = CredentialVault.encrypt(savedLocalSecret)
        var backupUri: Uri? = null

        try {
            LoopbackModelServer().use { server ->
                val existingSavedServers = JSONArray().put(
                    JSONObject()
                        .put("name", "Existing local server")
                        .put("base", savedServerBase)
                        .put("key", savedLocalCiphertext)
                        .put("backend", "OpenAI-compatible API")
                        .put("api_protocol", "openai")
                        .put("server_type", "openai_compatible")
                ).toString()

                check(
                    preferences.edit()
                        .clear()
                        .putString("url", server.baseUrl)
                        .putBoolean("server_url_explicitly_configured", true)
                        .putString("model", MODEL_ID)
                        .putString("key", activeLocalCiphertext)
                        .putString("saved_servers", existingSavedServers)
                        .commit()
                ) {
                    "Could not prepare isolated local credentials for the restore test."
                }

                val importedSavedServers = JSONArray()
                    .put(
                        JSONObject()
                            .put("name", importedMatchingName)
                            // A trailing slash must still identify the same endpoint.
                            .put("base", "$savedServerBase/")
                            .put("key", attackerMatchingSecret)
                            .put("backend", "OpenAI-compatible API")
                            .put("api_protocol", "openai")
                            .put("server_type", "openai_compatible")
                    )
                    .put(
                        JSONObject()
                            .put("name", importedOtherName)
                            .put("base", "http://192.0.2.44:11434")
                            .put("key", attackerOtherSecret)
                            .put("backend", "Ollama API")
                            .put("api_protocol", "ollama")
                            .put("server_type", "ollama")
                    )
                val backup = JSONObject()
                    .put("url", "${server.baseUrl}/")
                    .put("key", attackerActiveSecret)
                    .put("saved_servers", importedSavedServers.toString())
                    .toString(2)

                val downloadValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, backupFileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/"
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                backupUri = resolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    downloadValues
                )
                assertNotNull("Could not create the isolated credential backup in Downloads.", backupUri)
                resolver.openOutputStream(backupUri!!, "w")?.use { output ->
                    output.write(backup.toByteArray(Charsets.UTF_8))
                } ?: throw AssertionError("Could not write the isolated credential backup.")
                val publishValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                assertTrue(
                    "Could not publish the isolated credential backup.",
                    resolver.update(backupUri!!, publishValues, null, null) == 1
                )

                if (Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                ) {
                    grantNotificationPermissionForTest(context)
                }

                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    waitForChat()

                    composeRule.onNodeWithContentDescription("Settings")
                        .assertIsDisplayed()
                        .performClick()
                    composeRule.onNodeWithText("Backup & Restore")
                        .assertIsDisplayed()
                        .performClick()
                    composeRule.onNodeWithContentDescription(
                        "Import credential-free settings from JSON; server keys are not imported"
                    ).assertIsDisplayed().performClick()

                    selectBackupFileThroughDocumentPicker(backupFileName)

                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        savedServersContainEndpoint(preferences, savedServerBase) &&
                            composeRule.onAllNodesWithContentDescription("Message input")
                                .fetchSemanticsNodes().isNotEmpty()
                    }

                    // A top-level credential from the backup must not replace the
                    // active key, even when the imported endpoint is the same URL.
                    val storedActiveCredential = preferences.getString("key", "").orEmpty()
                    assertTrue(
                        "The active local credential must remain encrypted in preferences.",
                        CredentialVault.isEncrypted(storedActiveCredential)
                    )
                    assertEquals(
                        activeLocalSecret,
                        CredentialVault.readPreference(preferences, "key")
                    )

                    val savedAfterImport = JSONArray(
                        preferences.getString("saved_servers", "[]")
                    )
                    val savedServerRecords = (0 until savedAfterImport.length())
                        .map { savedAfterImport.getJSONObject(it) }
                    // Server labels can be regenerated by a connection refresh.
                    // Match by the normalised endpoint, which is the server identity
                    // used by Lantern's credential merge policy.
                    val matchingBase = ServerUrlValidator.normalize("$savedServerBase/")
                    val matching = savedServerRecords.singleOrNull {
                        ServerUrlValidator.normalize(it.optString("base")) == matchingBase
                    } ?: throw AssertionError(
                        "The matching saved-server endpoint was not retained. " +
                            "Saved endpoints: ${savedServerRecords.map { it.optString("base") }}"
                    )
                    val storedMatchingCredential = matching.getString("key")
                    assertTrue(
                        "The matching local server credential must remain encrypted.",
                        CredentialVault.isEncrypted(storedMatchingCredential)
                    )
                    assertEquals(
                        savedLocalSecret,
                        CredentialVault.decryptForRuntime(
                            storedMatchingCredential,
                            "credential-safety instrumentation assertion"
                        )
                    )

                    // No local key exists for this different endpoint, so its
                    // attacker-supplied key must be discarded, not carried over.
                    val otherBase = ServerUrlValidator.normalize("http://192.0.2.44:11434")
                    val other = savedServerRecords.singleOrNull {
                        ServerUrlValidator.normalize(it.optString("base")) == otherBase
                    } ?: throw AssertionError(
                        "The imported non-matching server endpoint was not retained. " +
                            "Saved endpoints: ${savedServerRecords.map { it.optString("base") }}"
                    )
                    // Lantern's serializer deliberately writes an empty key field for
                    // every saved-server record. Security means the imported value is
                    // blank, not that the JSON property is absent.
                    assertTrue(
                        "A non-matching imported server must not gain a credential.",
                        other.optString("key").isBlank()
                    )

                    val persistedServers = preferences.getString("saved_servers", "[]").orEmpty()
                    assertTrue(!persistedServers.contains(attackerActiveSecret))
                    assertTrue(!persistedServers.contains(attackerMatchingSecret))
                    assertTrue(!persistedServers.contains(attackerOtherSecret))
                }
            }
        } finally {
            restorePreferences(preferences, originalPreferences)
            backupUri?.let { uri ->
                runCatching { resolver.delete(uri, null, null) }
            }
        }
    }

    private fun savedServersContainEndpoint(
        preferences: SharedPreferences,
        endpoint: String
    ): Boolean = runCatching {
        val saved = JSONArray(preferences.getString("saved_servers", "[]"))
        val expected = ServerUrlValidator.normalize(endpoint)
        (0 until saved.length()).any { index ->
            ServerUrlValidator.normalize(
                saved.getJSONObject(index).optString("base")
            ) == expected
        }
    }.getOrDefault(false)

    private fun waitForChat() {
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithContentDescription("Message input")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Message input").assertIsDisplayed()
    }

    private fun selectBackupFileThroughDocumentPicker(fileName: String) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        var file = device.wait(Until.findObject(By.text(fileName)), 15_000)

        if (file == null) {
            // DocumentsUI may open in Recent. Navigate to Downloads if the newly
            // created MediaStore item is not included in the initial recent list.
            val rootsButton = device.findObject(By.desc("Show roots"))
                ?: device.findObject(By.desc("Show navigation drawer"))
            rootsButton?.click()
            val downloads = device.wait(Until.findObject(By.text("Downloads")), 8_000)
            downloads?.click()
            file = device.wait(Until.findObject(By.text(fileName)), 12_000)
        }

        checkNotNull(file) {
            "Android's document picker did not show the seeded backup file '$fileName'. " +
                "Current picker package: ${device.currentPackageName}."
        }.click()
    }

    private fun launcherIntent(context: Context) =
        Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

    private fun grantNotificationPermissionForTest(context: Context) {
        if (Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand(
                "pm grant ${context.packageName} ${Manifest.permission.POST_NOTIFICATIONS}"
            )
        ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
        check(
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        ) {
            "Could not grant notification permission for the isolated backup-restore test."
        }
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
            "Could not restore the original Lantern settings after the backup-restore test."
        }
    }

    private class LoopbackModelServer : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val serverSocket = ServerSocket(
            0,
            8,
            InetAddress.getByName("127.0.0.1")
        )
        private val paths = ConcurrentLinkedQueue<String>()
        private val worker = Thread(
            { serveRequests() },
            "lantern-backup-restore-loopback-server"
        ).apply {
            isDaemon = true
            start()
        }

        val baseUrl: String = "http://127.0.0.1:${serverSocket.localPort}"

        private fun serveRequests() {
            while (!closed.get()) {
                try {
                    serverSocket.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val reader = BufferedReader(
                            InputStreamReader(socket.getInputStream(), Charsets.US_ASCII)
                        )
                        val requestLine = reader.readLine() ?: return@use
                        val path = requestLine.split(' ').getOrNull(1).orEmpty()
                        paths.add(path)
                        while (reader.readLine()?.isNotEmpty() == true) {
                            // Consume request headers before writing the response.
                        }
                        writeResponse(socket, path)
                    }
                } catch (error: SocketException) {
                    if (!closed.get()) break
                } catch (_: Exception) {
                    if (!closed.get()) break
                }
            }
        }

        private fun writeResponse(socket: Socket, path: String) {
            val status = if (path == "/v1/models") 200 else 404
            val body = if (status == 200) {
                """{"data":[{"id":"$MODEL_ID","loaded":true}]}"""
            } else {
                """{"error":{"message":"Not found"}}"""
            }
            val reason = if (status == 200) "OK" else "Not Found"
            val bytes = body.toByteArray(Charsets.UTF_8)
            val headers = buildString {
                append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
                append("Content-Type: application/json; charset=utf-8\r\n")
                append("Content-Length: ").append(bytes.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(Charsets.US_ASCII)
            socket.getOutputStream().apply {
                write(headers)
                write(bytes)
                flush()
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                runCatching { serverSocket.close() }
                worker.join(2_000)
            }
        }
    }

    private companion object {
        const val MODEL_ID = "lantern-backup-restore-model"
    }
}
