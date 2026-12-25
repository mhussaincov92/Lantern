package com.localchat.app

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Supplies live PCM audio to RecognitionService on Android 13+. The VOICE_RECOGNITION
 * source plus optional hardware AEC/noise suppression helps reject loudspeaker
 * feedback (including screen-reader speech); availability and effectiveness are
 * device-dependent. No audio is written to disk.
 */
internal class VoiceAudioSource private constructor(
    val recognitionReadDescriptor: ParcelFileDescriptor,
    private val writeDescriptor: ParcelFileDescriptor,
    private val recorder: AudioRecord,
    private val effects: List<AudioEffect>
) {
    private val stopped = AtomicBoolean(false)
    private val released = AtomicBoolean(false)
    @Volatile private var output: ParcelFileDescriptor.AutoCloseOutputStream? = null

    /**
     * Release the descriptor passed to RecognizerIntent.EXTRA_AUDIO_SOURCE.
     *
     * Call this only after the recognition session has ended or was cancelled.
     * SpeechRecognizer may queue startListening before it dispatches the Intent
     * to the recognition service, so returning from startListening is not a
     * safe signal that the service has received this descriptor.
     */
    fun closeRecognitionDescriptor() {
        runCatching { recognitionReadDescriptor.close() }
    }

    fun pump(scope: CoroutineScope, onError: (Throwable) -> Unit): Job =
        scope.launch(Dispatchers.IO) {
            try {
                val audioOutput = ParcelFileDescriptor.AutoCloseOutputStream(writeDescriptor)
                output = audioOutput
                recorder.startRecording()
                val buffer = ByteArray(BUFFER_BYTES)
                while (currentCoroutineContext().isActive && !stopped.get()) {
                    val count = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    when {
                        count > 0 -> audioOutput.write(buffer, 0, count)
                        count == 0 -> delay(5)
                        else -> throw IOException("AudioRecord stopped with error $count")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (!stopped.get()) onError(error)
            } finally {
                stopCapture()
            }
        }

    /** Closing the pipe is the end-of-audio signal for segmented recognition. */
    fun stopCapture() {
        stopped.set(true)
        runCatching { output?.close() }
        runCatching { writeDescriptor.close() }
        if (released.compareAndSet(false, true)) {
            runCatching {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            }
            runCatching { recorder.release() }
            effects.forEach { effect -> runCatching { effect.release() } }
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHANNEL_COUNT = 1
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val BUFFER_BYTES = 3_200

        fun create(context: Context): VoiceAudioSource {
            val minimum = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                ENCODING
            )
            require(minimum > 0) { "The device cannot provide the requested speech audio format." }

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                ENCODING,
                maxOf(minimum * 2, BUFFER_BYTES)
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                error("The microphone could not be initialised for voice recognition.")
            }

            val descriptors = try {
                ParcelFileDescriptor.createPipe()
            } catch (error: Throwable) {
                recorder.release()
                throw error
            }

            val effects = mutableListOf<AudioEffect>()
            var aecEnabled = false
            var noiseSuppressionEnabled = false
            if (AcousticEchoCanceler.isAvailable()) {
                runCatching { AcousticEchoCanceler.create(recorder.audioSessionId) }
                    .getOrNull()?.let { effect ->
                        aecEnabled = runCatching { effect.enabled = true; effect.enabled }.getOrDefault(false)
                        effects += effect
                    }
            }
            if (NoiseSuppressor.isAvailable()) {
                runCatching { NoiseSuppressor.create(recorder.audioSessionId) }
                    .getOrNull()?.let { effect ->
                        noiseSuppressionEnabled = runCatching { effect.enabled = true; effect.enabled }.getOrDefault(false)
                        effects += effect
                    }
            }
            Log.i(
                "LanternVoice",
                "custom audio source prepared aec=$aecEnabled noiseSuppression=$noiseSuppressionEnabled"
            )

            return VoiceAudioSource(
                recognitionReadDescriptor = descriptors[0],
                writeDescriptor = descriptors[1],
                recorder = recorder,
                effects = effects
            )
        }
    }
}
