package de.subpath.jayantic.call

import de.subpath.jayantic.voice.SampleRate
import java.time.Duration
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * How the client finds speech in a call. A plain settings record; the constructor checks it.
 *
 * A frame is speech when its level is [marginDb] above the noise floor the detector follows
 * (and above [floorDb]). Speech starts after [onset] of it (the longer [bargeOnset] while the
 * assistant is busy, so a cough doesn't cut the answer) and ends after [hangover] of quiet.
 */
class DetectorSettings(
    val sampleRate: SampleRate = SampleRate.of(16_000),
    val frame: Duration = Duration.ofMillis(20),
    val onset: Duration = Duration.ofMillis(100),
    val bargeOnset: Duration = Duration.ofMillis(250),
    val hangover: Duration = Duration.ofMillis(500),
    val minVoice: Duration = Duration.ofMillis(250),
    val preRoll: Duration = Duration.ofMillis(300),
    val maxUtterance: Duration = Duration.ofSeconds(30),
    val marginDb: Double = 12.0,
    val floorDb: Double = -48.0,
) {
    init {
        require(frame.isPositive && onset >= frame && bargeOnset >= frame && hangover >= frame) {
            "durations must be at least one frame"
        }
        require(maxUtterance > hangover) { "maxUtterance must exceed the hangover" }
    }

    /** Samples in one frame. */
    val frameSamples: Int get() = (sampleRate.hz * frame.toMillis() / 1000).toInt()

    internal fun frames(d: Duration): Int = max(1, (d.toMillis() / frame.toMillis()).toInt())
}

/** What the detector made of a frame. */
sealed interface Detection {
    /** Quiet, nothing going on. */
    data object Silence : Detection

    /** Speech began; [frames] are the pre-roll, the onset and this frame, to be sent in order. */
    class Started(val frames: List<ShortArray>) : Detection

    /** This frame belongs to the running utterance. */
    data object Speech : Detection

    /** The utterance ended with this frame, after [quiet] of silence. */
    class Ended(val quiet: Duration) : Detection

    /** The speech was too short to count. */
    data object Dropped : Detection
}

/** Finds the start and end of speech, frame by frame. Counts time in frames, not by the clock. */
interface SpeechDetector {
    /** Takes one frame of [DetectorSettings.frameSamples] samples. */
    fun feed(frame: ShortArray): Detection

    /** The voiced time needed to start: longer while the assistant speaks. */
    fun bargeIn(on: Boolean)

    /** Forgets a running utterance, e.g. after a reconnect. */
    fun reset()

    /** True between [Detection.Started] and the end of the utterance. */
    val inSpeech: Boolean
}

fun newSpeechDetector(settings: DetectorSettings = DetectorSettings()): SpeechDetector = EnergyDetector(settings)

private class EnergyDetector(private val s: DetectorSettings) : SpeechDetector {
    private var floor = -70.0
    private var barge = false
    private val ring = ArrayDeque<ShortArray>()
    private val voicedFlags = ArrayDeque<Boolean>()
    private var voiced = 0
    private var quiet = 0
    private var frames = 0
    override var inSpeech = false
        private set

    override fun bargeIn(on: Boolean) {
        barge = on
    }

    override fun reset() {
        ring.clear()
        voicedFlags.clear()
        voiced = 0
        quiet = 0
        frames = 0
        inSpeech = false
    }

    override fun feed(frame: ShortArray): Detection {
        val level = levelDb(frame)
        val isVoiced = level > max(floor + s.marginDb, s.floorDb)
        if (!isVoiced) { // follow the floor on quiet frames: quickly down, slowly up
            floor = if (level < floor) level else floor + (level - floor) * FLOOR_RISE
        }
        return if (inSpeech) speaking(isVoiced) else idle(frame, isVoiced)
    }

    /**
     * Speech starts when [DetectorSettings.onset] worth of frames were voiced within a slightly
     * longer window, so short gaps don't reset the count: the platform echo canceller chops the
     * user's voice while the assistant speaks, and a strict run of voiced frames then never
     * completes (the answer went on although the user was talking).
     */
    private fun idle(frame: ShortArray, isVoiced: Boolean): Detection {
        val need = s.frames(if (barge) s.bargeOnset else s.onset)
        val window = need + max(1, need / 4)
        ring.addLast(frame)
        voicedFlags.addLast(isVoiced)
        while (ring.size > s.frames(s.preRoll) + window) {
            ring.removeFirst()
            voicedFlags.removeFirst()
        }
        val recent = voicedFlags.takeLast(window).count { it }
        if (!isVoiced || recent < need) return Detection.Silence
        inSpeech = true
        voiced = recent
        quiet = 0
        frames = recent
        val out = ring.toList()
        ring.clear()
        voicedFlags.clear()
        return Detection.Started(out)
    }

    private fun speaking(isVoiced: Boolean): Detection {
        frames++
        if (isVoiced) {
            voiced++
            quiet = 0
        } else {
            quiet++
        }
        val tooLong = frames >= s.frames(s.maxUtterance)
        if (quiet < s.frames(s.hangover) && !tooLong) return Detection.Speech
        inSpeech = false
        val voicedFor = s.frame.multipliedBy(voiced.toLong())
        val ended = quiet
        voiced = 0
        quiet = 0
        frames = 0
        return if (voicedFor < s.minVoice) Detection.Dropped else Detection.Ended(s.frame.multipliedBy(ended.toLong()))
    }

    private companion object {
        const val FLOOR_RISE = 0.02
    }
}

/** RMS of [frame] in dB relative to full scale; -100 for silence. */
internal fun levelDb(frame: ShortArray): Double {
    if (frame.isEmpty()) return -100.0
    var sum = 0.0
    for (v in frame) {
        val x = v / 32768.0
        sum += x * x
    }
    val rms = sqrt(sum / frame.size)
    return if (rms < 1e-5) -100.0 else 20 * log10(rms)
}

/** RMS of [frame] as a 0..1 fraction of full scale, for a level meter. */
internal fun rms(frame: ShortArray): Double {
    if (frame.isEmpty()) return 0.0
    var sum = 0.0
    for (v in frame) {
        val x = v / 32768.0
        sum += x * x
    }
    return sqrt(sum / frame.size)
}
