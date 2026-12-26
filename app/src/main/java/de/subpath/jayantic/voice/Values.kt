package de.subpath.jayantic.voice

import java.time.Duration
import java.util.Locale

/** Samples per second of 16-bit mono PCM. Created only through [of], which checks the range. */
@JvmInline
value class SampleRate private constructor(val hz: Int) {
    override fun toString(): String = "$hz Hz"

    companion object {
        fun of(hz: Int): SampleRate {
            require(hz in 8_000..96_000) { "sample rate $hz Hz is out of range" }
            return SampleRate(hz)
        }
    }
}

/**
 * A loudness between 0.0 (silence) and 1.0 (full scale): the RMS of a block of samples divided
 * by the largest sample value. Created only through [of], which checks the range.
 */
@JvmInline
value class Level private constructor(val value: Double) : Comparable<Level> {
    override fun compareTo(other: Level): Int = value.compareTo(other.value)

    override fun toString(): String = String.format(Locale.ROOT, "%.4f", value)

    companion object {
        val SILENCE = Level(0.0)

        /** Throws [IllegalArgumentException] outside 0.0 to 1.0. */
        fun of(value: Double): Level {
            require(value in 0.0..1.0) { "level $value is out of range" }
            return Level(value)
        }
    }
}

/** The language spoken to the assistant. */
enum class Language(val code: String) {
    GERMAN("de"),
    ENGLISH("en"),
}

/** What the user said, as speech-to-text heard it. Never blank. */
@JvmInline
value class Transcript private constructor(val text: String) {
    override fun toString(): String = "Transcript(${text.length} chars)"

    companion object {
        /** Returns null for blank text: nothing was heard. */
        fun parse(text: String): Transcript? = text.trim().takeIf { it.isNotEmpty() }?.let(::Transcript)
    }
}

/** One sentence of the answer, read aloud on its own. Never blank. */
@JvmInline
value class Sentence private constructor(val text: String) {
    override fun toString(): String = "Sentence(${text.length} chars)"

    companion object {
        /** Returns null for blank text. */
        fun parse(text: String): Sentence? = text.trim().takeIf { it.isNotEmpty() }?.let(::Sentence)
    }
}

/**
 * A piece of 16-bit mono PCM audio. Keeps its own copy of the samples, so nobody can change
 * them afterwards.
 */
class AudioClip(val sampleRate: SampleRate, samples: ShortArray) {
    private val pcm = samples.copyOf()

    val sampleCount: Int get() = pcm.size

    val length: Duration get() = Duration.ofMillis(pcm.size * 1000L / sampleRate.hz)

    /** A copy of the samples. */
    fun samples(): ShortArray = pcm.copyOf()

    override fun toString(): String = "AudioClip($sampleRate, ${length.toMillis()} ms)"
}
