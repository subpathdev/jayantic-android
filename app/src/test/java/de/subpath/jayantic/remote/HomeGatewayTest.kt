package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.AudioClip
import de.subpath.jayantic.voice.Language
import de.subpath.jayantic.voice.SampleRate
import de.subpath.jayantic.voice.Sentence
import de.subpath.jayantic.voice.ServiceException
import de.subpath.jayantic.voice.Transcript
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The gateway adapters against a local HTTPS server that plays the home gateway. */
class HomeGatewayTest {
    private val test = GatewayTestServer()
    private val gateway = test.gateway()

    @After
    fun tearDown() = test.close()

    @Test
    fun `backend is ready when the model list answers`() = runBlocking {
        test.server.enqueue(MockResponse.Builder().body("""{"data":[]}""").build())
        gateway.backend.prepare()

        val request = test.server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/models", request.url.encodedPath)
        assertAuthorized(request)
    }

    @Test
    fun `error statuses become service errors with the gateway's reason`() {
        test.server.enqueue(MockResponse.Builder().code(401).body("""{"error": "invalid API key"}""").build())
        val e = assertThrows(ServiceException::class.java) { runBlocking { gateway.backend.prepare() } }
        assertEquals("""HTTP 401: {"error": "invalid API key"}""", e.message)
    }

    @Test
    fun `network errors become service errors`() {
        test.close()
        val e = assertThrows(ServiceException::class.java) { runBlocking { gateway.backend.prepare() } }
        assertTrue(e.message!!, e.message!!.startsWith("network: "))
    }

    @Test
    fun `paths go below the configured root`() = runBlocking {
        test.server.enqueue(MockResponse.Builder().body("{}").build())
        test.gateway("/gw/").backend.prepare()
        assertEquals("/gw/v1/models", test.server.takeRequest().url.encodedPath)
    }

