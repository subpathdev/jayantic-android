package de.subpath.jayantic.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class CallMachineTest {
    private val settings = CallSettings()
    private val machine = CallMachine(settings, newSpeechDetector(settings.detector))
    private var clock = 0L
    private val headset = Input.Audio(SignalProcessing(echoCancellation = true, noiseSuppression = true), Route.HEADSET)

    private fun now(): Instant = at(clock)

    private fun server(e: ServerEvent) = machine.handle(Input.Server(e, now()))

    private fun connect() {
        machine.handle(headset)
        machine.handle(Input.Begin(now()))
        server(ready())
    }

    /** Feeds frames 20 ms apart and returns all effects. */
    private fun mic(frames: List<ShortArray>, busy: Boolean = false): List<Effect> =
        frames.flatMap { clock += 20; machine.handle(Input.Mic(it, now(), busy)) }

    private inline fun <reified T : Effect> List<Effect>.all(): List<T> = filterIsInstance<T>()

    private fun List<Effect>.sent(): List<ClientMessage> = all<Effect.Send>().map { it.message }

    // --- lifecycle ---

    @Test
    fun `begin connects as a new call`() {
        val fx = machine.handle(Input.Begin(now()))
        val c = fx.all<Effect.Connect>().single()
        assertNull(c.resume)
        assertEquals(Duration.ZERO, c.after)
        assertEquals(CallState.CONNECTING, machine.status().state)
    }

    @Test
    fun `ready makes the call listen and starts the clock`() {
        connect()
        assertEquals(CallState.LISTENING, machine.status().state)
        assertNotNull(machine.status().startedAt)
    }

    @Test
    fun `speech is sent with its pre-roll and ended with the hangover`() {
        connect()
        mic(Frames.quiet(20))
        val start = mic(Frames.loud(5))
        assertTrue(start.sent().single() is ClientMessage.SpeechStart)
        assertEquals(21, start.all<Effect.SendAudio>().single().frames.size)
        assertEquals(CallState.HEARING, machine.status().state)
        mic(Frames.loud(20))
        val end = mic(Frames.quiet(25))
        val message = end.sent().single() as ClientMessage.SpeechEnd
        assertEquals(Duration.ofMillis(500), message.hangover)
        assertEquals(CallState.THINKING, machine.status().state)
    }

    @Test
    fun `speech that is too short is cancelled`() {
        connect()
        mic(Frames.quiet(20))
        mic(Frames.loud(6))
        val fx = mic(Frames.quiet(25))
        assertTrue(fx.sent().single() is ClientMessage.SpeechCancel)
        assertEquals(CallState.LISTENING, machine.status().state)
    }

    @Test
    fun `last word to first audio is measured`() {
        connect()
        mic(Frames.quiet(20) + Frames.loud(30) + Frames.quiet(25))
        clock += 800
        server(ServerEvent.Transcript(turn(1), "Hallo"))
        val fx = server(ServerEvent.Audio(turn(1), 0, ShortArray(441)))
        // the 500 ms of hangover plus the 800 ms until the audio arrived
        assertEquals(Duration.ofMillis(1_300), machine.status().firstAudio)
        assertEquals(1, fx.all<Effect.Play>().size)
        assertEquals("Hallo", machine.status().transcript)
    }

    @Test
    fun `reply sentences are joined for the screen`() {
        connect()
        server(ServerEvent.Transcript(turn(1), "Frage"))
        server(ServerEvent.ReplyText(turn(1), 0, "Eins."))
        server(ServerEvent.ReplyText(turn(1), 1, "Zwei."))
        assertEquals("Eins. Zwei.", machine.status().reply)
    }

    @Test
    fun `audio plays at the rate of its sentence`() {
        connect()
        server(ServerEvent.AudioStart(turn(1), 0, 24_000))
        val play = server(ServerEvent.Audio(turn(1), 0, ShortArray(10))).all<Effect.Play>().single()
        assertEquals(24_000, play.rate.hz)
    }

    // --- barge-in ---

    private fun speaking() {
        connect()
        mic(Frames.quiet(20) + Frames.loud(30) + Frames.quiet(25))
        server(ServerEvent.State(ServiceState.THINKING))
        server(ServerEvent.Transcript(turn(1), "Frage"))
        server(ServerEvent.State(ServiceState.SPEAKING))
        server(ServerEvent.Audio(turn(1), 0, ShortArray(441)))
    }

    @Test
    fun `speech while the assistant speaks stops playback first, then interrupts`() {
        speaking()
        val fx = mic(Frames.loud(12), busy = true)
        val order = fx.map { it::class.simpleName }
        assertEquals(listOf("Barge", "Send", "SendAudio"), order)
        assertEquals(turn(1), (fx.first() as Effect.Barge).turn)
        assertTrue(fx.sent().single() is ClientMessage.SpeechStart)
        assertEquals(CallState.INTERRUPTED, machine.status().state)
    }

    @Test
    fun `audio of the interrupted turn is dropped, the next turn plays`() {
        speaking()
        mic(Frames.loud(12), busy = true)
        assertTrue(server(ServerEvent.Audio(turn(1), 1, ShortArray(10))).isEmpty())
        server(ServerEvent.Transcript(turn(2), "Neu"))
        assertEquals(1, server(ServerEvent.Audio(turn(2), 0, ShortArray(10))).all<Effect.Play>().size)
    }

    @Test
    fun `a short noise while speaking does not interrupt`() {
        speaking()
        val fx = mic(Frames.loud(8) + Frames.quiet(5), busy = true)
        assertTrue(fx.isEmpty())
        assertEquals(CallState.SPEAKING, machine.status().state)
    }

    @Test
    fun `barge-in while thinking without a turn only starts the utterance`() {
        connect()
        mic(Frames.quiet(20) + Frames.loud(30) + Frames.quiet(25))
        server(ServerEvent.State(ServiceState.THINKING))
        val fx = mic(Frames.loud(12), busy = true)
        assertNull((fx.first() as Effect.Barge).turn)
        assertTrue(fx.sent().single() is ClientMessage.SpeechStart)
    }

    @Test
    fun `late answer of a turn interrupted before it was named is dropped until it is cancelled`() {
        connect()
        mic(Frames.quiet(20) + Frames.loud(30) + Frames.quiet(25))
        server(ServerEvent.State(ServiceState.THINKING))
        mic(Frames.loud(12), busy = true) // barge-in while the question is still being transcribed
        assertTrue(server(ServerEvent.Transcript(turn(1), "alt")).isEmpty())
        assertTrue(server(ServerEvent.Audio(turn(1), 0, ShortArray(10))).isEmpty())
        assertNull(machine.status().transcript)
        server(ServerEvent.TurnCancelled(turn(1)))
        server(ServerEvent.Transcript(turn(2), "neu"))
        assertEquals(1, server(ServerEvent.Audio(turn(2), 0, ShortArray(10))).all<Effect.Play>().size)
    }

    @Test
    fun `the new utterance ending lets the next turn through even if no cancel arrived`() {
        connect()
        mic(Frames.quiet(20) + Frames.loud(30) + Frames.quiet(25))
        server(ServerEvent.State(ServiceState.THINKING))
        mic(Frames.loud(12), busy = true)
        mic(Frames.loud(20) + Frames.quiet(25))
        server(ServerEvent.Transcript(turn(1), "neu"))
        assertEquals(1, server(ServerEvent.Audio(turn(1), 0, ShortArray(10))).all<Effect.Play>().size)
    }

    @Test
    fun `without echo cancellation and without a headset the microphone is ignored while speaking`() {
        machine.handle(Input.Audio(SignalProcessing(false, false), Route.SPEAKERPHONE))
        machine.handle(Input.Begin(now()))
        server(ready())
        server(ServerEvent.State(ServiceState.SPEAKING))
        assertTrue(mic(Frames.loud(40), busy = true).isEmpty())
    }

    @Test
    fun `a headset allows barge-in even without echo cancellation`() {
        machine.handle(Input.Audio(SignalProcessing(false, false), Route.HEADSET))
        machine.handle(Input.Begin(now()))
        server(ready())
        server(ServerEvent.State(ServiceState.SPEAKING))
        assertTrue(mic(Frames.loud(12), busy = true).any { it is Effect.Barge })
    }

    @Test
    fun `the car with echo cancellation allows barge-in`() {
        machine.handle(Input.Audio(SignalProcessing(echoCancellation = true, noiseSuppression = true), Route.CAR))
        machine.handle(Input.Begin(now()))
        server(ready())
        server(ServerEvent.State(ServiceState.SPEAKING))
        assertTrue(mic(Frames.loud(12), busy = true).any { it is Effect.Barge })
    }

    @Test
    fun `the car is not a headset, so without echo cancellation it falls back to half duplex`() {
        machine.handle(Input.Audio(SignalProcessing(false, false), Route.CAR))
        machine.handle(Input.Begin(now()))
        server(ready())
        server(ServerEvent.State(ServiceState.SPEAKING))
        assertTrue(mic(Frames.loud(40), busy = true).isEmpty())
    }

    @Test
    fun `the interrupt button stops the answer and goes back to listening without speech`() {
        speaking()
        val fx = machine.handle(Input.Interrupt)
        assertEquals(turn(1), (fx.first() as Effect.Barge).turn)
        assertTrue(fx.sent().isEmpty()) // the interrupt message is sent by the barge itself
        assertEquals(CallState.LISTENING, machine.status().state)
        assertTrue(server(ServerEvent.Audio(turn(1), 1, ShortArray(10))).isEmpty())
        server(ServerEvent.Transcript(turn(2), "Neu"))
        assertEquals(1, server(ServerEvent.Audio(turn(2), 0, ShortArray(10))).all<Effect.Play>().size)
    }

    @Test
    fun `the interrupt button does nothing while no answer plays`() {
        connect()
        assertTrue(machine.handle(Input.Interrupt).isEmpty())
        assertEquals(CallState.LISTENING, machine.status().state)
    }

    @Test
    fun `the interrupt button twice interrupts once`() {
        speaking()
        assertEquals(2, machine.handle(Input.Interrupt).size)
        assertTrue(machine.handle(Input.Interrupt).isEmpty())
    }

    @Test
    fun `a cancelled turn flushes playback`() {
        speaking()
        val fx = server(ServerEvent.TurnCancelled(turn(1)))
        assertTrue(fx.single() is Effect.Barge)
        assertTrue(server(ServerEvent.Audio(turn(1), 1, ShortArray(10))).isEmpty())
    }

    // --- token renewal ---

    @Test
    fun `token expiring asks for a renewal at once`() {
        connect()
        val fx = server(ServerEvent.TokenExpiring(58))
        assertEquals(Duration.ZERO, fx.all<Effect.Renew>().single().after)
    }

    @Test
    fun `a refused renewal is retried three times, then given up`() {
        connect()
        val bad = ServerEvent.Failure(ServiceErrorCode.TOKEN_INVALID, fatal = false)
        repeat(3) { assertEquals(Duration.ofSeconds(3), server(bad).all<Effect.Renew>().single().after) }
        assertTrue(server(bad).all<Effect.Renew>().isEmpty())
    }

    @Test
    fun `an accepted renewal resets the retries`() {
        connect()
        val bad = ServerEvent.Failure(ServiceErrorCode.TOKEN_INVALID, fatal = false)
        repeat(3) { server(bad) }
        server(ServerEvent.TokenOk)
        assertEquals(1, server(bad).all<Effect.Renew>().size)
    }

    // --- close codes ---

    @Test
    fun `close codes map to actions`() {
        val table = listOf(
            1000 to EndReason.SERVICE_ENDED, 4403 to EndReason.NOT_ALLOWED, 4409 to EndReason.REPLACED,
            4410 to EndReason.MAX_DURATION, 4411 to EndReason.IDLE, 4400 to EndReason.PROTOCOL_ERROR,
            4429 to EndReason.PROTOCOL_ERROR, 4503 to EndReason.BUSY,
        )
        for ((code, reason) in table) {
            assertEquals("$code", reason, (closeAction(code, null) as CloseAction.End).reason)
        }
        for (code in listOf(1001, 1006, 4401, 4408, 4500, 1011)) {
            assertEquals("$code", CloseAction.Resume, closeAction(code, null))
        }
        assertEquals(CloseAction.Restart, closeAction(4404, null))
    }

    @Test
    fun `a normal close takes the reason of the goodbye`() {
        assertEquals(EndReason.IDLE, (closeAction(1000, EndReason.IDLE) as CloseAction.End).reason)
    }

    @Test
    fun `the service ending the call finishes it with the close reason`() {
        connect()
        server(ServerEvent.Bye(EndReason.MAX_DURATION))
        val fx = server(ServerEvent.Closed(4410))
        assertEquals(EndReason.MAX_DURATION, fx.all<Effect.Finish>().single().reason)
        assertEquals(CallState.ENDED, machine.status().state)
    }

    // --- reconnect ---

    @Test
    fun `a lost connection resumes with the session id, backing off`() {
        connect()
        val first = server(ServerEvent.Closed(1006))
        val c = first.all<Effect.Connect>().single()
        assertEquals(session(), c.resume)
        assertEquals(Duration.ZERO, c.after)
        assertEquals(CallState.RECONNECTING, machine.status().state)
        val delays = (1..6).map {
            clock += 1_000
            machine.handle(Input.ConnectFailed(ConnectFailure.UNREACHABLE, now())).all<Effect.Connect>().single().after.toMillis()
        }
        assertEquals(listOf(500L, 1_000, 2_000, 4_000, 4_000, 4_000), delays)
    }

    @Test
    fun `reconnecting gives up after the resume window`() {
        connect()
        server(ServerEvent.Closed(1006))
        clock += 61_000
        val fx = machine.handle(Input.ConnectFailed(ConnectFailure.UNREACHABLE, now()))
        assertEquals(EndReason.CONNECTION_LOST, fx.all<Effect.Finish>().single().reason)
    }

    @Test
    fun `a resumed call goes on listening and drops the cut-off answer`() {
        speaking()
        val fx = server(ServerEvent.Closed(1006))
        assertTrue(fx.any { it is Effect.Barge })
        server(ready(resumed = true))
        assertEquals(CallState.LISTENING, machine.status().state)
        assertNull(machine.status().notice)
        assertTrue(server(ServerEvent.Audio(turn(1), 1, ShortArray(10))).isEmpty())
    }

    @Test
    fun `an unknown session starts a new call and says so`() {
        connect()
        val c = server(ServerEvent.Closed(4404)).all<Effect.Connect>().single()
        assertNull(c.resume)
        server(ready(resumed = false, id = "fedcba9876543210"))
        assertEquals(Notice.SESSION_RESTARTED, machine.status().notice)
    }

    @Test
    fun `the network coming back reconnects at once`() {
        connect()
        server(ServerEvent.Closed(1006))
        machine.handle(Input.ConnectFailed(ConnectFailure.UNREACHABLE, now()))
        val c = machine.handle(Input.Environment(EnvironmentEvent.NetworkChanged, now())).all<Effect.Connect>().single()
        assertEquals(Duration.ZERO, c.after)
        assertEquals(session(), c.resume)
    }

    @Test
    fun `a token the service keeps refusing ends the call`() {
        connect()
        server(ServerEvent.Closed(4401)).all<Effect.Connect>().single()
        val fx = server(ServerEvent.Closed(4401))
        assertEquals(EndReason.TOKEN_EXPIRED, fx.all<Effect.Finish>().single().reason)
    }

    // --- first connect and endings ---

    @Test
    fun `the first connect failing ends the call`() {
        machine.handle(Input.Begin(now()))
        val fx = machine.handle(Input.ConnectFailed(ConnectFailure.UNREACHABLE, now()))
        assertEquals(EndReason.CONNECT_FAILED, fx.all<Effect.Finish>().single().reason)
    }

    @Test
    fun `a connection closing before ready is a failed connect`() {
        machine.handle(Input.Begin(now()))
        val fx = server(ServerEvent.Closed(1006))
        assertEquals(EndReason.CONNECT_FAILED, fx.all<Effect.Finish>().single().reason)
    }

    @Test
    fun `refused connections end with their reason`() {
        val table = mapOf(
            ConnectFailure.UNAUTHORIZED to EndReason.UNAUTHORIZED, ConnectFailure.NOT_ALLOWED to EndReason.NOT_ALLOWED,
            ConnectFailure.BUSY to EndReason.BUSY, ConnectFailure.PROTOCOL to EndReason.PROTOCOL_ERROR,
        )
        for ((failure, reason) in table) {
            val m = CallMachine(settings, newSpeechDetector())
            m.handle(Input.Begin(now()))
            val fx = m.handle(Input.ConnectFailed(failure, now()))
            assertEquals(reason, fx.all<Effect.Finish>().single().reason)
        }
    }

    @Test
    fun `hanging up says goodbye and stops playback`() {
        speaking()
        val fx = machine.handle(Input.HangUp)
        assertTrue(fx.sent().single() is ClientMessage.Bye)
        assertTrue(fx.any { it is Effect.Barge })
        assertEquals(EndReason.USER, fx.all<Effect.Finish>().single().reason)
        assertTrue(machine.handle(Input.HangUp).isEmpty())
    }

    // --- phone, focus, route ---

    @Test
    fun `a ringing phone pauses the call, stops playback and ignores the microphone`() {
        speaking()
        val fx = machine.handle(Input.Environment(EnvironmentEvent.PhoneRinging, now()))
        assertEquals(turn(1), (fx.first() as Effect.Barge).turn)
        assertEquals(Notice.PAUSED, machine.status().notice)
        assertTrue(mic(Frames.loud(30)).isEmpty())
        assertTrue(server(ServerEvent.Audio(turn(1), 1, ShortArray(10))).isEmpty())
        machine.handle(Input.Environment(EnvironmentEvent.FocusGained, now()))
        assertNull(machine.status().notice)
        assertTrue(mic(Frames.quiet(20) + Frames.loud(12), busy = true).any { it is Effect.Send })
    }

    @Test
    fun `a running phone call or a lost focus ends the call`() {
        for ((event, reason) in listOf(
            EnvironmentEvent.PhoneCallActive to EndReason.PHONE_CALL,
            EnvironmentEvent.FocusLost to EndReason.FOCUS_LOST,
        )) {
            val m = CallMachine(settings, newSpeechDetector())
            m.handle(Input.Begin(now()))
            val fx = m.handle(Input.Environment(event, now()))
            assertEquals(reason, fx.all<Effect.Finish>().single().reason)
        }
    }

    @Test
    fun `unplugging the headset without echo cancellation turns barge-in off`() {
        machine.handle(Input.Audio(SignalProcessing(false, false), Route.HEADSET))
        machine.handle(Input.Begin(now()))
        server(ready())
        machine.handle(Input.Environment(EnvironmentEvent.RouteChanged(Route.SPEAKERPHONE), now()))
        server(ServerEvent.State(ServiceState.SPEAKING))
        assertTrue(mic(Frames.loud(40), busy = true).isEmpty())
        assertEquals(Route.SPEAKERPHONE, machine.status().route)
    }

    @Test
    fun `a failed microphone ends the call`() {
        connect()
        val fx = machine.handle(Input.AudioFailed(EndReason.MICROPHONE_FAILED))
        assertEquals(EndReason.MICROPHONE_FAILED, fx.all<Effect.Finish>().single().reason)
    }
}
