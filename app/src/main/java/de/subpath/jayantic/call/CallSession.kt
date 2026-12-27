package de.subpath.jayantic.call

import de.subpath.jayantic.voice.Level
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Duration
import kotlin.coroutines.CoroutineContext
import kotlin.math.min

/** The ports of a call. A plain holder. */
class CallPorts(
    val transport: CallTransport,
    val tokens: CallTokens,
    val microphone: CallMicrophone,
    val speaker: CallSpeaker,
    val environment: CallEnvironment,
    val clock: CallClock,
    val log: CallLog,
)

/** One call, from the first connect to its end. Use once. */
interface Call {
    val status: StateFlow<CallStatus>

    /** The microphone level for a level meter; silence while the call is not running. */
    val level: StateFlow<Level>

    /** Runs the call and returns why it ended. Cancelling ends it at once. */
    suspend fun run(): EndReason

    /** Ends the call: says goodbye to the service and stops. Safe from any thread. */
    fun hangUp()

    /**
     * Stops the answer that plays (a button instead of the voice). Does nothing while no answer
     * plays. Safe from any thread.
     */
    fun interrupt()
}

/** Creates a [Call]; blocking audio I/O runs on [io]. */
fun newCall(ports: CallPorts, settings: CallSettings = CallSettings(), io: CoroutineContext = Dispatchers.IO): Call =
    CallSession(ports, settings, io)

private class PlayChunk(val generation: Int, val turn: TurnId, val rate: de.subpath.jayantic.voice.SampleRate, val samples: ShortArray)

/**
 * Executes the [CallMachine]'s effects: connects, sends, plays, reads the microphone and
 * watches the environment. All decisions are in the machine; every input goes through one
 * inbox, so they happen in order.
 */
