package de.subpath.jayantic.device

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import de.subpath.jayantic.call.CallAudioException
import de.subpath.jayantic.call.CallSpeaker
import de.subpath.jayantic.call.CallSpeakerOutput
import de.subpath.jayantic.call.TurnId
import de.subpath.jayantic.voice.SampleRate
import java.time.Duration

/** Voice-communication audio: the platform's echo canceller uses it as the reference signal. */
internal val CALL_SPEECH: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

/**
 * Assistant speech: what the car's audio system plays through its speakers and ducks media for.
 * The head unit, not the phone's echo canceller, is the reference for the car microphone.
 */
internal val CAR_SPEECH: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANT)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

/**
 * The speaker for calls: an [AudioTrack] that knows exactly how much of each turn it has played
 * (from the play head), so a barge-in can tell the service what the user heard. [attributes]
 * say what the sound is; the phone's calls use voice communication.
 */
fun newCallSpeaker(): CallSpeaker = AudioTrackSpeaker(CALL_SPEECH)

/** The speaker for calls in the car: assistant speech, which Android Auto plays through the car's speakers. */
fun newCarCallSpeaker(): CallSpeaker = AudioTrackSpeaker(CAR_SPEECH)

private class AudioTrackSpeaker(private val attributes: AudioAttributes) : CallSpeaker {
    override fun open(): CallSpeakerOutput = AudioTrackOutput(attributes)
}

private class AudioTrackOutput(private val attributes: AudioAttributes) : CallSpeakerOutput {
    private val lock = Any()
    private val ledger = PlaybackLedger()
    private var track: AudioTrack? = null
    private var rate: SampleRate? = null
    private var headBase = 0L
    private var epoch = 0

    override val busy: Boolean
        get() = synchronized(lock) { track?.let { ledger.pending(head(it)) > 0 } == true }

    override fun write(turn: TurnId, rate: SampleRate, samples: ShortArray) {
        var offset = 0
        while (offset < samples.size) {
            val out: AudioTrack
            val myEpoch: Int
            synchronized(lock) {
                out = trackFor(rate)
                myEpoch = epoch
            }
            val n = out.write(samples, offset, minOf(CHUNK, samples.size - offset), AudioTrack.WRITE_BLOCKING)
            if (n < 0) throw CallAudioException("AudioTrack.write failed with code $n")
            synchronized(lock) {
                // A stop() in the meantime flushed the track: this write is gone and must not count.
                if (myEpoch != epoch) return
                ledger.onWrite(turn, n)
            }
            offset += n
        }
    }

    override fun stop(): Duration = synchronized(lock) {
        epoch++
        val out = track ?: return Duration.ZERO
        out.pause()
        val played = ledger.stop(head(out))
        out.flush()
        // Flushing may or may not reset the play head; count from wherever it is now.
        headBase = rawHead(out)
        return played
    }

    override fun close() {
        synchronized(lock) {
            epoch++
            track?.let {
                it.stop()
                it.release()
            }
            track = null
        }
    }

    /** The track for [hz], created (and started) on demand; a track of another rate is drained first. */
    private fun trackFor(hz: SampleRate): AudioTrack {
        track?.let {
            if (rate == hz) {
                if (it.playState != AudioTrack.PLAYSTATE_PLAYING) it.play()
                return it
            }
            drain(it)
            it.stop()
            it.release()
            track = null
        }
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(hz.hz)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minBuffer = AudioTrack.getMinBufferSize(hz.hz, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) throw CallAudioException("$hz mono PCM is not supported ($minBuffer)")
        val created = try {
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                // One second: the service sends at most 400 ms ahead, so a write never waits for room.
                .setBufferSizeInBytes(maxOf(minBuffer, hz.hz * 2))
                .build()
        } catch (e: UnsupportedOperationException) {
            throw CallAudioException("AudioTrack could not be created: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw CallAudioException("AudioTrack could not be created: ${e.message}", e)
        }
        // Start after 100 ms of audio instead of a full buffer, so short sentences play at once.
        created.setStartThresholdInFrames(hz.hz / 10)
        created.play()
        track = created
        rate = hz
        headBase = rawHead(created)
        ledger.newTrack(hz.hz)
        return created
    }

    /** Waits (at most a second) until the old track played what it was given. */
    private fun drain(out: AudioTrack) {
        var waited = 0
        while (ledger.pending(head(out)) > 0 && waited < DRAIN_MS) {
            Thread.sleep(POLL_MS)
            waited += POLL_MS.toInt()
        }
    }

    private fun rawHead(out: AudioTrack): Long = out.playbackHeadPosition.toLong() and 0xffffffffL

    private fun head(out: AudioTrack): Long = (rawHead(out) - headBase).coerceAtLeast(0)

    private companion object {
        /** 20 ms at 48 kHz; keeps one write short so a stop() never waits long. */
        const val CHUNK = 960
        const val POLL_MS = 10L
        const val DRAIN_MS = 1_000
    }
}
