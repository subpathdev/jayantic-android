package de.subpath.jayantic.voice

import java.time.Instant

/**
 * Ports the voice domain needs. Adapters in other packages implement them;
 * this package knows nothing about Android.
 */

/** A source of 16-bit mono PCM samples, e.g. the phone or the car microphone. */
interface Microphone {
    /** Short name for logs and results, e.g. "phone" or "car". */
    val name: String

    /** Opens the microphone. Throws [MicrophoneUnavailableException] if it can't. */
    fun open(): MicrophoneStream
}

/** An open microphone. Reads block until samples arrive. */
interface MicrophoneStream : AutoCloseable {
    /** Fills [buffer] from the start and returns the number of samples read, or a negative value on error. */
    fun read(buffer: ShortArray): Int
}

/** Thrown by [Microphone.open] when the platform refuses the microphone. */
class MicrophoneUnavailableException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/** Tells whether the device is locked right now. */
fun interface LockState {
    fun isLocked(): Boolean
}

/** The time source; injected so the rules can be tested. */
fun interface Clock {
    fun now(): Instant
}

/** Keeps the results of recent sessions. */
interface SessionLog {
    fun append(result: SessionResult)

    /** Newest first. */
    fun recent(): List<SessionResult>
}
