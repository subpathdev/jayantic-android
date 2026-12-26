package de.subpath.jayantic.device

import android.annotation.SuppressLint
import androidx.car.app.CarContext
import androidx.car.app.media.CarAudioRecord
import de.subpath.jayantic.call.CallAudioException
import de.subpath.jayantic.call.CallLog
import de.subpath.jayantic.call.CallMicStream
import de.subpath.jayantic.call.CallMicrophone
import de.subpath.jayantic.call.SignalProcessing

/**
 * The car's microphone for calls, read through the car app library ([CarAudioRecord], 16 kHz mono
 * PCM, car API level 5). The head unit delivers the signal after its own processing, and with the
 * speaker playing it does not feed the assistant's voice back (checked in a car with barge-in by
 * voice), so the stream reports echo cancellation as on and the call stays full duplex. A head
 * unit that does not cancel echo would need [SignalProcessing] to say so here; the call then falls
 * back to half duplex on its own.
 */
fun newCarCallMicrophone(carContext: CarContext, log: CallLog): CallMicrophone = CarCallMicrophone(carContext, log)

private class CarCallMicrophone(private val carContext: CarContext, private val log: CallLog) : CallMicrophone {
    // The permission is checked by the caller; a missing one surfaces as SecurityException below.
    @SuppressLint("MissingPermission")
    override fun open(): CallMicStream {
        if (carContext.carAppApiLevel < MIN_CAR_API) {
            throw CallAudioException("car API level ${carContext.carAppApiLevel} < $MIN_CAR_API")
        }
        val record = try {
            CarAudioRecord.create(carContext).also { it.startRecording() }
        } catch (e: SecurityException) {
            throw CallAudioException("no microphone permission", e)
        } catch (e: IllegalStateException) {
            throw CallAudioException("car microphone did not start", e)
        }
        log.line("car microphone: opened through CarAudioRecord, head unit's echo cancellation assumed")
        return Stream(record, ::reopen, log)
    }

    /** A fresh recording after the host stopped the old one; null if the host does not allow it. */
    @SuppressLint("MissingPermission")
    private fun reopen(): CarAudioRecord? = try {
        CarAudioRecord.create(carContext).also { it.startRecording() }
    } catch (e: SecurityException) {
        null
    } catch (e: IllegalStateException) {
        null
    }

    private class Stream(
        first: CarAudioRecord,
        private val reopen: () -> CarAudioRecord?,
        private val log: CallLog,
    ) : CallMicStream {
        @Volatile private var closed = false
        @Volatile private var record = first
        private var bytes = ByteArray(0)
        private var failures = 0

        override val processing = SignalProcessing(echoCancellation = true, noiseSuppression = true)

        override fun read(buffer: ShortArray): Int {
            while (true) {
                if (closed) return -1
                if (bytes.size != buffer.size * 2) bytes = ByteArray(buffer.size * 2)
                val n = record.read(bytes, 0, bytes.size)
                if (n >= 0) {
                    failures = 0
                    return pcm16le(bytes, n, buffer)
                }
                // The host ends a recording when the user touches its voice overlay (and at its own
                // limits). The call goes on with a new recording; it ends only if that keeps failing.
                if (closed || ++failures > MAX_REOPENS) return n
                log.line("car microphone: the host stopped the recording, reopening ($failures)")
                try {
                    record.stopRecording()
                } catch (e: IllegalStateException) {
                    // already stopped
                }
                record = reopen() ?: return n
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            // stopRecording() makes a blocked read return.
            record.stopRecording()
        }
    }

    private companion object {
        const val MIN_CAR_API = 5
        const val MAX_REOPENS = 3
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
