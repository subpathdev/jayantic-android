package de.subpath.jayantic.device

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.car.app.CarContext
import androidx.car.app.media.CarAudioRecord
import de.subpath.jayantic.voice.Microphone
import de.subpath.jayantic.voice.MicrophoneStream
import de.subpath.jayantic.voice.MicrophoneUnavailableException
import de.subpath.jayantic.voice.SampleRate

/**
 * Creates the car's microphone, reached through the car app library. Needs car API level 5
 * and RECORD_AUDIO, and must be opened from a user action on the car screen.
 */
fun newCarMicrophone(carContext: CarContext): Microphone = CarMicrophone(carContext)

private class CarMicrophone(private val carContext: CarContext) : Microphone {
    override val name = "car"
    override val sampleRate = SampleRate.of(SAMPLE_RATE)

    // The permission is checked by the caller; a missing one surfaces as SecurityException below.
    @SuppressLint("MissingPermission")
    override fun open(): MicrophoneStream {
        if (carContext.carAppApiLevel < MIN_CAR_API) {
            throw MicrophoneUnavailableException("car API level ${carContext.carAppApiLevel} < $MIN_CAR_API")
        }
        val audio = carContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .build()
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            throw MicrophoneUnavailableException("audio focus denied")
        }
        val record = try {
            CarAudioRecord.create(carContext).also { it.startRecording() }
        } catch (e: SecurityException) {
            audio.abandonAudioFocusRequest(focus)
            throw MicrophoneUnavailableException("no microphone permission", e)
        } catch (e: IllegalStateException) {
            audio.abandonAudioFocusRequest(focus)
            throw MicrophoneUnavailableException("car microphone did not start", e)
        }
        return Stream(record) { audio.abandonAudioFocusRequest(focus) }
    }

    private class Stream(
        private val record: CarAudioRecord,
        private val release: () -> Unit,
    ) : MicrophoneStream {
        private var bytes = ByteArray(0)

        override fun read(buffer: ShortArray): Int {
            if (bytes.size != buffer.size * 2) bytes = ByteArray(buffer.size * 2)
            val n = record.read(bytes, 0, bytes.size)
            if (n < 0) return n
            return pcm16le(bytes, n, buffer)
        }

        override fun close() {
            try {
                record.stopRecording()
            } finally {
                release()
            }
        }
    }

    private companion object {
        const val MIN_CAR_API = 5
    }
}

/** Converts [byteCount] bytes of 16-bit little-endian PCM to samples; returns how many. */
internal fun pcm16le(bytes: ByteArray, byteCount: Int, out: ShortArray): Int {
    val samples = byteCount / 2
    for (i in 0 until samples) {
        out[i] = ((bytes[2 * i + 1].toInt() shl 8) or (bytes[2 * i].toInt() and 0xff)).toShort()
    }
    return samples
}
