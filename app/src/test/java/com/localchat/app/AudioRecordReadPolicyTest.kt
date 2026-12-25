package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AudioRecordReadPolicyTest {
    @Test
    fun positiveReadResultIsRecordedAsData() {
        assertEquals(
            AudioRecordReadOutcome.Data(4096),
            classifyAudioRecordReadResult(4096)
        )
    }

    @Test
    fun zeroReadResultIsNotTreatedAsAnError() {
        assertSame(
            AudioRecordReadOutcome.NoData,
            classifyAudioRecordReadResult(0)
        )
    }

    @Test
    fun negativePlatformReadErrorsArePreservedForLoopTermination() {
        listOf(-1, -2, -3, -6).forEach { errorCode ->
            assertEquals(
                AudioRecordReadOutcome.Error(errorCode),
                classifyAudioRecordReadResult(errorCode)
            )
        }
    }    @Test
    fun minimumBufferSizeRejectsPlatformErrorCodes() {
        listOf(-1, -2, -3, -6, 0).forEach { platformResult ->
            assertEquals(null, audioRecordBufferSizeOrNull(platformResult))
        }
    }

    @Test
    fun minimumBufferSizeAppliesTheSafetyFloorOnlyToPositiveResults() {
        assertEquals(3200, audioRecordBufferSizeOrNull(1024))
        assertEquals(8192, audioRecordBufferSizeOrNull(8192))
    }

    @Test
    fun delayedCaptureStartsOnlyWhileCoroutineAndUserRequestRemainActive() {
        assertEquals(true, shouldStartAudioCapture(coroutineActive = true, recordingRequested = true))
        assertEquals(false, shouldStartAudioCapture(coroutineActive = false, recordingRequested = true))
        assertEquals(false, shouldStartAudioCapture(coroutineActive = true, recordingRequested = false))
        assertEquals(false, shouldStartAudioCapture(coroutineActive = false, recordingRequested = false))
    }
}

