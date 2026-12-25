package com.localchat.app

import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityAssistantLaunchLifecycleTest {
    private var controller: org.robolectric.android.controller.ActivityController<MainActivity>? = null
    private lateinit var activity: MainActivity

    @Before
    fun setUp() {
        AssistantLaunchToken.clearForTest()
    }

    @After
    fun tearDown() {
        controller?.destroy()
        AssistantLaunchToken.clearForTest()
    }

    private fun deliverNewIntent(intent: Intent) {
        val method = MainActivity::class.java.getDeclaredMethod(
            "onNewIntent",
            Intent::class.java
        )
        method.isAccessible = true
        method.invoke(activity, intent)
    }

    @Test
    fun validOneUseTokenAuthorisesColdAssistantLaunch() {
        val token = AssistantLaunchToken.issue()
        val intent = Intent(Intent.ACTION_ASSIST)
            .putExtra(AssistantLaunchToken.EXTRA, token)

        controller = Robolectric.buildActivity(MainActivity::class.java, intent).create()
        activity = requireNotNull(controller).get()

        assertEquals(1, activity.assistantLaunchVersion)
        assertFalse(AssistantLaunchToken.consume(token))
    }

    @Test
    fun arbitraryColdAssistantIntentDoesNotAuthoriseAutoListening() {
        val validToken = AssistantLaunchToken.issue()
        val attackerIntent = Intent(Intent.ACTION_ASSIST)
            .putExtra(AssistantLaunchToken.EXTRA, "attacker-supplied-value")

        controller = Robolectric.buildActivity(MainActivity::class.java, attackerIntent).create()
        activity = requireNotNull(controller).get()

        assertEquals(0, activity.assistantLaunchVersion)
        // A mismatched exported intent must not consume the legitimate capability.
        assertTrue(AssistantLaunchToken.consume(validToken))
    }

    @Test
    fun nonAssistantColdIntentCannotConsumeAnAssistantToken() {
        val token = AssistantLaunchToken.issue()
        val intent = Intent(Intent.ACTION_VIEW)
            .putExtra(AssistantLaunchToken.EXTRA, token)

        controller = Robolectric.buildActivity(MainActivity::class.java, intent).create()
        activity = requireNotNull(controller).get()

        assertEquals(0, activity.assistantLaunchVersion)
        assertTrue(AssistantLaunchToken.consume(token))
    }

    @Test
    fun warmAssistantLaunchConsumesEachValidTokenOnce() {
        controller = Robolectric.buildActivity(MainActivity::class.java).create()
        activity = requireNotNull(controller).get()
        assertEquals(0, activity.assistantLaunchVersion)

        val firstToken = AssistantLaunchToken.issue()
        val firstIntent = Intent(Intent.ACTION_ASSIST)
            .putExtra(AssistantLaunchToken.EXTRA, firstToken)
        deliverNewIntent(firstIntent)

        assertEquals(1, activity.assistantLaunchVersion)
        deliverNewIntent(firstIntent)
        assertEquals(1, activity.assistantLaunchVersion)

        val secondToken = AssistantLaunchToken.issue()
        deliverNewIntent(
            Intent(Intent.ACTION_ASSIST).putExtra(AssistantLaunchToken.EXTRA, secondToken)
        )
        assertEquals(2, activity.assistantLaunchVersion)
    }

    @Test
    fun wrongWarmAssistantIntentDoesNotConsumeValidTokenOrIncrementVersion() {
        controller = Robolectric.buildActivity(MainActivity::class.java).create()
        activity = requireNotNull(controller).get()
        val validToken = AssistantLaunchToken.issue()

        deliverNewIntent(
            Intent(Intent.ACTION_ASSIST).putExtra(
                AssistantLaunchToken.EXTRA,
                "untrusted-value"
            )
        )

        assertEquals(0, activity.assistantLaunchVersion)
        assertTrue(AssistantLaunchToken.consume(validToken))
    }

    @Test
    fun nonAssistantWarmIntentDoesNotConsumeAssistantToken() {
        controller = Robolectric.buildActivity(MainActivity::class.java).create()
        activity = requireNotNull(controller).get()
        val token = AssistantLaunchToken.issue()

        deliverNewIntent(
            Intent(Intent.ACTION_VIEW).putExtra(AssistantLaunchToken.EXTRA, token)
        )

        assertEquals(0, activity.assistantLaunchVersion)
        assertTrue(AssistantLaunchToken.consume(token))
    }
}
