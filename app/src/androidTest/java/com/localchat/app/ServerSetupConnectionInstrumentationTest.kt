package com.localchat.app

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.fetchSemanticsNodes
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises real MainActivity server setup using an ephemeral loopback HTTP
 * fixture. No personal endpoint, credential, model server or persisted app
 * state is used. All SharedPreferences are restored after the Activity closes.
 */
@RunWith(AndroidJUnit4::class)
class ServerSetupConnectionInstrumentationTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun successfulConnectionSavesEndpointSelectsModelAndOpensChat() {
        withIsolatedSettings { context, preferences ->
            LoopbackModelServer(
                responseStatus = 200,
                responseBody = """{"data":[{"id":"lantern-dev-test-model","loaded":true}]}"""
            ).use { server ->
                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    waitForServerSetup()
                    composeRule.onAllNodes(hasSetTextAction())
                        .onFirst()
                        .performTextInput(server.baseUrl)
                    composeRule.onNodeWithContentDescription("Test connection and select model")
                        .performClick()

                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText("Select Model")
                            .fetchSemanticsNodes()
                            .isNotEmpty()
                    }
                    composeRule.onNodeWithContentDescription(
                        "lantern-dev-test-model, Downloaded / Ready"
                    ).assertIsDisplayed().performClick()

                    composeRule.waitUntil(timeoutMillis = 20_000) {
                        composeRule.onAllNodesWithContentDescription("Message input")
                            .fetchSemanticsNodes()
                            .isNotEmpty()
                    }
                    composeRule.onNodeWithContentDescription("Message input").assertIsDisplayed()

                    assertTrue(
                        "The connection flow must request the OpenAI-compatible model catalogue.",
                        server.requestPaths.contains("/v1/models")
                    )
                    assertEquals(server.baseUrl, preferences.getString("url", ""))
                    assertEquals(
                        "lantern-dev-test-model",
                        preferences.getString("model", "")
                    )
                    assertTrue(
                        "A successful user connection must mark the endpoint as explicitly configured.",
                        preferences.getBoolean("server_url_explicitly_configured", false)
                    )
                    val savedServers = JSONArray(preferences.getString("saved_servers", "[]"))
                    assertEquals(1, savedServers.length())
                    assertEquals(server.baseUrl, savedServers.getJSONObject(0).getString("base"))
                }
            }
        }
    }

    @Test
    fun authenticationFailureKeepsServerSetupVisibleAndExplainsRecovery() {
        withIsolatedSettings { context, preferences ->
            LoopbackModelServer(
                responseStatus = 401,
                responseBody = """{"error":{"message":"Test API key required"}}"""
            ).use { server ->
                ActivityScenario.launch<MainActivity>(launcherIntent(context)).use {
                    waitForServerSetup()
                    composeRule.onAllNodes(hasSetTextAction())
                        .onFirst()
                        .performTextInput(server.baseUrl)
                    composeRule.onNodeWithContentDescription("Test connection and select model")
                        .performClick()

                    composeRule.waitUntil(timeoutMillis = 30_000) {
                        composeRule.onAllNodesWithText(
                            "The server responded but needs attention",
                            substring = true
                        ).fetchSemanticsNodes().isNotEmpty()
                    }
                    composeRule.onNodeWithContentDescription("Scan local Wi-Fi network")
                        .assertIsDisplayed()
                    assertTrue(
                        "An authentication failure must not navigate into Chat.",
                        composeRule.onAllNodesWithContentDescription("Message input")
                            .fetchSemanticsNodes()
                            .isEmpty()
                    )
                    assertTrue(
                        "The fake server should have received the model-catalogue request.",
                        server.requestPaths.contains("/v1/models")
                    )
                    assertEquals(
                        "A failed authentication must not create a saved server entry.",
                        0,
                        JSONArray(preferences.getString("saved_servers", "[]")).length()
                    )
                }
            }
        }
    }

    private fun launcherIntent(context: Context) = Intent(context, MainActivity::class.java).apply {
        action = Intent.ACTION_MAIN
        addCategory(Intent.CATEGORY_LAUNCHER)
    }

    private fun waitForServerSetup() {
        composeRule.waitUntil(timeoutMillis = 20_000) {
            composeRule.onAllNodesWithContentDescription("Scan local Wi-Fi network")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithText("Server Setup").assertIsDisplayed()
    }

    private fun withIsolatedSettings(
        block: (Context, SharedPreferences) -> Unit
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val original = preferences.all.toMap()

        try {
            check(
                preferences.edit()
                    .clear()
                    .putString("url", "")
                    .putBoolean("server_url_explicitly_configured", false)
                    .putString("saved_servers", "[]")
                    .putString("key", "")
                    .putString("model", "")
                    .commit()
            ) {
                "Could not isolate Lantern settings for the server setup test."
            }
            block(context, preferences)
        } finally {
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
                "Could not restore the original Lantern settings after the server setup test."
            }
        }
    }

    private class LoopbackModelServer(
        private val responseStatus: Int,
        private val responseBody: String
    ) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val serverSocket = ServerSocket(
            0,
            8,
            InetAddress.getByName("127.0.0.1")
        )
        private val paths = ConcurrentLinkedQueue<String>()
        private val worker = Thread(
            { serveRequests() },
            "lantern-loopback-model-server"
        ).apply {
            isDaemon = true
            start()
        }

        val baseUrl: String = "http://127.0.0.1:${serverSocket.localPort}"

        val requestPaths: List<String>
            get() = paths.toList()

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
                } catch (error: Exception) {
                    if (!closed.get()) break
                }
            }
        }

        private fun writeResponse(socket: Socket, path: String) {
            val status = if (path == "/v1/models") responseStatus else 404
            val body = if (path == "/v1/models") responseBody else "{}"
            val reason = when (status) {
                200 -> "OK"
                401 -> "Unauthorized"
                else -> "Not Found"
            }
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
}
