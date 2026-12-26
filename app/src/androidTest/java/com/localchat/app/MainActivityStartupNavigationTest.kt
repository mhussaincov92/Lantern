package com.localchat.app

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises MainActivity's real startup routing without relying on a saved
 * endpoint, API key, user's conversation history or a live model server.
 *
 * Only the startup URL and its explicit-configuration marker are temporarily
 * overridden. Their exact prior values/presence are restored after each test.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityStartupNavigationTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun ordinaryLaunchWithoutConfiguredServerShowsServerSetup() {
        withBlankStartupServer { context ->
            val intent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
            }

            ActivityScenario.launch<MainActivity>(intent).use {
                composeRule.waitUntil(timeoutMillis = 20_000) {
                    composeRule.onAllNodesWithContentDescription("Scan local Wi-Fi network")
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                }

                composeRule.onNodeWithText("Server Setup").assertIsDisplayed()
                composeRule.onNodeWithContentDescription("Scan local Wi-Fi network")
                    .assertIsDisplayed()
                assertTrue(
                    "Chat composer should not be present on the Server Setup screen.",
                    composeRule.onAllNodesWithContentDescription("Message input")
                        .fetchSemanticsNodes()
                        .isEmpty()
                )
            }
        }
    }

    @Test
    fun incomingTextShareOpensChatAndPreservesDraftWithoutConfiguredServer() {
        withBlankStartupServer { context ->
            val sharedText = "Lantern startup test shared draft"
            val intent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, sharedText)
            }

            ActivityScenario.launch<MainActivity>(intent).use {
                composeRule.waitUntil(timeoutMillis = 20_000) {
                    composeRule.onAllNodesWithText(sharedText)
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                }

                composeRule.onNodeWithText("Lantern").assertIsDisplayed()
                composeRule.onNodeWithText("Chat with a local model through Lantern.")
                    .assertIsDisplayed()
                composeRule.onNodeWithContentDescription("Message input")
                    .assertIsDisplayed()
                    .assertTextEquals(sharedText)
            }
        }
    }

    private fun withBlankStartupServer(block: (Context) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

        val hadUrl = preferences.contains("url")
        val previousUrl = preferences.getString("url", null)
        val explicitKey = "server_url_explicitly_configured"
        val hadExplicitMarker = preferences.contains(explicitKey)
        val previousExplicitMarker = preferences.getBoolean(explicitKey, false)

        try {
            check(
                preferences.edit()
                    .putString("url", "")
                    .putBoolean(explicitKey, false)
                    .commit()
            ) {
                "Could not temporarily isolate the server URL for this startup test."
            }

            block(context)
        } finally {
            val restore = preferences.edit()
            if (hadUrl) {
                restore.putString("url", previousUrl)
            } else {
                restore.remove("url")
            }
            if (hadExplicitMarker) {
                restore.putBoolean(explicitKey, previousExplicitMarker)
            } else {
                restore.remove(explicitKey)
            }
            check(restore.commit()) {
                "Could not restore the original server startup preferences after the test."
            }
        }
    }
}
