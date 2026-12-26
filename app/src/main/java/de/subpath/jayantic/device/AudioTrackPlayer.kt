package de.subpath.jayantic.device

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import de.subpath.jayantic.voice.AudioClip
import de.subpath.jayantic.voice.AudioOutputException
import de.subpath.jayantic.voice.AudioPlayer
import de.subpath.jayantic.voice.Playback
import de.subpath.jayantic.voice.SampleRate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible

/**
 * Plays answers through an [AudioTrack] marked as assistant speech. With Android Auto connected,
 * Android routes that to the car's speakers; other audio (music) is ducked while it plays.
 */
fun newAudioTrackPlayer(context: Context): AudioPlayer =
    AudioTrackPlayer(context.getSystemService(AudioManager::class.java))

/** Assistant speech: routed to the car with Android Auto, ducks music. */
internal val ASSISTANT_SPEECH: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANT)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

private class AudioTrackPlayer(private val audio: AudioManager) : AudioPlayer {
    override fun open(): Playback {
        val playback = TrackPlayback()
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(ASSISTANT_SPEECH)
            .setOnAudioFocusChangeListener(playback::onFocusChange)
            .build()
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            throw AudioOutputException("audio focus denied")
        }
        playback.onClose { audio.abandonAudioFocusRequest(focus) }
        return playback
    }
}

private class TrackPlayback : Playback {
    private var release: () -> Unit = {}
    private val focus = FocusPolicy()
    private var track: AudioTrack? = null
    private var rate: SampleRate? = null
    private var written = 0L

    fun onClose(action: () -> Unit) {
        release = action
    }

    /** Called by the system, on the main thread, when the audio focus changes. */
    fun onFocusChange(change: Int) {
        val action = synchronized(focus) {
            focus.onChange(
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> FocusChange.GAINED
                    AudioManager.AUDIOFOCUS_LOSS -> FocusChange.LOST
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> FocusChange.LOST_FOR_NOW
                    else -> FocusChange.DUCK
                },
            )
        }
        val out = track ?: return
        when (action) {
            TrackAction.PAUSE -> out.pause()
            TrackAction.RESUME -> out.play()
            TrackAction.NONE -> Unit
        }
    }

    override suspend fun play(clip: AudioClip) {
        checkFocus()
        val out = trackFor(clip.sampleRate)
        val samples = clip.samples()
        runInterruptible(Dispatchers.IO) {
            var offset = 0
            while (offset < samples.size) {
                val n = out.write(samples, offset, samples.size - offset, AudioTrack.WRITE_BLOCKING)
                if (n < 0) throw AudioOutputException("AudioTrack.write failed with code $n")
                offset += n
            }
        }
        written += samples.size
    }

    override suspend fun drain() {
        val out = track ?: return
        val watch = StallWatch(POLL_MS, STALL_MS)
        while (true) {
            checkFocus()
            val head = out.playbackHeadPosition.toLong() and 0xffffffffL
            if (head >= written) return
            // A track that stops moving (e.g. the output went away) must not hang the turn.
            // While paused for a short focus loss it doesn't move either, so don't count that.
            if (!focus.paused && watch.stalled(head)) return
            delay(POLL_MS)
        }
    }

    override fun close() {
        try {
            closeTrack()
        } finally {
            release()
        }
    }

    /** Ends the answer when another app took the audio for good: the user chose something else. */
    private fun checkFocus() {
        if (focus.lost) throw AudioOutputException("audio focus lost")
    }

    private suspend fun trackFor(sampleRate: SampleRate): AudioTrack {
        track?.let { if (rate == sampleRate) return it }
        drain()
        closeTrack()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate.hz)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minBuffer = AudioTrack.getMinBufferSize(sampleRate.hz, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) throw AudioOutputException("$sampleRate mono PCM is not supported ($minBuffer)")
        var created: AudioTrack? = null
        try {
            created = AudioTrack.Builder()
                .setAudioAttributes(ASSISTANT_SPEECH)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                // Half a second of buffer; at least what the platform needs.
                .setBufferSizeInBytes(maxOf(minBuffer, sampleRate.hz))
                .build()
            // Start after 100 ms of audio instead of a full buffer, so short sentences play at once.
            created.setStartThresholdInFrames(sampleRate.hz / 10)
            created.play()
        } catch (e: RuntimeException) {
            // UnsupportedOperationException, IllegalStateException or IllegalArgumentException.
            created?.release()
            throw AudioOutputException("AudioTrack did not start: ${e.message}", e)
        }
        track = created
        rate = sampleRate
        written = 0
        return created
    }

    private fun closeTrack() {
        track?.let {
            it.stop()
            it.release()
        }
        track = null
        rate = null
    }

    private companion object {
        const val POLL_MS = 20L
        const val STALL_MS = 2_000L
    }
}
