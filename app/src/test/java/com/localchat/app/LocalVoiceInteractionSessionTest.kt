package com.localchat.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowVoiceInteractionSession

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalVoiceInteractionSessionTest {
    private lateinit var session: LocalSession
    private lateinit var shadow: ShadowVoiceInteractionSession
    private var tokenIssueCount = 0
    private val issuedTokens = mutableListOf<String>()
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        AssistantLaunchToken.clearForTest()
        tokenIssueCount = 0
        issuedTokens.clear()
        session = LocalSession(context) {
            tokenIssueCount++
            AssistantLaunchToken.issue().also(issuedTokens::add)
        }
        shadow = Shadow.extract(session)
        shadow.create()
        session.show(Bundle(), 0)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After
    fun tearDown() {
        runCatching { session.hide() }
        AssistantLaunchToken.clearForTest()
    }

    @Test
    fun createsAccessiblePaneWithHeadingStatusAndNamedActions() {
        assertTrue(shadow.isWindowShowing)
        assertEquals("Showing the pane must not issue a trusted launch token", 0, tokenIssueCount)

        val decor = requireNotNull(requireNotNull(session.window).window).decorView
        val pane = descendants(decor)
            .filterIsInstance<android.widget.LinearLayout>()
            .firstOrNull { Build.VERSION.SDK_INT < 28 || it.accessibilityPaneTitle == "Lantern assistant" }
        assertNotNull(pane)
        val root = requireNotNull(pane)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, root.importantForAccessibility)
        if (Build.VERSION.SDK_INT >= 28) {
            assertEquals("Lantern assistant", root.accessibilityPaneTitle)
        }

        val textViews = descendants(root).filterIsInstance<TextView>()
        val heading = textViews.firstOrNull { it.text.toString() == "Lantern assistant" }
        assertNotNull(heading)
        assertTrue(requireNotNull(heading).isFocusable)
        if (Build.VERSION.SDK_INT >= 28) {
            assertTrue(requireNotNull(heading).isAccessibilityHeading)
        }

        val status = textViews.firstOrNull {
            it.text.toString().contains("It will not read the current screen")
        }
        assertNotNull(status)

        val buttons = descendants(root).filterIsInstance<Button>()
        assertEquals(
            listOf("Open Lantern chat", "Dismiss Lantern assistant"),
            buttons.map { it.contentDescription.toString() }
        )
        assertTrue(buttons.all { it.minHeight >= dp(56) })
    }

    @Test
    fun openChatStartsExplicitTrustedAssistActivityAndHidesSession() {
        val button = findButton("Open Lantern chat")
        button.performClick()

        val launch = requireNotNull(shadow.lastVoiceActivityIntent)
        assertEquals(Intent.ACTION_ASSIST, launch.action)
        assertEquals(MainActivity::class.java.name, launch.component?.className)
        assertTrue(launch.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        assertTrue(launch.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)

        val token = launch.getStringExtra(AssistantLaunchToken.EXTRA)
        assertNotNull(token)
        assertTrue(AssistantLaunchToken.consume(token))
        assertFalse(AssistantLaunchToken.consume(token))
        assertEquals(1, tokenIssueCount)
        assertEquals(token, issuedTokens.single())

        assertFalse(shadow.isWindowShowing)
    }

    @Test
    fun repeatedOpenChatActivationStartsOnlyOneVoiceActivity() {
        val button = findButton("Open Lantern chat")

        button.performClick()
        button.performClick()

        assertEquals(1, shadow.voiceActivityIntents.size)
        assertEquals("Repeated activation must not mint another token", 1, tokenIssueCount)
        assertFalse(shadow.isWindowShowing)
    }

    @Test
    fun showingTheSessionAgainAllowsOneNewChatLaunch() {
        findButton("Open Lantern chat").performClick()
        assertEquals(1, shadow.voiceActivityIntents.size)
        assertEquals(1, tokenIssueCount)
        assertFalse(shadow.isWindowShowing)

        session.show(Bundle(), 0)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shadow.isWindowShowing)

        findButton("Open Lantern chat").performClick()

        assertEquals(2, shadow.voiceActivityIntents.size)
        assertEquals(2, tokenIssueCount)
        assertFalse(shadow.isWindowShowing)
    }

    @Test
    fun dismissHidesSessionWithoutLaunchingChatOrIssuingToken() {
        findButton("Dismiss Lantern assistant").performClick()

        assertTrue(shadow.voiceActivityIntents.isEmpty())
        assertEquals("Dismiss must never call the trusted token issuer", 0, tokenIssueCount)
        assertTrue(issuedTokens.isEmpty())
        assertFalse(shadow.isWindowShowing)
    }

    @Test
    fun systemCloseDismissesSessionWithoutLaunchingChatOrIssuingToken() {
        // Android calls this callback when system UI is closed (for example, HOME).
        // The framework's default implementation hides the voice session.
        session.onCloseSystemDialogs()

        assertFalse(shadow.isWindowShowing)
        assertTrue(shadow.voiceActivityIntents.isEmpty())
        assertEquals("System dismissal must not call the trusted token issuer", 0, tokenIssueCount)
        assertTrue(issuedTokens.isEmpty())
    }

    @Test
    fun backDismissalHidesSessionWithoutLaunchingChatOrIssuingToken() {
        session.onBackPressed()

        assertFalse(shadow.isWindowShowing)
        assertTrue(shadow.voiceActivityIntents.isEmpty())
        assertEquals("Back dismissal must not call the trusted token issuer", 0, tokenIssueCount)
        assertTrue(issuedTokens.isEmpty())
    }

    @Test
    fun lockscreenDismissalHidesSessionWithoutLaunchingChatOrIssuingToken() {
        session.onLockscreenShown()

        assertFalse(shadow.isWindowShowing)
        assertTrue(shadow.voiceActivityIntents.isEmpty())
        assertEquals("Lockscreen dismissal must not call the trusted token issuer", 0, tokenIssueCount)
        assertTrue(issuedTokens.isEmpty())
    }

    @Test
    fun failedChatLaunchLeavesAnAccessibleErrorMessageAndSessionOpen() {
        shadow.setStartVoiceActivityException(SecurityException("launch blocked"))

        findButton("Open Lantern chat").performClick()

        val status = descendants(requireNotNull(session.window!!.window).decorView)
            .filterIsInstance<TextView>()
            .firstOrNull { it.text.toString().startsWith("Lantern could not open chat:") }
        assertNotNull(status)
        assertTrue(requireNotNull(status).text.toString().contains("launch blocked"))
        assertTrue(shadow.isWindowShowing)
        assertTrue(shadow.voiceActivityIntents.isEmpty())
        assertEquals(1, tokenIssueCount)
        assertFalse("A failed launch must revoke its token", AssistantLaunchToken.consume(issuedTokens.single()))
    }

    private fun findButton(label: String): Button =
        descendants(requireNotNull(session.window!!.window).decorView)
            .filterIsInstance<Button>()
            .first { it.contentDescription == label }

    private fun descendants(root: View): List<View> = buildList {
        add(root)
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                addAll(descendants(root.getChildAt(index)))
            }
        }
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()
}
