package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.AudioClip
import de.subpath.jayantic.voice.Sentence
import de.subpath.jayantic.voice.ServiceException
import de.subpath.jayantic.voice.TextToSpeech
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * `POST /v1/audio/speech` through voice-router, which takes only model `auto`, picks the German
 * or English Piper voice per sentence and returns WAV.
 */
internal class OpenAiTextToSpeech(
    private val config: GatewayConfig,
    private val tokens: TokenSource,
    private val client: OkHttpClient,
) : TextToSpeech {
    override suspend fun synthesize(sentence: Sentence): AudioClip {
        val wire = SpeechRequest(
            model = config.speechModel.name,
            voice = config.speechVoice.name,
            input = sentence.text,
            responseFormat = "wav",
        )
        val request = Request.Builder()
            .url(config.baseUrl.resolve("v1/audio/speech")!!)
            .authorized(tokens)
            .post(wireJson.encodeToString(wire).toRequestBody(JSON))
            .build()
        val bytes = client.send(request).use { response -> blocking { response.body.bytes() } }
        return try {
            Wav.decode(bytes)
        } catch (e: IllegalArgumentException) {
            throw ServiceException("unreadable speech: ${e.message}", e)
        }
    }

    @Serializable
    private class SpeechRequest(
        val model: String,
        val voice: String,
        val input: String,
        @SerialName("response_format") val responseFormat: String,
    )

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
