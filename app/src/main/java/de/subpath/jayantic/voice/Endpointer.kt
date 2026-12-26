package de.subpath.jayantic.voice

import java.time.Duration
import kotlin.math.max

/**
 * When to stop listening. A plain settings record; the constructor checks the values once.
 *
 * A frame counts as speech when its level reaches the larger of [minSpeechLevel] and
 * [noiseMargin] times the noise floor the [Endpointer] has measured so far. The floor lets a
 * recording in a noisy car end: the engine hum alone never reaches that bar, while a fixed
 * level would hear speech forever.
 *
 * @property minSpeechLevel the quietest level that can be speech, even in a silent room.
 * @property noiseMargin how far above the measured noise floor speech must be; 1.0 turns
 *   the adaptation off.
 * @property silenceToStop quiet time after speech that ends the recording.
 * @property noSpeechTimeout how long to wait for speech to start before giving up.
 * @property maxLength the longest recording.
 */
class Endpointing(
    val minSpeechLevel: Level = Level.of(0.02),
    val noiseMargin: Double = 3.0,
    val silenceToStop: Duration = Duration.ofMillis(1_200),
    val noSpeechTimeout: Duration = Duration.ofSeconds(6),
    val maxLength: Duration = Duration.ofSeconds(20),
) {
    init {
        require(minSpeechLevel > Level.SILENCE) { "minSpeechLevel must be above silence" }
        require(noiseMargin >= 1.0) { "noiseMargin must be at least 1" }
        require(silenceToStop.isPositive) { "silenceToStop must be positive" }
        require(noSpeechTimeout.isPositive) { "noSpeechTimeout must be positive" }
        require(maxLength >= noSpeechTimeout) { "maxLength must be at least noSpeechTimeout" }
    }
}

/** What [Endpointer.feed] decided. */
internal enum class Endpoint {
    /** Keep listening. */
    CONTINUE,

    /** Speech was followed by enough silence. */
    END_OF_SPEECH,

    /** No speech started in time. */
    NO_SPEECH,

    /** The recording reached its maximum length. */
    MAX_LENGTH,
}

/**
 * Decides, frame by frame, when the user has finished speaking. Counts time in samples, not
 * by the clock, so it decides the same way however fast the microphone delivers.
 *
 * It tracks a noise floor: the floor drops to any quieter frame at once and creeps up slowly,
 * so steady background noise raises the speech bar but a few spoken words don't.
 */
internal class Endpointer(private val rules: Endpointing, sampleRate: SampleRate) {
    private val rate = sampleRate.hz.toLong()
    private var total = 0L
    private var silence = 0L
    private var heardSpeech = false
    private var noiseFloor: Double? = null
    private var frames = 0

    /** Feeds a frame of [samples] samples with loudness [level]. */
    fun feed(samples: Int, level: Level): Endpoint {
        total += samples
        val rise = if (frames++ < CALIBRATION_FRAMES) CALIBRATION_RISE else FLOOR_RISE
        val floor = noiseFloor?.let { if (level.value < it) level.value else it + (level.value - it) * rise }
            ?: level.value
        noiseFloor = floor
        val bar = max(rules.minSpeechLevel.value, floor * rules.noiseMargin)
        if (level.value >= bar) {
            heardSpeech = true
            silence = 0
        } else {
            silence += samples
        }
        return when {
            heardSpeech && silence >= samplesOf(rules.silenceToStop) -> Endpoint.END_OF_SPEECH
            !heardSpeech && total >= samplesOf(rules.noSpeechTimeout) -> Endpoint.NO_SPEECH
            total >= samplesOf(rules.maxLength) -> Endpoint.MAX_LENGTH
            else -> Endpoint.CONTINUE
        }
    }

    private fun samplesOf(d: Duration): Long = d.toMillis() * rate / 1000

    private companion object {
        /** Share of the gap to a louder frame that the floor rises by per frame. */
        const val FLOOR_RISE = 0.005

        /**
         * The first frames (half a second) learn the floor quickly, so steady noise is known
         * before the user speaks. Speech within the first half second is taken for noise.
         */
        const val CALIBRATION_FRAMES = 5
        const val CALIBRATION_RISE = 0.5
    }
}
