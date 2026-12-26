package de.subpath.jayantic.remote

import de.subpath.jayantic.call.CallConnectException
import de.subpath.jayantic.call.CallToken
import de.subpath.jayantic.call.ClientMessage
import de.subpath.jayantic.call.ConnectFailure
import de.subpath.jayantic.call.EndReason
import de.subpath.jayantic.call.ServerEvent
import de.subpath.jayantic.call.ServiceState
import de.subpath.jayantic.call.SessionId
import de.subpath.jayantic.call.TurnId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Duration
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The WebSocket transport against a real local server that speaks the call protocol's frames. */
class CallTransportTest {
    private val server = MockWebServer().apply { start() }
    private val token = CallToken.parse("secret-token-1")

    /** What the service side saw, and a handle to talk back. */
    private class ServerSide : WebSocketListener() {
        val texts = LinkedBlockingQueue<String>()
        val binaries = LinkedBlockingQueue<ByteString>()
        @Volatile var socket: WebSocket? = null

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            texts.add(text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            binaries.add(bytes)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }
    }

    @After
    fun stop() = server.close()

    private fun transport() = newOkHttpCallTransport(
        requireNotNull(CallConfig.parse("ws://${server.hostName}:${server.port}/voice/v1/call", allowCleartext = true)),
        newCallHttpClient(),
    )

    private fun upgrade(side: ServerSide) {
        server.enqueue(MockResponse.Builder().webSocketUpgrade(side).build())
    }

    @Test
    fun `the upgrade carries the token and the subprotocol and offers no compression`() = runBlocking {
        val side = ServerSide()
        upgrade(side)
        transport().connect(token).close()
        val request = server.takeRequest()
        assertEquals("/voice/v1/call", request.url.encodedPath)
        assertEquals("Bearer secret-token-1", request.headers["Authorization"])
        assertEquals("jayantic.call.v1", request.headers["Sec-WebSocket-Protocol"])
        assertNull(request.headers["Sec-WebSocket-Extensions"])
        assertTrue(request.url.query.isNullOrEmpty())
    }

    @Test
    fun `hello and the other messages go out in the protocol's JSON`() = runBlocking {
        val side = ServerSide()
        upgrade(side)
        val conn = transport().connect(token)
        val session = SessionId.parse("abc123")
        conn.send(ClientMessage.Hello("android", "0.1", "de", null, session, TurnId.of(3)))
        conn.send(ClientMessage.Interrupt(TurnId.of(4), Duration.ofMillis(2350)))
        conn.send(ClientMessage.SpeechEnd(125_000, Duration.ofMillis(500)))
        conn.send(ClientMessage.Renew(CallToken.parse("fresh")))
        val hello = side.texts.poll(5, TimeUnit.SECONDS)!!
        assertTrue(hello, hello.contains(""""type":"hello"""") && hello.contains(""""v":1""") &&
            hello.contains(""""session_id":"abc123"""") && hello.contains(""""last_turn_id":3""") &&
            hello.contains(""""rate":16000""") && hello.contains(""""codec":"pcm_s16le""""))
        assertEquals("""{"type":"interrupt","turn_id":4,"played_ms":2350}""", side.texts.poll(5, TimeUnit.SECONDS))
        assertEquals("""{"type":"speech.end","t_ms":125000,"hangover_ms":500}""", side.texts.poll(5, TimeUnit.SECONDS))
        assertEquals("""{"type":"token","access_token":"fresh"}""", side.texts.poll(5, TimeUnit.SECONDS))
        conn.close()
    }

    @Test
    fun `microphone audio is a binary message with the 7 byte header`() = runBlocking {
        val side = ServerSide()
        upgrade(side)
        val conn = transport().connect(token)
        conn.sendAudio(shortArrayOf(1, -2, 0x1234))
        val bytes = side.binaries.poll(5, TimeUnit.SECONDS)!!.toByteArray()
        assertEquals(listOf<Byte>(1, 0, 0, 0, 0, 0, 0, 1, 0, -2, -1, 0x34, 0x12), bytes.toList())
        conn.close()
    }

    @Test
    fun `the service's messages become domain events`() = runBlocking {
        val side = ServerSide()
        upgrade(side)
        val conn = transport().connect(token)
        withTimeout(5_000) { while (side.socket == null) kotlinx.coroutines.delay(10) }
        val ws = side.socket!!
        ws.send("""{"type":"ready","session_id":"3f2a","resumed":true,"last_turn_id":2,"audio_out":{"codec":"pcm_s16le","rate":22050},"limits":{"max_call_s":1800,"resume_window_s":60},"token_expires_in_s":600,"extra":1}""")
        ws.send("""{"type":"state","state":"speaking"}""")
        ws.send("""{"type":"somethingnew","x":1}""")
        ws.send("""{"type":"audio.start","turn_id":4,"sentence":0,"rate":24000,"duration_ms":2150}""")
        // turn 4, sentence 1, two samples 1 and -1
        ws.send(byteArrayOf(2, 0, 0, 0, 4, 0, 1, 1, 0, -1, -1).toByteString())
        ws.send("""{"type":"bye","reason":"idle"}""")
        ws.close(4411, "idle")
        val events = withTimeout(5_000) { conn.events.take(6).toList() }
        val ready = events[0] as ServerEvent.Ready
        assertEquals(SessionId.parse("3f2a"), ready.session)
        assertTrue(ready.resumed)
        assertEquals(TurnId.of(2), ready.lastTurn)
        assertEquals(Duration.ofMinutes(30), ready.maxCall)
        assertEquals(ServiceState.SPEAKING, (events[1] as ServerEvent.State).state)
        val start = events[2] as ServerEvent.AudioStart
        assertEquals(24_000, start.rate)
        val audio = events[3] as ServerEvent.Audio
        assertEquals(TurnId.of(4), audio.turn)
        assertEquals(1, audio.sentence)
        assertEquals(listOf<Short>(1, -1), audio.samples.toList())
        assertEquals(EndReason.IDLE, (events[4] as ServerEvent.Bye).reason)
        assertEquals(4411, (events[5] as ServerEvent.Closed).code)
        conn.close()
    }

    @Test
    fun `a connection that breaks without a close frame ends with 1006`() = runBlocking {
        val side = ServerSide()
        upgrade(side)
        val conn = transport().connect(token)
        withTimeout(5_000) { while (side.socket == null) kotlinx.coroutines.delay(10) }
        server.close() // the sockets are cut, no close frame
        val last = withTimeout(10_000) { conn.events.first() }
        assertEquals(1006, (last as ServerEvent.Closed).code)
    }

    @Test
    fun `refused upgrades are told apart by their status`() {
        val table = mapOf(
            401 to ConnectFailure.UNAUTHORIZED, 403 to ConnectFailure.NOT_ALLOWED, 400 to ConnectFailure.PROTOCOL,
            503 to ConnectFailure.BUSY, 502 to ConnectFailure.UNREACHABLE,
        )
        for ((status, failure) in table) {
            server.enqueue(MockResponse.Builder().code(status).build())
            try {
                runBlocking { transport().connect(token) }
                fail("$status should be refused")
            } catch (e: CallConnectException) {
                assertEquals("$status", failure, e.failure)
                assertTrue(e.message!!.none { false } && !e.message!!.contains("secret-token"))
            }
        }
    }

    @Test
    fun `a server that is not there is unreachable`() {
        val t = transport()
        server.close()
        try {
            runBlocking { t.connect(token) }
            fail("should not connect")
        } catch (e: CallConnectException) {
            assertEquals(ConnectFailure.UNREACHABLE, e.failure)
        }
    }
}
