package com.localchat.app

import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalVoiceInteractionPrivacyPolicyTest {
    @Test
    fun disablesBothAssistStructureAndScreenshotContext() {
        val service = RecordingVoiceInteractionService()

        applyLanternVoiceInteractionPrivacyPolicy(service)

        assertEquals(
            VoiceInteractionSession.SHOW_WITH_ASSIST or
                VoiceInteractionSession.SHOW_WITH_SCREENSHOT,
            service.disabledShowContextFlags
        )
        assertEquals(
            LANTERN_DISABLED_SHOW_CONTEXT_FLAGS,
            service.disabledShowContextFlags
        )
    }

    private class RecordingVoiceInteractionService : VoiceInteractionService() {
        var disabledShowContextFlags: Int = 0
            private set

        override fun setDisabledShowContext(flags: Int) {
            disabledShowContextFlags = flags
        }
    }
}
