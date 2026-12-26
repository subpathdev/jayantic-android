package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.AudioClip
import de.subpath.jayantic.voice.Language
import de.subpath.jayantic.voice.ServiceException
import de.subpath.jayantic.voice.SpeechToText
import de.subpath.jayantic.voice.Transcript
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** `POST /v1/audio/transcriptions` (speaches, Whisper) with the recording as WAV. */
internal class OpenAiSpeechToText(
    private val config: GatewayConfig,
    private val tokens: TokenSource,
    private val client: OkHttpClient,
) : SpeechToText {
    override suspend fun transcribe(recording: AudioClip, language: Language): Transcript? {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "speech.wav", Wav.encode(recording).toRequestBody(WAV))
            .addFormDataPart("model", config.transcriptionModel.name)
            .addFormDataPart("language", language.code)
            .addFormDataPart("response_format", "json")
            .build()
        val request = Request.Builder()
            .url(config.baseUrl.resolve("v1/audio/transcriptions")!!)
            .authorized(tokens)
            .post(body)
            .build()
        val text = client.send(request).use { response -> blocking { response.body.string() } }
        val wire = try {
            wireJson.decodeFromString<TranscriptionResponse>(text)
        } catch (e: SerializationException) {
            throw ServiceException("unreadable transcription", e)
        }
        return Transcript.parse(wire.text)
    }

    @Serializable
    private class TranscriptionResponse(val text: String)

    private companion object {
        val WAV = "audio/wav".toMediaType()
    }
}
