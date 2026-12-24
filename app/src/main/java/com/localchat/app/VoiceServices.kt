package com.localchat.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class LocalVoiceInteractionService : VoiceInteractionService()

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
class LocalSession(context: Context) : VoiceInteractionSession(context) {
    private var rootView: LinearLayout? = null
    private var headingView: TextView? = null
    private var statusText: TextView? = null

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreateContentView(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            if (Build.VERSION.SDK_INT >= 28) accessibilityPaneTitle = "Lantern assistant"
        }
        rootView = root

        val heading = TextView(context).apply {
            text = "Lantern assistant"
            textSize = 22f
            isFocusable = true
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }
        headingView = heading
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
                val launch = Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_ASSIST)
                    .putExtra(AssistantLaunchToken.EXTRA, AssistantLaunchToken.issue())
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                runCatching {
                    startVoiceActivity(launch)
                    hide()
                }.onFailure { error ->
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
        val message =
            "Lantern is ready. It will not read the current screen unless you explicitly share content."
        statusText?.text = message
        if (Build.VERSION.SDK_INT >= 28) rootView?.accessibilityPaneTitle = "Lantern assistant"
        headingView?.requestFocus()
        // Make the opening state available to TalkBack and other accessibility
        // services even when the assistant overlay takes focus from the app.
        rootView?.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        statusText?.announceForAccessibility(message)
    }
}
