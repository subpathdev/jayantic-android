package de.subpath.jayantic.voice

import java.time.Duration
import java.time.Instant
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Where a voice session was started from. */
enum class Trigger {
    PHONE_BUTTON,
    CAR_SCREEN,
}

/** How a session ended. */
enum class Outcome {
    /** Samples with sound arrived. */
    RECORDED,

    /** The microphone delivered only zeros: Android silences apps that may not record right now. */
    SILENCED,

    /** The microphone could not be opened or failed while reading. */
    FAILED,

    /** Another session was still running. */
    BUSY,
}

/**
 * The result of one session. A plain record without rules, so it stays a data class.
 *
 * @property startLatency time from the user's tap to the start of the session.
 * @property firstSampleLatency time from the start of the session to the first samples, null if none arrived.
 * @property peak loudest sample, 0.0 to 1.0.
 * @property rms root mean square over all samples, 0.0 to 1.0.
 */
data class SessionResult(
    val trigger: Trigger,
    val microphone: String,
    val outcome: Outcome,
    val lockedAtStart: Boolean,
    val requestedAt: Instant,
    val startedAt: Instant,
    val startLatency: Duration,
    val firstSampleLatency: Duration?,
    val recorded: Duration,
    val samples: Long,
    val peak: Double,
    val rms: Double,
    val error: String?,
) {
    /** One line for logcat and the screens. */
    fun summary(): String = buildString {
        append("$trigger via $microphone: $outcome")
        append(if (lockedAtStart) ", locked" else ", unlocked")
        append(", start +${startLatency.toMillis()} ms")
        firstSampleLatency?.let { append(", first sample +${it.toMillis()} ms") }
        append(", ${recorded.toMillis()} ms recorded")
        append(String.format(Locale.ROOT, ", peak %.3f, rms %.4f", peak, rms))
        error?.let { append(", error: $it") }
    }
}

/** Runs a short test recording and reports how it went. */
interface VoiceProbe {
    /**
     * Records from [microphone] for the configured length, appends the result
     * to the session log and returns it. Blocks; call it off the main thread.
     */
    fun run(trigger: Trigger, requestedAt: Instant, microphone: Microphone): SessionResult
}

/** Creates a [VoiceProbe]. [length] must be positive. */
fun newVoiceProbe(
    lockState: LockState,
    log: SessionLog,
    clock: Clock,
    length: Duration,
    sampleRate: Int,
): VoiceProbe {
    require(!length.isNegative && !length.isZero) { "length must be positive" }
    require(sampleRate > 0) { "sampleRate must be positive" }
    return RecordingVoiceProbe(lockState, log, clock, length, sampleRate)
}

private class RecordingVoiceProbe(
    private val lockState: LockState,
    private val log: SessionLog,
    private val clock: Clock,
    private val length: Duration,
    private val sampleRate: Int,
) : VoiceProbe {
    private val running = AtomicBoolean(false)

    override fun run(trigger: Trigger, requestedAt: Instant, microphone: Microphone): SessionResult {
        val start = Start(trigger, microphone.name, lockState.isLocked(), requestedAt, clock.now())
        if (!running.compareAndSet(false, true)) {
            return start.finish(Outcome.BUSY, Capture(), "another session is running").also(log::append)
        }
        try {
            return record(start, microphone).also(log::append)
        } finally {
            running.set(false)
        }
    }

    private fun record(start: Start, microphone: Microphone): SessionResult {
        val stream = try {
            microphone.open()
        } catch (e: MicrophoneUnavailableException) {
            return start.finish(Outcome.FAILED, Capture(), e.message)
        }
        val capture = Capture()
        val buffer = ShortArray(sampleRate / 10)
        val wanted = length.toMillis() * sampleRate / 1000
        stream.use {
            while (capture.samples < wanted) {
                val n = it.read(buffer)
                if (n < 0) {
                    return start.finish(Outcome.FAILED, capture, "read failed with code $n")
                }
                if (n > 0 && capture.firstSampleAt == null) {
                    capture.firstSampleAt = clock.now()
                }
                capture.add(buffer, n)
            }
        }
        val outcome = if (capture.peak == 0) Outcome.SILENCED else Outcome.RECORDED
        return start.finish(outcome, capture, null)
    }

    private inner class Start(
        val trigger: Trigger,
        val microphone: String,
        val locked: Boolean,
        val requestedAt: Instant,
        val startedAt: Instant,
    ) {
        fun finish(outcome: Outcome, capture: Capture, error: String?) = SessionResult(
            trigger = trigger,
            microphone = microphone,
            outcome = outcome,
            lockedAtStart = locked,
            requestedAt = requestedAt,
            startedAt = startedAt,
            startLatency = Duration.between(requestedAt, startedAt),
            firstSampleLatency = capture.firstSampleAt?.let { Duration.between(startedAt, it) },
            recorded = Duration.ofMillis(capture.samples * 1000 / sampleRate),
            samples = capture.samples,
            peak = (capture.peak / Short.MAX_VALUE.toDouble()).coerceAtMost(1.0),
            rms = (capture.rms() / Short.MAX_VALUE.toDouble()).coerceAtMost(1.0),
            error = error,
        )
    }

    private class Capture {
        var samples = 0L
        var peak = 0
        var firstSampleAt: Instant? = null
        private var sumOfSquares = 0.0

        fun add(buffer: ShortArray, n: Int) {
            for (i in 0 until n) {
                val s = buffer[i].toInt()
                peak = max(peak, abs(s))
                sumOfSquares += s.toDouble() * s
            }
            samples += n
        }

        fun rms(): Double = if (samples == 0L) 0.0 else sqrt(sumOfSquares / samples)
    }
}
