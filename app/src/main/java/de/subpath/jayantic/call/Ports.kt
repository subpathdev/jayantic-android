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

/** The audio of a call, when it is not the phone's own (the car, say): microphone, speaker and the audio state around them. */
class CallAudio(
    val microphone: CallMicrophone,
    val speaker: CallSpeaker,
    val environment: CallEnvironment,
)

/** The phone's audio state: mode, focus, route, calls and the network. */
interface CallEnvironment {
    /** Takes the audio (communication mode, focus, a communication device). Throws [CallAudioException]. */
    fun enter(): EnvironmentSession
}

interface EnvironmentSession : AutoCloseable {
    val route: Route

    /** Changes while the call runs. */
    val events: Flow<EnvironmentEvent>
}

sealed interface EnvironmentEvent {
    /** Another app has the audio for a moment (a ringing phone, a navigation prompt). */
    data object FocusLostForNow : EnvironmentEvent

    /** The audio is ours again. */
    data object FocusGained : EnvironmentEvent

    /** Another app took the audio for good. */
    data object FocusLost : EnvironmentEvent

    /** The phone is ringing. */
    data object PhoneRinging : EnvironmentEvent

    /** A phone call is running. */
    data object PhoneCallActive : EnvironmentEvent

    /** A headset was plugged in or out, or Bluetooth connected or went away. */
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
