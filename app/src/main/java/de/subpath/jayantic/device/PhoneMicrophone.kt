package de.subpath.jayantic.device

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import de.subpath.jayantic.voice.Microphone
import de.subpath.jayantic.voice.MicrophoneStream
import de.subpath.jayantic.voice.MicrophoneUnavailableException
import de.subpath.jayantic.voice.SampleRate

/** Sample rate shared by the phone and the car microphone (the car app library fixes it at 16 kHz). */
const val SAMPLE_RATE = 16_000

/** Creates the phone's own microphone. The caller must hold RECORD_AUDIO. */
fun newPhoneMicrophone(): Microphone = PhoneMicrophone()

private class PhoneMicrophone : Microphone {
    override val name = "phone"
    override val sampleRate = SampleRate.of(SAMPLE_RATE)

    // The permission is checked by the caller; a missing one surfaces as SecurityException below.
    @SuppressLint("MissingPermission")
    override fun open(): MicrophoneStream {
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        if (minBuffer <= 0) {
            throw MicrophoneUnavailableException("16 kHz mono PCM is not supported ($minBuffer)")
        }
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, CHANNEL, ENCODING, minBuffer * 4)
        } catch (e: SecurityException) {
            throw MicrophoneUnavailableException("no microphone permission", e)
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw MicrophoneUnavailableException("AudioRecord did not initialise")
        }
        try {
            record.startRecording()
        } catch (e: IllegalStateException) {
            record.release()
            throw MicrophoneUnavailableException("AudioRecord did not start", e)
        }
        return Stream(record)
    }

    private class Stream(private val record: AudioRecord) : MicrophoneStream {
        override fun read(buffer: ShortArray): Int = record.read(buffer, 0, buffer.size)

        override fun close() {
            record.stop()
            record.release()
        }
    }

    private companion object {
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }
}
