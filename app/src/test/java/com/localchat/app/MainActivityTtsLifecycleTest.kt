package com.localchat.app

import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale
import android.speech.tts.UtteranceProgressListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityTtsLifecycleTest {
    private lateinit var controller: org.robolectric.android.controller.ActivityController<MainActivity>
    private lateinit var activity: MainActivity

    @Before
    fun setUp() {
        controller = Robolectric.buildActivity(MainActivity::class.java)
        activity = controller.create().get()
    }

    @After
    fun tearDown() {
        controller.destroy()
    }

    @Test
    fun switchingEngineDuringStreamingRestartsActiveChunkAndPreservesQueuedSentences() {
        val speakingStates = mutableListOf<Boolean>()
        var finishedCount = 0
        activity.onSpeakingState = { speakingStates += it }
        activity.onTtsFinished = { finishedCount++ }

        val oldEngine = initialiseCurrentEngine()
        activity.startStreamingSpeech()
        activity.enqueueStreamingSentence("First streamed sentence.")
        activity.enqueueStreamingSentence("Second streamed sentence.")

        val oldUtteranceId = activeUtteranceId()
        assertNotNull(oldUtteranceId)
        val oldProgressListener: UtteranceProgressListener =
            requireNotNull(shadowOf(oldEngine).getUtteranceProgressListener())

        activity.selectTtsEngine("org.example.replacement.tts")
        val replacementEngine = requireNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        assertTrue(shadowOf(oldEngine).isShutdown)

        // A late initialisation result from the previous engine must not mark
        // the replacement engine failed.
        shadowOf(oldEngine).getOnInitListener().onInit(TextToSpeech.ERROR)
        assertFalse(activity.ttsInitializationError)
        shadowOf(replacementEngine).getOnInitListener().onInit(TextToSpeech.SUCCESS)

        // A late callback from the old engine must not clear the replacement
        // engine's active utterance or the sentences still waiting in its queue.
        oldProgressListener.onStop(oldUtteranceId, true)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            listOf("First streamed sentence.", "Second streamed sentence."),
            shadowOf(replacementEngine).spokenTextList
        )
        assertTrue("Streaming remains open until generation explicitly finishes", speakingStates.lastOrNull() == true)
        assertEquals(0, finishedCount)

        activity.finishStreamingSpeech()

        assertFalse(speakingStates.last())
        assertEquals(1, finishedCount)
    }

    @Test
    fun lateStopFromAnExplicitlyStoppedUtteranceCannotAffectTheNextUtterance() {
        val speakingStates = mutableListOf<Boolean>()
        var finishedCount = 0
        activity.onSpeakingState = { speakingStates += it }
        activity.onTtsFinished = { finishedCount++ }
        val engine = initialiseCurrentEngine()
        val listener = requireNotNull(shadowOf(engine).getUtteranceProgressListener())

        activity.speak("The interrupted sentence.")
        val interruptedId = activeUtteranceId()
        assertNotNull(interruptedId)

        activity.stopSpeak()
        activity.speak("The replacement sentence.")
        val replacementId = activeUtteranceId()
        assertNotNull(replacementId)
        assertTrue(interruptedId != replacementId)

        listener.onStop(interruptedId, true)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            listOf("The interrupted sentence.", "The replacement sentence."),
            shadowOf(engine).spokenTextList
        )
        assertFalse(speakingStates.last())
        assertEquals(1, finishedCount)
    }

    @Test
    fun selectingAnInstalledVoiceAppliesItToTheCurrentEngine() {
        val voice = Voice(
            "lantern-test-en-gb",
            Locale.UK,
            Voice.QUALITY_NORMAL,
            Voice.LATENCY_NORMAL,
            false,
            emptySet()
        )
        ShadowTextToSpeech.addVoice(voice)
        val engine = initialiseCurrentEngine()

        activity.selectTtsVoice(voice.name)

        assertEquals(voice.name, shadowOf(engine).currentVoice?.name)
    }

    @Test
    fun utteranceErrorDoesNotCloseTheUpstreamStreamingSession() {
        val speakingStates = mutableListOf<Boolean>()
        var errorCount = 0
        var finishedCount = 0
        activity.onSpeakingState = { speakingStates += it }
        activity.onTtsError = { errorCount++ }
        activity.onTtsFinished = { finishedCount++ }
        val engine = initialiseCurrentEngine()
        val listener = requireNotNull(shadowOf(engine).getUtteranceProgressListener())

        activity.startStreamingSpeech()
        activity.enqueueStreamingSentence("This utterance will fail.")
        activity.enqueueStreamingSentence("This queued sentence is discarded after the error.")
        val failedId = activeUtteranceId()
        assertNotNull(failedId)

        listener.onError(failedId)
        assertEquals(1, errorCount)
        assertEquals(0, finishedCount)
        assertFalse(speakingStates.last())

        activity.enqueueStreamingSentence("A later sentence can still be spoken.")
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            listOf("This utterance will fail.", "A later sentence can still be spoken."),
            shadowOf(engine).spokenTextList
        )
        assertTrue(speakingStates.last())
        assertEquals(0, finishedCount)

        activity.finishStreamingSpeech()

        assertFalse(speakingStates.last())
        assertEquals(1, finishedCount)
    }

    @Test
    fun emptyStreamingSessionFinishesOnlyOnce() {
        var finishedCount = 0
        val speakingStates = mutableListOf<Boolean>()
        activity.onSpeakingState = { speakingStates += it }
        activity.onTtsFinished = { finishedCount++ }

        initialiseCurrentEngine()
        activity.startStreamingSpeech()
        activity.finishStreamingSpeech()
        activity.finishStreamingSpeech()

        assertEquals(1, finishedCount)
        assertFalse(speakingStates.last())
    }

    @Test
    fun failedInitialisationClearsPendingSpeakingStateAndReportsAnError() {
        val speakingStates = mutableListOf<Boolean>()
        var errorCount = 0
        activity.onSpeakingState = { speakingStates += it }
        activity.onTtsError = { errorCount++ }
        var finishedCount = 0
        activity.onTtsFinished = { finishedCount++ }

        val engine = requireNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        activity.speak("This waits for the speech engine.")

        assertTrue(speakingStates.last())

        shadowOf(engine).getOnInitListener().onInit(TextToSpeech.ERROR)

        assertFalse(speakingStates.last())
        assertEquals(1, errorCount)
        assertFalse(activity.isTtsReady)
        assertTrue(activity.ttsInitializationError)

        activity.startStreamingSpeech()
        activity.enqueueStreamingSentence("This sentence cannot be played without an engine.")
        activity.finishStreamingSpeech()

        assertFalse(speakingStates.last())
        assertEquals(1, finishedCount)
    }

    private fun initialiseCurrentEngine(): TextToSpeech {
        val engine = requireNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        shadowOf(engine).getOnInitListener().onInit(TextToSpeech.SUCCESS)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(activity.isTtsReady)
        return engine
    }

    private fun activeUtteranceId(): String? {
        val field = MainActivity::class.java.getDeclaredField("activeUtteranceId")
        field.isAccessible = true
        return field.get(activity) as? String
    }
}