private class CallSession(
    private val ports: CallPorts,
    private val settings: CallSettings,
    private val io: CoroutineContext,
) : Call {
    private val inbox = Channel<Input>(Channel.UNLIMITED)
    private val machine = CallMachine(settings, newSpeechDetector(settings.detector))
    private val mutableStatus = MutableStateFlow(CallStatus())
    private val mutableLevel = MutableStateFlow(Level.SILENCE)

    override val status: StateFlow<CallStatus> = mutableStatus
    override val level: StateFlow<Level> = mutableLevel

    @Volatile private var connection: CallConnection? = null
    @Volatile private var generation = 0

    override fun hangUp() {
        inbox.trySend(Input.HangUp)
    }

    override fun interrupt() {
        inbox.trySend(Input.Interrupt)
    }

    override suspend fun run(): EndReason {
        val env = try {
            ports.environment.enter()
        } catch (e: CallAudioException) {
            return fail(EndReason.SPEAKER_FAILED, "audio mode: ${e.message}")
        }
        try {
            val mic = try {
                ports.microphone.open()
            } catch (e: CallAudioException) {
                return fail(EndReason.MICROPHONE_FAILED, "microphone: ${e.message}")
            }
            try {
                val speaker = try {
                    ports.speaker.open()
                } catch (e: CallAudioException) {
                    return fail(EndReason.SPEAKER_FAILED, "speaker: ${e.message}")
                }
                try {
                    return coroutineScope { drive(env, mic, speaker) }
                } finally {
                    connection?.close()
                    speaker.close()
                }
            } finally {
                mic.close()
            }
        } finally {
            env.close()
            mutableLevel.value = Level.SILENCE
        }
    }

    private fun fail(reason: EndReason, line: String): EndReason {
        ports.log.line(line)
        mutableStatus.value = CallStatus(state = CallState.ENDED, ended = reason)
        return reason
    }

    private suspend fun CoroutineScope.drive(env: EnvironmentSession, mic: CallMicStream, speaker: CallSpeakerOutput): EndReason =
        try {
            execute(env, mic, speaker)
        } finally {
            // A read that blocks on the microphone only returns once it is stopped, and the
            // scope waits for it; a write that waits for buffer space ends with stop().
            mic.close()
            speaker.stop()
        }

    private suspend fun CoroutineScope.execute(env: EnvironmentSession, mic: CallMicStream, speaker: CallSpeakerOutput): EndReason {
        val playback = Channel<PlayChunk>(Channel.UNLIMITED)
        var connecting: Job? = null
        var renewing: Job? = null
        var connectStarted = ports.clock.now()

        launch(io) { // the speaker; a stop() unblocks a write that waits for buffer space
            for (chunk in playback) {
                if (chunk.generation == generation) speaker.write(chunk.turn, chunk.rate, chunk.samples)
            }
        }
        launch { env.events.collect { inbox.send(Input.Environment(it, ports.clock.now())) } }
        launch(io) { readMicrophone(mic, speaker) }

        inbox.send(Input.Audio(mic.processing, env.route))
        inbox.send(Input.Begin(ports.clock.now()))

        fun connect(after: Duration, resume: SessionId?, lastTurn: TurnId?) {
            connecting?.cancel()
            connecting = launch {
                delay(after.toMillis())
                connectStarted = ports.clock.now()
                val conn = try {
                    val token = ports.tokens.token()
                    ports.transport.connect(token)
                } catch (e: CallConnectException) {
                    ports.log.line("connect failed: ${e.failure}")
                    inbox.send(Input.ConnectFailed(e.failure, ports.clock.now()))
                    return@launch
                }
                connection?.close()
                connection = conn
                ports.log.line("connected in ${Duration.between(connectStarted, ports.clock.now()).toMillis()} ms")
                launch { // the service's messages; a stale connection's are dropped
                    conn.events.collect {
                        if (conn === connection) {
                            val now = ports.clock.now()
                            if (it is ServerEvent.Ready) {
                                ports.log.line("ready ${Duration.between(connectStarted, now).toMillis()} ms after connect start")
                            }
                            inbox.send(Input.Server(it, now))
                        }
                    }
                }
                conn.send(
                    ClientMessage.Hello(
                        settings.platform, settings.version, settings.language, null, resume, lastTurn,
                    ),
                )
                // No `ready` in time: give the connection up; the machine decides what that means.
                delay(settings.readyTimeout.toMillis())
                if (machineReady()) return@launch
                ports.log.line("no ready within ${settings.readyTimeout.toMillis()} ms")
                conn.close()
            }
        }

        var lastState = CallState.IDLE
        for (input in inbox) {
            val effects = machine.handle(input)
            val now = machine.status()
            mutableStatus.value = now
            if (now.state != lastState) {
                ports.log.line("state ${now.state}")
                lastState = now.state
            }
            for (effect in effects) {
                when (effect) {
                    is Effect.Connect -> connect(effect.after, effect.resume, effect.lastTurn)
                    is Effect.Send -> connection?.send(effect.message)
                    is Effect.SendAudio -> connection?.let { c -> effect.frames.forEach(c::sendAudio) }
                    is Effect.Play -> playback.trySend(PlayChunk(generation, effect.turn, effect.rate, effect.samples))
                    is Effect.Barge -> barge(effect.turn, speaker)
                    is Effect.Renew -> {
                        renewing?.cancel()
                        renewing = launch { renew(effect.after) }
                    }
                    is Effect.Log -> ports.log.line(effect.text)
                    is Effect.Finish -> {
                        ports.log.line("call ended: ${effect.reason}")
                        connecting?.cancel()
                        renewing?.cancel()
                        playback.close()
                        mic.close()
                        speaker.stop()
                        cancelChildren()
                        return effect.reason
                    }
                }
            }
        }
        return EndReason.USER
    }

    private fun CoroutineScope.cancelChildren() = coroutineContext[Job]?.children?.forEach { it.cancel() }

    private fun machineReady(): Boolean = mutableStatus.value.startedAt != null &&
        mutableStatus.value.state != CallState.CONNECTING && mutableStatus.value.state != CallState.RECONNECTING

    /** Stops playback before anything else; reports what was heard if the service knows the turn. */
    private fun barge(turn: TurnId?, speaker: CallSpeakerOutput) {
        generation++
        val t0 = System.nanoTime()
        val played = speaker.stop()
        val tookMs = (System.nanoTime() - t0) / NANOS_PER_MS
        if (turn != null) {
            ports.log.line("barge-in: playback stopped in $tookMs ms, ${played.toMillis()} ms of $turn were played")
            connection?.send(ClientMessage.Interrupt(turn, played))
        }
    }

    private suspend fun renew(after: Duration) {
        delay(after.toMillis())
        try {
            connection?.send(ClientMessage.Renew(ports.tokens.token()))
            ports.log.line("token renewal sent")
        } catch (e: CallConnectException) {
            ports.log.line("token renewal failed: ${e.failure}")
        }
    }

    private suspend fun CoroutineScope.readMicrophone(mic: CallMicStream, speaker: CallSpeakerOutput) {
        val size = settings.detector.frameSamples
        val frame = ShortArray(size)
        var filled = 0
        var frames = 0
        while (isActive) {
            val chunk = ShortArray(size - filled)
            val n = mic.read(chunk)
            if (n < 0) {
                inbox.send(Input.AudioFailed(EndReason.MICROPHONE_FAILED))
                return
            }
            if (n == 0) {
                delay(settings.detector.frame.toMillis())
                continue
            }
            chunk.copyInto(frame, filled, 0, n)
            filled += n
            if (filled < size) continue
            filled = 0
            if (frames++ % LEVEL_EVERY == 0) {
                mutableLevel.value = Level.of(min(1.0, rms(frame) * LEVEL_GAIN))
            }
            inbox.send(Input.Mic(frame.copyOf(), ports.clock.now(), speaker.busy))
        }
    }

    private companion object {
        const val NANOS_PER_MS = 1_000_000L
        const val LEVEL_EVERY = 3
        const val LEVEL_GAIN = 4.0
    }
}

