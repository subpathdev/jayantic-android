package de.subpath.jayantic.device

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import de.subpath.jayantic.call.CallAudioException
import de.subpath.jayantic.call.CallLog
import de.subpath.jayantic.call.CallMicStream
import de.subpath.jayantic.call.CallMicrophone
import de.subpath.jayantic.call.SignalProcessing

/**
 * The microphone for calls: [MediaRecorder.AudioSource.VOICE_COMMUNICATION] at 16 kHz mono, with the
 * platform's [AcousticEchoCanceler] and [NoiseSuppressor] attached where the device has them.
 * Whether each is on is reported in [CallMicStream.processing] and logged.
 */
fun newCallMicrophone(log: CallLog): CallMicrophone = PhoneCallMicrophone(log)

private class PhoneCallMicrophone(private val log: CallLog) : CallMicrophone {
    // The permission is checked by the caller; a missing one surfaces as SecurityException below.
    @SuppressLint("MissingPermission")
    override fun open(): CallMicStream {
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        if (minBuffer <= 0) throw CallAudioException("16 kHz mono PCM is not supported ($minBuffer)")
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, SAMPLE_RATE, CHANNEL, ENCODING, minBuffer * 4)
        } catch (e: SecurityException) {
            throw CallAudioException("no microphone permission", e)
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw CallAudioException("AudioRecord did not initialise")
        }
        val aec = effect("echo canceler", AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler.create(record.audioSessionId) }
        val ns = effect("noise suppressor", NoiseSuppressor.isAvailable()) { NoiseSuppressor.create(record.audioSessionId) }
        try {
            record.startRecording()
        } catch (e: IllegalStateException) {
            aec?.release()
            ns?.release()
            record.release()
            throw CallAudioException("AudioRecord did not start", e)
        }
        return Stream(record, aec, ns, SignalProcessing(aec?.enabled == true, ns?.enabled == true))
    }

    /** Creates and switches on a platform effect; logs what the device offers and what came of it. */
    private fun <T : android.media.audiofx.AudioEffect> effect(name: String, available: Boolean, create: () -> T?): T? {
        if (!available) {
            log.line("$name: not available on this device")
            return null
        }
        val fx = try {
            create()
        } catch (e: RuntimeException) {
            log.line("$name: could not be created (${e.javaClass.simpleName})")
            null
        } ?: return null
        val result = fx.setEnabled(true)
        log.line("$name: available, enabled=${fx.enabled} (setEnabled result $result)")
        return fx
    }

    private class Stream(
        private val record: AudioRecord,
        private val aec: AcousticEchoCanceler?,
        private val ns: NoiseSuppressor?,
        override val processing: SignalProcessing,
    ) : CallMicStream {
        @Volatile private var closed = false

        override fun read(buffer: ShortArray): Int = if (closed) -1 else record.read(buffer, 0, buffer.size)

        override fun close() {
            if (closed) return
            closed = true
            // stop() makes a blocked read return; release afterwards
            record.stop()
            aec?.release()
            ns?.release()
            record.release()
        }
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }
}
