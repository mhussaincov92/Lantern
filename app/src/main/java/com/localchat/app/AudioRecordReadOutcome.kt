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