    @Test
    fun `transcribes a WAV recording in the given language`() = runBlocking {
        test.server.enqueue(MockResponse.Builder().body("""{"text":" Wie hoch ist die Zugspitze? "}""").build())
        val recording = AudioClip(SampleRate.of(16_000), ShortArray(1_600) { 1_000 })

        val transcript = gateway.speechToText.transcribe(recording, Language.GERMAN)

        assertEquals("Wie hoch ist die Zugspitze?", transcript?.text)
        val request = test.server.takeRequest()
        assertEquals("/v1/audio/transcriptions", request.url.encodedPath)
        assertAuthorized(request)
        val body = request.body!!.utf8()
        assertTrue(request.headers["Content-Type"]!!.startsWith("multipart/form-data"))
        assertTrue(formField("model", "deepdml/faster-whisper-large-v3-turbo-ct2").containsMatchIn(body))
        assertTrue(formField("language", "de").containsMatchIn(body))
        assertTrue(formField("response_format", "json").containsMatchIn(body))
        assertTrue(body.contains("""filename="speech.wav""""))
        assertTrue(body.contains("RIFF"))
    }

    @Test
    fun `blank transcription means nothing was understood`() = runBlocking {
        test.server.enqueue(MockResponse.Builder().body("""{"text":"  "}""").build())
        assertNull(gateway.speechToText.transcribe(AudioClip(SampleRate.of(16_000), ShortArray(10)), Language.GERMAN))
    }

    @Test
    fun `unreadable transcription is a service error`() {
        test.server.enqueue(MockResponse.Builder().body("<html>proxy error</html>").build())
        assertThrows(ServiceException::class.java) {
            runBlocking { gateway.speechToText.transcribe(AudioClip(SampleRate.of(16_000), ShortArray(10)), Language.GERMAN) }
        }
    }

    @Test
    fun `synthesizes a sentence as WAV through voice-router`() = runBlocking {
        val wav = Wav.encode(AudioClip(SampleRate.of(22_050), shortArrayOf(1, -2, 3)))
        test.server.enqueue(MockResponse.Builder().body(Buffer().write(wav)).addHeader("Content-Type", "audio/wav").build())

        val clip = gateway.textToSpeech.synthesize(Sentence.parse("Hallo Jan.")!!)

        assertEquals(SampleRate.of(22_050), clip.sampleRate)
        assertEquals(listOf<Short>(1, -2, 3), clip.samples().toList())
        val request = test.server.takeRequest()
        assertEquals("/v1/audio/speech", request.url.encodedPath)
        assertAuthorized(request)
        val json = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("auto", json.string("model"))
        assertEquals("auto", json.string("voice"))
        assertEquals("Hallo Jan.", json.string("input"))
        assertEquals("wav", json.string("response_format"))
    }

    @Test
    fun `speech that isn't 16-bit mono WAV is a service error`() {
        test.server.enqueue(MockResponse.Builder().body("ID3 mp3 bytes").build())
        val e = assertThrows(ServiceException::class.java) {
            runBlocking { gateway.textToSpeech.synthesize(Sentence.parse("Hallo.")!!) }
        }
        assertEquals("unreadable speech: not a WAV file", e.message)
    }

    @Test
    fun `streams the answer without thinking`() = runBlocking {
        val stream = listOf(
            """data: {"choices":[{"index":0,"delta":{"role":"assistant","content":"Die"}}]}""",
            "",
            """data: {"choices":[{"index":0,"delta":{"content":" Zugspitze"}}]}""",
            ": keep-alive comment",
            """data: {"choices":[{"index":0,"delta":{}}]}""",
            """data: {"choices":[{"index":0,"delta":{"content":"."},"finish_reason":"stop"}]}""",
            "data: [DONE]",
            "",
        ).joinToString("\n")
        test.server.enqueue(MockResponse.Builder().body(stream).addHeader("Content-Type", "text/event-stream").build())

        val pieces = gateway.chatModel.answer("Antworte kurz.", Transcript.parse("Wie hoch?")!!).toList()

        assertEquals(listOf("Die", " Zugspitze", "."), pieces)
        val request = test.server.takeRequest()
        assertEquals("/v1/chat/completions", request.url.encodedPath)
        assertAuthorized(request)
        val json = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("gemma4:12b-it-q4_K_M", json.string("model"))
        assertEquals("true", json["stream"]!!.jsonPrimitive.content)
        assertEquals("none", json.string("reasoning_effort"))
        val messages = json["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("system", "user"), messages.map { it.string("role") })
        assertEquals(listOf("Antworte kurz.", "Wie hoch?"), messages.map { it.string("content") })
    }

    @Test
    fun `an error in the stream is a service error`() {
        val stream = """data: {"choices":[{"delta":{"content":"Die"}}]}""" + "\n" +
            """data: {"error":{"message":"model unloaded"}}""" + "\n"
        test.server.enqueue(MockResponse.Builder().body(stream).build())
        val e = assertThrows(ServiceException::class.java) {
            runBlocking { gateway.chatModel.answer("x", Transcript.parse("y")!!).toList() }
        }
        assertEquals("model: model unloaded", e.message)
    }

    @Test
    fun `a failed answer request is a service error`() {
        test.server.enqueue(MockResponse.Builder().code(504).body("upstream request timeout").build())
        val e = assertThrows(ServiceException::class.java) {
            runBlocking { gateway.chatModel.answer("x", Transcript.parse("y")!!).toList() }
        }
        assertEquals("HTTP 504: upstream request timeout", e.message)
    }

    @Test
    fun `preparing the model loads it through Ollama's native API`() = runBlocking {
        test.server.enqueue(MockResponse.Builder().body("""{"model":"gemma4:12b-it-q4_K_M","done":true}""").build())
        gateway.chatModel.prepare()

        val request = test.server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/generate", request.url.encodedPath)
        assertAuthorized(request)
        assertEquals("""{"model":"gemma4:12b-it-q4_K_M"}""", request.body!!.utf8())
    }

    @Test
    fun `an unconfigured gateway says so on every call`() {
        val unconfigured = newUnconfiguredGateway("not configured")
        val e = assertThrows(ServiceException::class.java) { runBlocking { unconfigured.backend.prepare() } }
        assertEquals("not configured", e.message)
        assertThrows(ServiceException::class.java) {
            runBlocking { unconfigured.chatModel.answer("x", Transcript.parse("y")!!).toList() }
        }
    }

    @Test
    fun `asks the token source for every request`() = runBlocking {
        var n = 0
        val tokens = object : TokenSource {
            override suspend fun token(): AccessToken = AccessToken.parse("token-${++n}")
        }
        val rotating = test.gateway(tokens = tokens)
        repeat(2) { test.server.enqueue(MockResponse.Builder().body("{}").build()) }
        rotating.backend.prepare()
        rotating.backend.prepare()
        assertEquals("Bearer token-1", test.server.takeRequest().headers["Authorization"])
        assertEquals("Bearer token-2", test.server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `a token source without a token fails the call`() {
        val tokens = object : TokenSource {
            override suspend fun token(): AccessToken = throw ServiceException("not signed in")
        }
        val e = assertThrows(ServiceException::class.java) { runBlocking { test.gateway(tokens = tokens).backend.prepare() } }
        assertEquals("not signed in", e.message)
        assertEquals(0, test.server.requestCount)
    }

    private fun assertAuthorized(request: RecordedRequest) =
        assertEquals("Bearer ${GatewayTestServer.KEY}", request.headers["Authorization"])

    /** The form field [name] with [value], whatever part headers come between. */
    private fun formField(name: String, value: String) =
        Regex("name=\"${Regex.escape(name)}\"(\r\n[^\r\n]+)*\r\n\r\n${Regex.escape(value)}\r\n")

    private fun JsonObject.string(key: String) = this[key]!!.jsonPrimitive.content
}
