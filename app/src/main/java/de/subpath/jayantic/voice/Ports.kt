package de.subpath.jayantic.voice

import kotlinx.coroutines.flow.Flow
import java.time.Instant

/**
 * Ports the voice domain needs. Adapters in other packages implement them;
 * this package knows nothing about Android, HTTP or file formats.
 */

/** A source of 16-bit mono PCM samples, e.g. the phone or the car microphone. */
interface Microphone {
    /** Short name for logs and results, e.g. "phone" or "car". */
    val name: String

    val sampleRate: SampleRate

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

/**
 * The services behind the voice turn (speech, model). It may be asleep and need a while to
 * become available, so a turn prepares it while the user is still speaking.
 */
interface Backend {
    /** Returns once the backend can answer, getting it ready if needed. Throws [ServiceException]. */
    suspend fun prepare()
}

/** Turns recorded speech into text. */
interface SpeechToText {
    /** Returns null if nothing was understood. Throws [ServiceException]. */
    suspend fun transcribe(recording: AudioClip, language: Language): Transcript?
}

/** The language model that answers. */
interface ChatModel {
    /** Gets the model ready ahead of the question, so the answer starts sooner. Throws [ServiceException]. */
    suspend fun prepare()

    /**
     * Answers [question] following [instructions], as a stream of text pieces in order.
     * The flow throws [ServiceException].
     */
    fun answer(instructions: String, question: Transcript): Flow<String>
}

/** Turns a sentence into speech. */
interface TextToSpeech {
    /** Throws [ServiceException]. */
    suspend fun synthesize(sentence: Sentence): AudioClip
}

/** Plays audio to the user: the phone speaker, or the car through Android Auto. */
interface AudioPlayer {
    /** Takes the audio output (focus) until the playback is closed. Throws [AudioOutputException]. */
    fun open(): Playback
}

/** An open audio output. Clips play one after the other without a gap. */
interface Playback : AutoCloseable {
    /** Queues [clip]; returns once it is handed to the output. Throws [AudioOutputException]. */
    suspend fun play(clip: AudioClip)

    /** Returns once everything queued has been heard. */
    suspend fun drain()
}

/** Short spoken notices the app says on its own, without the backend. */
interface Announcer {
    /** Says [cue] and returns when it was said. Failures are swallowed: a notice is optional. */
    suspend fun announce(cue: Cue)
}

/** The notices [Announcer] can say. */
enum class Cue {
    /** The backend is asleep and getting ready; the answer takes longer. */
    WAKING_UP,
}

/** A remote service failed, answered with an error, or answered something unreadable. */
class ServiceException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The audio output could not be opened or failed while playing. */
class AudioOutputException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Keeps the results of recent turns. */
interface TurnLog {
    fun append(result: TurnResult)

    /** Newest first. */
    fun recent(): List<TurnResult>
}
