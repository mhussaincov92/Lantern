package com.localchat.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

internal val LANTERN_DISABLED_SHOW_CONTEXT_FLAGS: Int =
    VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT

/** Disables screen-derived context while retaining assistant-role eligibility. */
internal fun applyLanternVoiceInteractionPrivacyPolicy(service: VoiceInteractionService) {
    service.setDisabledShowContext(LANTERN_DISABLED_SHOW_CONTEXT_FLAGS)
}

class LocalVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        applyLanternVoiceInteractionPrivacyPolicy(this)
    }
}

class LocalVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: android.os.Bundle?): VoiceInteractionSession =
        LocalSession(this)
}

/**
 * A small, accessible assistant entry surface.
 *
 * The session does not scrape the foreground screen, capture screenshots, or
 * forward assist structure to a model. Opening the full chat is an explicit
 * action. The Activity then owns voice recognition and chat lifecycle.
 */
class LocalSession(
    context: Context,
    private val issueAssistantLaunchToken: () -> String = { AssistantLaunchToken.issue() }
) : VoiceInteractionSession(context) {
    private var statusText: TextView? = null
    private var chatLaunchInProgress = false

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreateContentView(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            if (Build.VERSION.SDK_INT >= 28) accessibilityPaneTitle = "Lantern assistant"
        }

        val heading = TextView(context).apply {
            text = "Lantern assistant"
            textSize = 22f
            isFocusable = true
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }
        root.addView(
            heading,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        statusText = TextView(context).apply {
            text = "Lantern is ready. Open the chat to speak or type a request."
            textSize = 16f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setPadding(0, dp(16), 0, dp(16))
        }
        root.addView(
            statusText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val openChat = Button(context).apply {
            text = "Open Lantern chat"
            contentDescription = "Open Lantern chat"
            minHeight = dp(56)
            setOnClickListener {
                // A second activation can arrive before the voice-interaction
                // window is fully hidden. Only one chat launch may be in flight.
                if (chatLaunchInProgress) return@setOnClickListener
                chatLaunchInProgress = true
                val token = issueAssistantLaunchToken()
                val launch = Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_ASSIST)
                    .putExtra(AssistantLaunchToken.EXTRA, token)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                runCatching {
                    startVoiceActivity(launch)
                    hide()
                }.onFailure { error ->
                    chatLaunchInProgress = false
                    AssistantLaunchToken.revoke(token)
                    val message = "Lantern could not open chat: ${error.message ?: "unknown error"}"
                    statusText?.text = message
                    statusText?.announceForAccessibility(message)
                }
            }
        }
        root.addView(
            openChat,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val dismiss = Button(context).apply {
            text = "Dismiss"
            contentDescription = "Dismiss Lantern assistant"
            minHeight = dp(56)
            setOnClickListener { hide() }
        }
        root.addView(
            dismiss,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        return root
    }

    override fun onShow(args: android.os.Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        // The framework may reuse this session for a later assistant invocation.
        chatLaunchInProgress = false
        val message =
            "Lantern is ready. It will not read the current screen unless you explicitly share content."
        statusText?.text = message
        // The pane title identifies this surface; one explicit announcement
        // communicates readiness without producing duplicate window/focus events.
        statusText?.announceForAccessibility(message)
    }
}
