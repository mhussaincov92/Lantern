package com.localchat.app

/** Classifies AudioRecord.read() results so negative platform errors terminate the read loop. */
internal sealed class AudioRecordReadOutcome {
    data class Data(val bytesRead: Int) : AudioRecordReadOutcome()
    object NoData : AudioRecordReadOutcome()
    data class Error(val code: Int) : AudioRecordReadOutcome()
}

internal fun classifyAudioRecordReadResult(readResult: Int): AudioRecordReadOutcome =
    when {
        readResult > 0 -> AudioRecordReadOutcome.Data(readResult)
        readResult == 0 -> AudioRecordReadOutcome.NoData
        else -> AudioRecordReadOutcome.Error(readResult)
    }

/**
 * AudioRecord.getMinBufferSize() returns a positive byte count on success and
 * a negative platform error code when the requested recording format is unavailable.
 * Never turn an error code into a plausible-looking buffer size.
 */
internal fun audioRecordBufferSizeOrNull(
    platformResult: Int,
    minimumBufferBytes: Int = 3200
): Int? =
    platformResult.takeIf { it > 0 }?.coerceAtLeast(minimumBufferBytes)

/** Prevents the microphone from being activated after the coroutine or user request was cancelled. */
internal fun shouldStartAudioCapture(coroutineActive: Boolean, recordingRequested: Boolean): Boolean =
    coroutineActive && recordingRequested
