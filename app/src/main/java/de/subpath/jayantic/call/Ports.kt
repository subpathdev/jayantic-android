package de.subpath.jayantic.call

import de.subpath.jayantic.voice.SampleRate
import kotlinx.coroutines.flow.Flow
import java.time.Duration
import java.time.Instant

/**
 * Ports the call domain needs. Adapters in other packages implement them; this package knows
 * nothing about Android, OkHttp or the wire format.
 */

/** Opens the connection to the call service. */
interface CallTransport {
    /**
     * Connects and returns once the service accepted the upgrade. Throws [CallConnectException].
     * The caller sends [ClientMessage.Hello] next.
     */
    suspend fun connect(token: CallToken): CallConnection
}

/** One open connection. */
interface CallConnection {
    /** The service's messages in order; ends after [ServerEvent.Closed]. Collect once. */
    val events: Flow<ServerEvent>

    /** Queues [message]; false if the connection is gone. */
    fun send(message: ClientMessage): Boolean

    /** Queues microphone audio (16 kHz mono); false if the connection is gone. */
    fun sendAudio(samples: ShortArray): Boolean

    /** Closes with a normal close frame. */
    fun close()
}

/** Where the call gets its token; asked per connection and per renewal, never cached by the caller. */
interface CallTokens {
    /** Throws [CallConnectException] with [ConnectFailure.UNAUTHORIZED] if there is none. */
    suspend fun token(): CallToken
}

/** The microphone for calls: echo-cancelled voice-communication input at 16 kHz mono. */
interface CallMicrophone {
    /** Throws [CallAudioException]. */
    fun open(): CallMicStream
}

interface CallMicStream : AutoCloseable {
    /** What the platform does to the signal. */
    val processing: SignalProcessing

    /** Fills [buffer] and returns the number of samples read, or a negative value on error. Blocks. */
    fun read(buffer: ShortArray): Int
}

/** The speaker for calls. */
interface CallSpeaker {
    /** Throws [CallAudioException]. */
    fun open(): CallSpeakerOutput
}

interface CallSpeakerOutput : AutoCloseable {
    /**
     * Queues audio of [turn]. Blocks only while the device buffer is full. Frames of the same
     * turn follow each other without a gap.
     */
    fun write(turn: TurnId, rate: SampleRate, samples: ShortArray)

    /** True while queued audio has not been played yet. */
    val busy: Boolean

    /**
     * Stops at once, drops what is queued and returns how much audio of the newest turn was
     * really played, counted from that turn's first frame. Safe to call while [write] blocks.
     */
    fun stop(): Duration
}

/**
 * The platform's telephone system. Every call is one of its calls, so that the car, a headset or a
 * watch can show it and hang it up, and the platform routes its audio.
 */
interface SystemCalls {
    /**
     * Adds a call, runs [inCall] in it with the call's audio state and ends the call when [inCall]
     * returns. [onHangUp] is called when the user hangs up outside the app. Throws
     * [CallAudioException] if the platform refuses the call.
     */
    suspend fun place(onHangUp: () -> Unit, inCall: suspend (CallEnvironment) -> Unit)
}

/** The audio state around one call: where the sound goes, hold, mute and the network. */
interface CallEnvironment {
    /** Throws [CallAudioException]. */
    fun enter(): EnvironmentSession
}

interface EnvironmentSession : AutoCloseable {
    val route: Route

    /** Changes while the call runs. */
    val events: Flow<EnvironmentEvent>
}

sealed interface EnvironmentEvent {
    /**
     * The platform put the call on hold: another call was answered. The call ends then, because
     * Android does not take it off hold again when the other call is over.
     */
    data object Held : EnvironmentEvent

    /** The user muted or unmuted the microphone (the car's or headset's button). */
    class Muted(val muted: Boolean) : EnvironmentEvent

    /** The platform moved the audio: a headset or the car connected or went away. */
    class RouteChanged(val route: Route) : EnvironmentEvent

    /** The device is on another network (or has one again): a dead connection won't recover by itself. */
    data object NetworkChanged : EnvironmentEvent
}

/** The time source; injected so the rules can be tested. */
fun interface CallClock {
    fun now(): Instant
}

/** Measurements and decisions for `adb logcat`; never carries what was said. */
fun interface CallLog {
    fun line(text: String)
}