/**
 * Runs calls on a scope that outlives any screen, one at a time, so a call isn't cancelled when
 * the screen goes away and the notification's hang-up action reaches it.
 */
interface CallRunner {
    /** The status of the current call, or of the last one, or idle. */
    val status: StateFlow<CallStatus>

    val level: StateFlow<Level>

    /**
     * Sets the audio the next call uses instead of the phone's own; null (the default) is the
     * phone's. Whoever starts the call from another place (the car screen) sets it first; the
     * next [start] takes it and clears it, also when a call is running and nothing starts.
     */
    fun useAudio(audio: CallAudio?)

    /** Starts a call; returns its job, or null if one is running. [onEnd] gets the reason. */
    fun start(onEnd: (EndReason) -> Unit): Job?

    fun hangUp()

    /** Stops the answer that plays; see [Call.interrupt]. */
    fun interrupt()
}

/**
 * [factory] builds a call with the given audio, or with the phone's own for null. [takeMicrophone]
 * makes others let go of the microphone; a call runs only after it returned.
 */
fun newCallRunner(
    factory: (CallAudio?) -> Call,
    scope: CoroutineScope,
    takeMicrophone: suspend () -> Unit = {},
): CallRunner = ScopedCallRunner(factory, scope, takeMicrophone)

private class ScopedCallRunner(
    private val factory: (CallAudio?) -> Call,
    private val scope: CoroutineScope,
    private val takeMicrophone: suspend () -> Unit,
) : CallRunner {
    private var nextAudio: CallAudio? = null

    private val mutableStatus = MutableStateFlow(CallStatus())
    private val mutableLevel = MutableStateFlow(Level.SILENCE)
    private var current: Job? = null
    private var call: Call? = null

    override val status: StateFlow<CallStatus> = mutableStatus
    override val level: StateFlow<Level> = mutableLevel

    @Synchronized
    override fun useAudio(audio: CallAudio?) {
        nextAudio = audio
    }

    @Synchronized
    override fun start(onEnd: (EndReason) -> Unit): Job? {
        val audio = nextAudio
        nextAudio = null
        if (current?.isActive == true) return null
        val next = factory(audio)
        call = next
        mutableStatus.value = CallStatus(state = CallState.CONNECTING)
        return scope.launch {
            val mirror = launch { next.status.collect { mutableStatus.value = it } }
            val meter = launch { next.level.collect { mutableLevel.value = it } }
            try {
                takeMicrophone()
                val reason = next.run()
                mirror.cancel()
                mutableStatus.value = next.status.value
                onEnd(reason)
            } finally {
                meter.cancel()
                mirror.cancel()
                mutableLevel.value = Level.SILENCE
            }
        }.also { current = it }
    }

    @Synchronized
    override fun hangUp() {
        call?.hangUp()
    }

    @Synchronized
    override fun interrupt() {
        call?.interrupt()
    }
}


/** A call that cannot start ([reason], e.g. no address configured): it ends at once. */
fun newFailedCall(reason: EndReason): Call = object : Call {
    private val state = MutableStateFlow(CallStatus())

    override val status: StateFlow<CallStatus> = state
    override val level: StateFlow<Level> = MutableStateFlow(Level.SILENCE)

    override suspend fun run(): EndReason {
        state.value = CallStatus(state = CallState.ENDED, ended = reason)
        return reason
    }

    override fun hangUp() = Unit

    override fun interrupt() = Unit
}
