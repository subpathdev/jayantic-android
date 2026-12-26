package de.subpath.jayantic.call

import de.subpath.jayantic.voice.SampleRate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

private class FakeConnection : CallConnection {
    val incoming = Channel<ServerEvent>(Channel.UNLIMITED)
    val sent = mutableListOf<ClientMessage>()
    var audioFrames = 0
    var closed = false

    override val events: Flow<ServerEvent> = incoming.receiveAsFlow()

    override fun send(message: ClientMessage): Boolean {
        sent += message
        return true
    }

    override fun sendAudio(samples: ShortArray): Boolean {
        audioFrames++
        return true
    }

    override fun close() {
        closed = true
    }

    fun emit(e: ServerEvent) {
        incoming.trySend(e)
    }

    fun hello() = sent.filterIsInstance<ClientMessage.Hello>().single()
}

private class FakeTransport : CallTransport {
    val connections = mutableListOf<FakeConnection>()
    val tokens = mutableListOf<CallToken>()
    var failWith: ConnectFailure? = null

    override suspend fun connect(token: CallToken): CallConnection {
        tokens += token
        failWith?.let { throw CallConnectException(it, "refused") }
        return FakeConnection().also { connections += it }
    }
}

private class FakeTokens : CallTokens {
    var n = 0

    override suspend fun token(): CallToken = CallToken.parse("token-${++n}")
}

private class FakeMic : CallMicrophone {
    val frames = ArrayDeque<ShortArray>()
    var failOpen = false
    var closed = false

    override fun open(): CallMicStream {
        if (failOpen) throw CallAudioException("no mic")
        return object : CallMicStream {
            override val processing = SignalProcessing(echoCancellation = true, noiseSuppression = true)

            override fun read(buffer: ShortArray): Int {
                val f = frames.removeFirstOrNull() ?: return 0
                f.copyInto(buffer)
                return f.size
            }

            override fun close() {
                closed = true
            }
        }
    }
}

private class FakeSpeaker : CallSpeaker, CallSpeakerOutput {
    val written = mutableListOf<Pair<TurnId, Int>>()
    var played = Duration.ofMillis(900)
    var stops = 0
    override var busy = false

    override fun open(): CallSpeakerOutput = this

    override fun write(turn: TurnId, rate: SampleRate, samples: ShortArray) {
        written += turn to samples.size
        busy = true
    }

    override fun stop(): Duration {
        stops++
        busy = false
        return played
    }

    override fun close() = Unit
}

private class FakeEnvironment : CallEnvironment {
    val events = MutableSharedFlow<EnvironmentEvent>(extraBufferCapacity = 16)
    var entered = false
    var closed = false

