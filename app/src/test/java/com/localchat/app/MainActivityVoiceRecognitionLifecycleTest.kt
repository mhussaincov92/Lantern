package com.localchat.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.os.Looper
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class MainActivityVoiceRecognitionLifecycleTest {
    private lateinit var controller: ActivityController<MainActivity>
    private lateinit var activity: MainActivity
    private var destroyed = false

    @Before
    fun setUp() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        activity = controller.get()
        shadowOf(activity).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    @After
    fun tearDown() {
        if (!destroyed) controller.destroy()
    }

    @Test
    fun microphonePermissionGrantResumesThePendingVoiceRequest() {
        shadowOf(activity).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val transcripts = mutableListOf<String>()
        activity.requestVoice { transcripts += it }

        val permissionRequest = requireNotNull(shadowOf(activity).lastRequestedPermission)
        assertEquals(
            listOf(Manifest.permission.RECORD_AUDIO),
            permissionRequest.requestedPermissions.toList()
        )
        val permissionPrompt = requireNotNull(shadowOf(activity).nextStartedActivityForResult)
        assertTrue(permissionPrompt.intent.action != RecognizerIntent.ACTION_RECOGNIZE_SPEECH)

        activity.onRequestPermissionsResult(
            permissionRequest.requestCode,
            arrayOf(Manifest.permission.RECORD_AUDIO),
            intArrayOf(PackageManager.PERMISSION_GRANTED)
        )

        val launch = launchRecognizer()
        shadowOf(activity).receiveResult(
            launch.intent,
            Activity.RESULT_OK,
            Intent().putStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS,
                arrayListOf("permission granted transcript")
            )
        )

        assertEquals(listOf("permission granted transcript"), transcripts)
    }

    @Test
    fun microphonePermissionDenialClearsPendingVoiceRequestAndAllowsRetry() {
        shadowOf(activity).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val transcripts = mutableListOf<String>()
        var permissionIssueCount = 0
        activity.onPermissionIssue = { permissionIssueCount++ }
        activity.requestVoice { transcripts += it }

        val permissionRequest = requireNotNull(shadowOf(activity).lastRequestedPermission)
        val permissionPrompt = requireNotNull(shadowOf(activity).nextStartedActivityForResult)
        assertTrue(permissionPrompt.intent.action != RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        activity.onRequestPermissionsResult(
            permissionRequest.requestCode,
            arrayOf(Manifest.permission.RECORD_AUDIO),
            intArrayOf(PackageManager.PERMISSION_DENIED)
        )

        assertEquals(1, permissionIssueCount)
        assertNull(shadowOf(activity).nextStartedActivityForResult)
        assertFalse(isVoiceRecognitionActive())

        shadowOf(activity).grantPermissions(Manifest.permission.RECORD_AUDIO)
        activity.requestVoice { transcripts += it }
        val retry = launchRecognizer()
        shadowOf(activity).receiveResult(
            retry.intent,
            Activity.RESULT_OK,
            Intent().putStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS,
                arrayListOf("retry after permission denial")
            )
        )

        assertEquals(listOf("retry after permission denial"), transcripts)
        assertFalse(isVoiceRecognitionActive())
    }

    @Test
    fun launchesFreeFormRecognitionAndDeliversFirstUsableTranscriptOnce() {
        val transcripts = mutableListOf<String>()
        activity.requestVoice { transcripts += it }

        val launch = launchRecognizer()
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, launch.intent.action)
        assertEquals(
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            launch.intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL)
        )

        val result = Intent().putStringArrayListExtra(
            RecognizerIntent.EXTRA_RESULTS,
            arrayListOf("   ", "  turn on the lights  ", "another alternative")
        )
        shadowOf(activity).receiveResult(launch.intent, Activity.RESULT_OK, result)

        assertEquals(listOf("turn on the lights"), transcripts)
        assertFalse(isVoiceRecognitionActive())
    }

    @Test
    fun cancelledRecognitionClearsThePendingRequestAndAllowsASecondRequest() {
        var callbackCount = 0
        activity.requestVoice { callbackCount++ }
        val firstLaunch = launchRecognizer()

        shadowOf(activity).receiveResult(
            firstLaunch.intent,
            Activity.RESULT_CANCELED,
            null
        )

        assertEquals(0, callbackCount)
        assertFalse(isVoiceRecognitionActive())

        activity.requestVoice { callbackCount++ }
        val secondLaunch = launchRecognizer()
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, secondLaunch.intent.action)

        shadowOf(activity).receiveResult(
            secondLaunch.intent,
            Activity.RESULT_OK,
            Intent().putStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS,
                arrayListOf("second request transcript")
            )
        )

        assertEquals(1, callbackCount)
        assertFalse(isVoiceRecognitionActive())
    }

    @Test
    fun emptyRecognitionResultDoesNotInvokeCallbackAndAllowsRetry() {
        var callbackCount = 0
        activity.requestVoice { callbackCount++ }
        val firstLaunch = launchRecognizer()

        shadowOf(activity).receiveResult(
            firstLaunch.intent,
            Activity.RESULT_OK,
            Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf("", "  "))
        )

        assertEquals(0, callbackCount)
        assertFalse(isVoiceRecognitionActive())

        activity.requestVoice { callbackCount++ }
        val retry = launchRecognizer()
        shadowOf(activity).receiveResult(
            retry.intent,
            Activity.RESULT_OK,
            Intent().putStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS,
                arrayListOf("usable retry")
            )
        )

        assertEquals(1, callbackCount)
        assertFalse(isVoiceRecognitionActive())
    }

    @Test
    fun secondRequestWhileMicrophonePermissionIsPendingDoesNotReplaceFirstCallback() {
        shadowOf(activity).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val transcripts = mutableListOf<String>()
        activity.requestVoice { transcripts += "first:$it" }

        val permissionRequest = requireNotNull(shadowOf(activity).lastRequestedPermission)
        val permissionPrompt = requireNotNull(shadowOf(activity).nextStartedActivityForResult)
        assertTrue(permissionPrompt.intent.action != RecognizerIntent.ACTION_RECOGNIZE_SPEECH)

        activity.requestVoice { transcripts += "second:$it" }
        assertNull(shadowOf(activity).nextStartedActivityForResult)

        activity.onRequestPermissionsResult(
            permissionRequest.requestCode,
            arrayOf(Manifest.permission.RECORD_AUDIO),
            intArrayOf(PackageManager.PERMISSION_GRANTED)
        )

        val recognizer = launchRecognizer()
        shadowOf(activity).receiveResult(
            recognizer.intent,
            Activity.RESULT_OK,
            Intent().putStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS,
                arrayListOf("permission pending transcript")
            )
        )

        assertEquals(listOf("first:permission pending transcript"), transcripts)
    }

    @Test
    fun secondRequestDuringDelayedLaunchDoesNotReplaceFirstPendingCallback() {
        val transcripts = mutableListOf<String>()
        activity.requestVoice { transcripts += "first:$it" }
        activity.requestVoice { transcripts += "second:$it" }

        val launch = launchRecognizer()
        shadowOf(activity).receiveResult(
            launch.intent,
            Activity.RESULT_OK,
            Intent().putStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS,
                arrayListOf("single recognition result")
            )
        )

        assertEquals(listOf("first:single recognition result"), transcripts)
        assertFalse(isVoiceRecognitionActive())
    }

    @Test
    fun secondRequestWhileRecognizerIsOpenDoesNotReplaceFirstCallback() {
        val received = mutableListOf<String>()
        activity.requestVoice { received += "first:$it" }
        val firstLaunch = launchRecognizer()

        activity.requestVoice { received += "second:$it" }

        shadowOf(activity).receiveResult(
            firstLaunch.intent,
            Activity.RESULT_OK,
            Intent().putStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS,
                arrayListOf("original request")
            )
        )

        assertEquals(listOf("first:original request"), received)
        assertFalse(isVoiceRecognitionActive())
        assertNull(shadowOf(activity).nextStartedActivityForResult)
    }

    @Test
    fun destroyingActivityBeforeDelayedLaunchPreventsRecognizerFromOpening() {
        activity.requestVoice { }
        assertNull(shadowOf(activity).nextStartedActivityForResult)

        controller.destroy()
        destroyed = true
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)

        assertNull(shadowOf(activity).nextStartedActivityForResult)
        assertFalse(isVoiceRecognitionActive())
    }

    private fun launchRecognizer(): org.robolectric.shadows.ShadowActivity.IntentForResult {
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
        return requireNotNull(shadowOf(activity).nextStartedActivityForResult) {
            "The recognizer Activity should have been launched after the delay"
        }
    }

    private fun isVoiceRecognitionActive(): Boolean {
        val field = MainActivity::class.java.getDeclaredField("voiceRecognitionActive")
        field.isAccessible = true
        return field.getBoolean(activity)
    }
}
