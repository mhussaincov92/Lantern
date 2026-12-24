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
    }
}