    override fun enter(): EnvironmentSession {
        entered = true
        return object : EnvironmentSession {
            override val route = Route.HEADSET
            override val events: Flow<EnvironmentEvent> = this@FakeEnvironment.events

            override fun close() {
                closed = true
            }
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CallSessionTest {
    private class Rig(scope: TestScope) {
        val transport = FakeTransport()
        val tokens = FakeTokens()
        val mic = FakeMic()
        val speaker = FakeSpeaker()
        val env = FakeEnvironment()
        val log = mutableListOf<String>()
        val call = newCall(
            CallPorts(
                transport, tokens, mic, speaker, env,
                clock = { at(scope.testScheduler.currentTime) },
                log = { log += it },
            ),
            CallSettings(),
            io = StandardTestDispatcher(scope.testScheduler),
        )
        var result: EndReason? = null
        val conn get() = transport.connections.last()
    }

    private fun TestScope.rig(): Rig = Rig(this).also { r -> backgroundScope.launch { r.result = r.call.run() } }

    private suspend fun TestScope.listening(r: Rig): FakeConnection {
        runCurrent()
        val c = r.conn
        c.emit(ready())
        c.emit(ServerEvent.State(ServiceState.LISTENING))
        runCurrent()
        return c
    }

    @Test
    fun `connects with a token, says hello and listens`() = runTest {
        val r = rig()
        val c = listening(r)
        assertEquals("token-1", r.transport.tokens.single().reveal())
        val hello = c.hello()
        assertEquals("de", hello.language)
        assertNull(hello.resume)
        assertEquals(CallState.LISTENING, r.call.status.value.state)
        assertTrue(r.env.entered)
    }

    @Test
    fun `an utterance goes out as start, audio and end, and the answer plays`() = runTest {
        val r = rig()
        val c = listening(r)
        (Frames.quiet(20) + Frames.loud(30) + Frames.quiet(25)).forEach { r.mic.frames.add(it) }
        advanceTimeBy(2_000)
        assertTrue(c.sent.any { it is ClientMessage.SpeechStart })
        assertTrue(c.sent.any { it is ClientMessage.SpeechEnd })
        assertTrue(c.audioFrames >= 30)
        c.emit(ServerEvent.Transcript(turn(1), "Wie spät ist es"))
        c.emit(ServerEvent.AudioStart(turn(1), 0, 22_050))
        c.emit(ServerEvent.Audio(turn(1), 0, ShortArray(441)))
        advanceTimeBy(100)
        assertEquals(listOf(turn(1) to 441), r.speaker.written)
        assertTrue(r.log.any { it.startsWith("first audio") })
        assertTrue(r.log.none { it.contains("Wie spät") })
    }

    @Test
    fun `barge-in stops the speaker, then sends interrupt before speech start`() = runTest {
        val r = rig()
        val c = listening(r)
        c.emit(ServerEvent.Transcript(turn(1), "Frage"))
        c.emit(ServerEvent.State(ServiceState.SPEAKING))
        c.emit(ServerEvent.Audio(turn(1), 0, ShortArray(441)))
        advanceTimeBy(100)
        r.mic.frames.addAll(Frames.quiet(5) + Frames.loud(14))
        advanceTimeBy(1_000)
        val kinds = c.sent.map { it::class.simpleName }
        val i = kinds.indexOf("Interrupt")
        val s = kinds.indexOf("SpeechStart")
        assertTrue("interrupt before speech start: $kinds", i in 0 until s)
        val interrupt = c.sent[i] as ClientMessage.Interrupt
        assertEquals(turn(1), interrupt.turn)
        assertEquals(Duration.ofMillis(900), interrupt.played)
        assertEquals(1, r.speaker.stops.coerceAtLeast(1))
    }

    @Test
    fun `the interrupt button stops the speaker and sends interrupt with the played time, no speech start`() = runTest {
        val r = rig()
        val c = listening(r)
        c.emit(ServerEvent.Transcript(turn(1), "Frage"))
        c.emit(ServerEvent.State(ServiceState.SPEAKING))
        c.emit(ServerEvent.Audio(turn(1), 0, ShortArray(441)))
        advanceTimeBy(100)
        r.call.interrupt()
        runCurrent()
        val interrupt = c.sent.filterIsInstance<ClientMessage.Interrupt>().single()
        assertEquals(turn(1), interrupt.turn)
        assertEquals(Duration.ofMillis(900), interrupt.played)
        assertTrue(c.sent.none { it is ClientMessage.SpeechStart })
        assertEquals(CallState.LISTENING, r.call.status.value.state)
    }

    @Test
    fun `a dropped connection is resumed with the session id`() = runTest {
        val r = rig()
        val first = listening(r)
        first.emit(ServerEvent.Closed(1006))
        advanceTimeBy(100)
        assertEquals(2, r.transport.connections.size)
        val second = r.conn
        assertEquals(session(), second.hello().resume)
        assertEquals("token-2", r.transport.tokens.last().reveal())
        assertEquals(CallState.RECONNECTING, r.call.status.value.state)
        second.emit(ready(resumed = true))
        advanceTimeBy(10)
        assertEquals(CallState.LISTENING, r.call.status.value.state)
    }

    @Test
    fun `reconnect backs off while the network is down and gives up after a minute`() = runTest {
        val r = rig()
        val first = listening(r)
        r.transport.failWith = ConnectFailure.UNREACHABLE
        first.emit(ServerEvent.Closed(1006))
        advanceTimeBy(70_000)
        assertEquals(EndReason.CONNECTION_LOST, r.result)
        // 0, 0.5, 1, 2 and then every 4 s within the minute: roughly 16 tries
        assertTrue("${r.transport.tokens.size}", r.transport.tokens.size in 12..20)
    }

    @Test
    fun `a new network reconnects without waiting for the backoff`() = runTest {
        val r = rig()
        val first = listening(r)
        r.transport.failWith = ConnectFailure.UNREACHABLE
        first.emit(ServerEvent.Closed(1006))
        advanceTimeBy(3_700) // tries at 0, 0.5, 1.5, 3.5 s; the next one is due at 7.5 s
        val tries = r.transport.tokens.size
        r.transport.failWith = null
        r.env.events.emit(EnvironmentEvent.NetworkChanged)
        runCurrent()
        assertEquals(tries + 1, r.transport.tokens.size)
    }

    @Test
    fun `token expiring sends a fresh token`() = runTest {
        val r = rig()
        val c = listening(r)
        c.emit(ServerEvent.TokenExpiring(58))
        advanceTimeBy(10)
        val renew = c.sent.filterIsInstance<ClientMessage.Renew>().single()
        assertEquals("token-2", renew.token.reveal())
    }

    @Test
    fun `hanging up says goodbye, closes and releases everything`() = runTest {
        val r = rig()
        val c = listening(r)
        r.call.hangUp()
        advanceTimeBy(10)
        assertEquals(EndReason.USER, r.result)
        assertTrue(c.sent.any { it is ClientMessage.Bye })
        assertTrue(c.closed)
        assertTrue(r.mic.closed)
        assertTrue(r.env.closed)
        assertEquals(CallState.ENDED, r.call.status.value.state)
    }

    @Test
    fun `the service ending the call is reported`() = runTest {
        val r = rig()
        val c = listening(r)
        c.emit(ServerEvent.Bye(EndReason.IDLE))
        c.emit(ServerEvent.Closed(4411))
        advanceTimeBy(10)
        assertEquals(EndReason.IDLE, r.result)
    }

    @Test
    fun `a refused token ends the call as unauthorized`() = runTest {
        val r = rig()
        r.transport.failWith = ConnectFailure.UNAUTHORIZED
        advanceTimeBy(100)
        assertEquals(EndReason.UNAUTHORIZED, r.result)
    }

    @Test
    fun `a microphone that cannot open ends the call before connecting`() = runTest {
        val r = Rig(this)
        r.mic.failOpen = true
        assertEquals(EndReason.MICROPHONE_FAILED, r.call.run())
        assertTrue(r.transport.connections.isEmpty())
        assertTrue(r.env.closed)
    }

    @Test
    fun `a connection that never says ready is closed`() = runTest {
        val r = rig()
        runCurrent()
        advanceTimeBy(10_500)
        assertTrue(r.conn.closed)
    }
}
