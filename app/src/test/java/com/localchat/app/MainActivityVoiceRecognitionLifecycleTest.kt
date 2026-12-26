package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Test

class MainActivityVoiceRecognitionLifecycleTest {
    @Test
    fun finalisedSegmentsAreJoinedWithoutRepeatingTheirBoundaryWords() {
        val transcript = VoiceTranscriptAccumulator()
        transcript.appendSegment("I want to")
        transcript.appendSegment("to go home now")

        assertEquals("I want to go home now", transcript.value)
    }

    @Test
    fun finalWholeSessionResultReplacesItsAccumulatedPrefix() {
        val transcript = VoiceTranscriptAccumulator()
        transcript.appendSegment("The quick brown fox")
        transcript.appendFinal("The quick brown fox jumps over the fence")

        assertEquals("The quick brown fox jumps over the fence", transcript.value)
    }

    @Test
    fun repeatedSegmentAndEmptyResultsDoNotDuplicateOrEraseText() {
        val transcript = VoiceTranscriptAccumulator()
        transcript.appendSegment("Keep this sentence")
        transcript.appendSegment("Keep this sentence")
        transcript.appendSegment("   ")
        transcript.appendFinal(null)

        assertEquals("Keep this sentence", transcript.value)
    }

    @Test
    fun finalResultWithAnOverlappingTailOnlyAddsTheNewWords() {
        val transcript = VoiceTranscriptAccumulator()
        transcript.appendSegment("I need a moment")
        transcript.appendFinal("a moment to think")

        assertEquals("I need a moment to think", transcript.value)
    }

    @Test
    fun latestPartialPhraseIsRetainedAfterPreviouslyFinalisedSegments() {
        val transcript = VoiceTranscriptAccumulator()
        transcript.appendSegment("I have checked the settings")
        transcript.appendFinal("and the microphone is working")

        assertEquals("I have checked the settings and the microphone is working", transcript.value)
    }

    @Test
    fun partialPhraseIsPreservedAcrossRecognitionTimeoutAndRestart() {
        val transcript = VoiceTranscriptAccumulator()
        transcript.appendSegment("The first part was finalised")

        // ERROR_NO_MATCH / ERROR_SPEECH_TIMEOUT may arrive after partial results.
        // The Activity commits that phrase before it starts another segment.
        transcript.appendFinal("and this phrase was still partial")
        transcript.appendSegment("partial but recognition has restarted")

        assertEquals(
            "The first part was finalised and this phrase was still partial but recognition has restarted",
            transcript.value
        )
    }

    @Test
    fun clearingARequestRemovesOnlyThatRequestsTranscript() {
        val transcript = VoiceTranscriptAccumulator()
        transcript.appendSegment("First request")
        transcript.clear()
        transcript.appendSegment("Second request")

        assertEquals("Second request", transcript.value)
    }

    @Test
    fun partialPreviewIncludesCommittedSegmentsAndCanBeRevisedWithoutCommitting() {
        val transcript = VoiceTranscriptAccumulator()
        transcript.appendSegment("I checked the settings")

        assertEquals(
            "I checked the settings and the microphone is ready",
            transcript.preview("and the microphone is ready")
        )
        assertEquals(
            "I checked the settings and the microphone is working",
            transcript.preview("and the microphone is working")
        )
        assertEquals(
            "I checked the settings",
            transcript.value
        )
    }

    @Test
    fun finalResultReplacesTheVisiblePartialHypothesisWithoutDuplicatingIt() {
        val transcript = VoiceTranscriptAccumulator()
        transcript.appendSegment("The first part")
        assertEquals(
            "The first part was nearly correct",
            transcript.preview("was nearly correct")
        )

        transcript.appendFinal("The first part was corrected")
        assertEquals("The first part was corrected", transcript.value)
    }

    @Test
    fun liveTranscriptPreviewPreservesOriginalSharedDraftAndReplacesEarlierPreview() {
        val originalDraft = "Text shared from Google Keep"

        assertEquals(
            "Text shared from Google Keep I am speaking now",
            VoiceTranscriptDraft.append(originalDraft, "I am speaking now")
        )
        assertEquals(
            "Text shared from Google Keep I am speaking clearly now",
            VoiceTranscriptDraft.append(originalDraft, "I am speaking clearly now")
        )
    }

    @Test
    fun emptyLiveTranscriptLeavesOriginalDraftUntouched() {
        assertEquals(
            "Text shared from Google Keep",
            VoiceTranscriptDraft.append("Text shared from Google Keep", "  ")
        )
    }

    @Test
    fun callbacksFromAnEarlierRequestAreRejectedAfterANewRequestStarts() {
        val sessions = VoiceRecognitionSessionGuard()
        val first = sessions.begin()
        assertEquals(true, sessions.isCurrent(first))

        val second = sessions.begin()

        assertEquals(false, sessions.isCurrent(first))
        assertEquals(true, sessions.isCurrent(second))
    }

    @Test
    fun releasingAnOldRequestCannotInvalidateTheCurrentRequest() {
        val sessions = VoiceRecognitionSessionGuard()
        val first = sessions.begin()
        val second = sessions.begin()

        assertEquals(false, sessions.release(first))
        assertEquals(true, sessions.isCurrent(second))
        assertEquals(true, sessions.release(second))
        assertEquals(false, sessions.isCurrent(second))
    }

    @Test
    fun callbacksAfterStopOrFinishAreRejectedEvenBeforeAnotherRequestStarts() {
        val sessions = VoiceRecognitionSessionGuard()
        val request = sessions.begin()

        assertEquals(true, sessions.release(request))
        assertEquals(false, sessions.isCurrent(request))
        assertEquals(false, sessions.release(request))
    }

    @Test
    fun destroyingTheActivityInvalidatesAnyQueuedRecognitionCallback() {
        val sessions = VoiceRecognitionSessionGuard()
        val request = sessions.begin()

        sessions.invalidate()

        assertEquals(false, sessions.isCurrent(request))
    }


    @Test
    fun permissionGrantAfterStopFinishesWithoutStartingRecognition() {
        assertEquals(
            VoicePermissionLaunchDecision.STOPPED,
            VoicePermissionLaunchPolicy.decide(
                sessionIsCurrent = true,
                requestIsPending = true,
                recognitionIsActive = true,
                stopRequested = true
            )
        )
    }

    @Test
    fun permissionGrantForActiveCurrentRequestMayStartRecognition() {
        assertEquals(
            VoicePermissionLaunchDecision.START,
            VoicePermissionLaunchPolicy.decide(
                sessionIsCurrent = true,
                requestIsPending = true,
                recognitionIsActive = true,
                stopRequested = false
            )
        )
    }

    @Test
    fun staleOrInactivePermissionRequestCannotStartRecognition() {
        assertEquals(
            VoicePermissionLaunchDecision.STALE,
            VoicePermissionLaunchPolicy.decide(
                sessionIsCurrent = false,
                requestIsPending = true,
                recognitionIsActive = true,
                stopRequested = false
            )
        )
        assertEquals(
            VoicePermissionLaunchDecision.STALE,
            VoicePermissionLaunchPolicy.decide(
                sessionIsCurrent = true,
                requestIsPending = false,
                recognitionIsActive = true,
                stopRequested = false
            )
        )
        assertEquals(
            VoicePermissionLaunchDecision.STALE,
            VoicePermissionLaunchPolicy.decide(
                sessionIsCurrent = true,
                requestIsPending = true,
                recognitionIsActive = false,
                stopRequested = false
            )
        )
    }

}
