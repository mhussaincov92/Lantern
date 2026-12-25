package com.localchat.app

import android.Manifest
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityAudioRecordingLifecycleTest {
    private lateinit var controller: ActivityController<MainActivity>
    private lateinit var activity: MainActivity

    @Before
    fun setUp() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        activity = controller.get()
        shadowOf(activity).denyPermissions(Manifest.permission.RECORD_AUDIO)
    }

    @After
    fun tearDown() {
        runCatching { activity.stopWavRecording() }
        runCatching { controller.destroy() }
    }

    @Test
    fun audioRecordingPermissionRequestCannotReplacePendingVoiceRequest() {
        activity.requestVoice { }
        assertTrue(hasPendingVoice())

        activity.requestAudioRecording()

        assertTrue(
            "A recording request must not steal a microphone permission request owned by voice input",
            hasPendingVoice()
        )
        assertFalse(
            "No audio-recording permission operation should be queued behind the voice request",
            isPendingAudioRecord()
        )
    }

    @Test
    fun voiceRequestCannotReplacePendingAudioRecordingPermissionRequest() {
        activity.requestAudioRecording()
        assertTrue(isPendingAudioRecord())

        activity.requestVoice { }

        assertTrue(
            "A voice request must not steal a microphone permission request owned by audio recording",
            isPendingAudioRecord()
        )
        assertFalse(
            "No voice callback should be left waiting behind an audio-recording permission request",
            hasPendingVoice()
        )
    }

    private fun isPendingAudioRecord(): Boolean {
        val field = MainActivity::class.java.getDeclaredField("pendingAudioRecord")
        field.isAccessible = true
        return field.getBoolean(activity)
    }

    private fun hasPendingVoice(): Boolean {
        val field = MainActivity::class.java.getDeclaredField("pendingVoice")
        field.isAccessible = true
        return field.get(activity) != null
    }
}
