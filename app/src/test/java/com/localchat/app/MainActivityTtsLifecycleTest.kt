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
        // Deliver every callback type from the obsolete engine after the replacement
        // has initialised. None may replace the new listener or mutate the new queue.
        oldProgressListener.onStart(oldUtteranceId)
        oldProgressListener.onDone(oldUtteranceId)
        oldProgressListener.onError(oldUtteranceId)
        oldProgressListener.onStop(oldUtteranceId, true)
        shadowOf(oldEngine).getOnInitListener().onInit(TextToSpeech.SUCCESS)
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
    fun rapidEngineSwitchesBeforeInitialisationKeepTheQueueForTheNewestEngine() {
        val speakingStates = mutableListOf<Boolean>()
        var finishedCount = 0
        activity.onSpeakingState = { speakingStates += it }
        activity.onTtsFinished = { finishedCount++ }

        val originalEngine = initialiseCurrentEngine()
        activity.startStreamingSpeech()
        activity.enqueueStreamingSentence("First sentence survives both switches.")
        activity.enqueueStreamingSentence("Second sentence survives both switches.")
        val originalUtteranceId = activeUtteranceId()
        assertNotNull(originalUtteranceId)
        val originalListener = requireNotNull(shadowOf(originalEngine).getUtteranceProgressListener())

        activity.selectTtsEngine("org.example.intermediate.tts")
        val intermediateEngine = requireNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        activity.selectTtsEngine("org.example.final.tts")
        val finalEngine = requireNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())

        assertTrue(shadowOf(originalEngine).isShutdown)
        assertTrue(shadowOf(intermediateEngine).isShutdown)

        // Neither obsolete engine is allowed to initialise over the newest one.
        shadowOf(intermediateEngine).getOnInitListener().onInit(TextToSpeech.SUCCESS)
        shadowOf(originalEngine).getOnInitListener().onInit(TextToSpeech.ERROR)
        shadowOf(finalEngine).getOnInitListener().onInit(TextToSpeech.SUCCESS)
        originalListener.onDone(originalUtteranceId)

        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            listOf(
                "First sentence survives both switches.",
                "Second sentence survives both switches."
            ),
            shadowOf(finalEngine).spokenTextList
        )
        assertTrue(speakingStates.last())
        assertEquals(0, finishedCount)

        activity.finishStreamingSpeech()
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(speakingStates.last())
        assertEquals(1, finishedCount)
    }

    @Test
    fun standaloneSpeechResumesAndFinishesAfterAnEngineSwitch() {
        val speakingStates = mutableListOf<Boolean>()
        var finishedCount = 0
        activity.onSpeakingState = { speakingStates += it }
        activity.onTtsFinished = { finishedCount++ }

        val originalEngine = initialiseCurrentEngine()
        activity.speak("A normal non-streamed reply must survive engine replacement.")
        val oldUtteranceId = activeUtteranceId()
        assertNotNull(oldUtteranceId)

        activity.selectTtsEngine("org.example.standalone-replacement.tts")
        val replacementEngine = requireNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        shadowOf(replacementEngine).getOnInitListener().onInit(TextToSpeech.SUCCESS)

        requireNotNull(shadowOf(originalEngine).getUtteranceProgressListener())
            .onDone(oldUtteranceId)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            listOf("A normal non-streamed reply must survive engine replacement."),
            shadowOf(replacementEngine).spokenTextList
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
    fun utteranceErrorKeepsStreamingSessionOpenButRequiresEngineRestart() {
        val speakingStates = mutableListOf<Boolean>()
        var errorCount = 0
        var finishedCount = 0
        activity.onSpeakingState = { speakingStates += it }
        activity.onTtsError = { errorCount++ }
        activity.onTtsFinished = { finishedCount++ }
        val failedEngine = initialiseCurrentEngine()
        val failedListener = requireNotNull(shadowOf(failedEngine).getUtteranceProgressListener())

        activity.startStreamingSpeech()
        activity.enqueueStreamingSentence("This utterance will fail.")
        activity.enqueueStreamingSentence("This queued sentence is discarded after the error.")
        val failedId = activeUtteranceId()
        assertNotNull(failedId)

        failedListener.onError(failedId)
        assertEquals(1, errorCount)
        assertEquals(0, finishedCount)
        assertFalse(speakingStates.last())
        assertFalse(activity.isTtsReady)
        assertTrue(activity.ttsInitializationError)
        assertTrue(isStreamingSessionOpen())

        // A surfaced engine failure is fail-closed: queued and later sentences
        // must not silently fall back to Android's system-default voice.
        activity.enqueueStreamingSentence("This later sentence waits for an engine restart.")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("This utterance will fail."), shadowOf(failedEngine).spokenTextList)
        assertFalse(speakingStates.last())
        assertEquals(0, finishedCount)
        assertTrue(isStreamingSessionOpen())

        // The upstream generation session remains open, so speech can resume
        // after the user explicitly restarts the selected engine.
        activity.restartSelectedTtsEngine()
        val recoveredEngine = requireNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        shadowOf(recoveredEngine).getOnInitListener().onInit(TextToSpeech.SUCCESS)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(activity.isTtsReady)

        activity.enqueueStreamingSentence("Speech resumes after the selected engine is restarted.")
        val recoveredId = activeUtteranceId()
        assertNotNull(recoveredId)
        assertEquals(
            listOf("Speech resumes after the selected engine is restarted."),
            shadowOf(recoveredEngine).spokenTextList
        )
        val recoveredListener = requireNotNull(shadowOf(recoveredEngine).getUtteranceProgressListener())

        activity.finishStreamingSpeech()
        recoveredListener.onDone(recoveredId)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(isStreamingSessionOpen())
        assertFalse(speakingStates.last())
        assertEquals(1, errorCount)
        assertEquals(1, finishedCount)
    }

    @Test
    fun selectingAWorkingEngineAfterInitialisationFailureRestoresSpeech() {
        val speakingStates = mutableListOf<Boolean>()
        var errorCount = 0
        var finishedCount = 0
        activity.onSpeakingState = { speakingStates += it }
        activity.onTtsError = { errorCount++ }
        activity.onTtsFinished = { finishedCount++ }

        val failedEngine = requireNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        activity.speak("This request is queued while the first engine initialises.")
        shadowOf(failedEngine).getOnInitListener().onInit(TextToSpeech.ERROR)

        assertTrue(activity.ttsInitializationError)
        assertFalse(activity.isTtsReady)
        assertEquals(1, errorCount)

        activity.selectTtsEngine("org.example.recovered.tts")
        val recoveredEngine = requireNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        assertTrue(shadowOf(failedEngine).isShutdown)
        assertFalse(activity.ttsInitializationError)

        activity.speak("Speech queued for the recovered engine.")
        shadowOf(recoveredEngine).getOnInitListener().onInit(TextToSpeech.SUCCESS)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(activity.isTtsReady)
        assertEquals(
            listOf("Speech queued for the recovered engine."),
            shadowOf(recoveredEngine).spokenTextList
        )
        assertEquals(1, errorCount)
        assertEquals(1, finishedCount)
        assertFalse(speakingStates.last())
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

    private fun isStreamingSessionOpen(): Boolean {
        val field = MainActivity::class.java.getDeclaredField("streamSessionOpen")
        field.isAccessible = true
        return field.getBoolean(activity)
    }
}
