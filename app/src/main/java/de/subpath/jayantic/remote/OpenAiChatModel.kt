package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.ChatModel
import de.subpath.jayantic.voice.ServiceException
import de.subpath.jayantic.voice.Transcript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The model through the gateway: answers stream from `POST /v1/chat/completions` (server-sent
 * events), the preparation uses Ollama's native `POST /api/generate` without a prompt, which only
 * loads the model.
 */
internal class OpenAiChatModel(
    private val config: GatewayConfig,
    private val tokens: TokenSource,
    private val client: OkHttpClient,
) : ChatModel {
    override suspend fun prepare() {
        val request = Request.Builder()
            .url(config.baseUrl.resolve("api/generate")!!)
            .authorized(tokens)
            .post(wireJson.encodeToString(LoadRequest(config.chatModel.name)).toRequestBody(JSON))
            .build()
        client.send(request).close()
    }

    override fun answer(instructions: String, question: Transcript): Flow<String> = flow {
        val wire = ChatRequest(
            model = config.chatModel.name,
            messages = listOf(Message("system", instructions), Message("user", question.text)),
            stream = true,
            reasoningEffort = config.reasoningEffort.wire,
        )
        val request = Request.Builder()
            .url(config.baseUrl.resolve("v1/chat/completions")!!)
            .authorized(tokens)
            .header("Accept", "text/event-stream")
            .post(wireJson.encodeToString(wire).toRequestBody(JSON))
            .build()
        client.send(request).use { response ->
            val source = response.body.source()
            while (true) {
                val line = blocking { source.readUtf8Line() } ?: break
                if (!line.startsWith(DATA)) continue
                val data = line.removePrefix(DATA).trim()
                if (data == DONE) break
                val chunk = parse(data)
                chunk.error?.let { throw ServiceException("model: ${it.message}") }
                chunk.choices.firstOrNull()?.delta?.content?.takeIf { it.isNotEmpty() }?.let { emit(it) }
            }
        }
    }

    private fun parse(data: String): ChatChunk = try {
        wireJson.decodeFromString<ChatChunk>(data)
    } catch (e: SerializationException) {
        throw ServiceException("unreadable model stream", e)
    }

    @Serializable
    private class LoadRequest(val model: String)

    @Serializable
    private class ChatRequest(
        val model: String,
        val messages: List<Message>,
        val stream: Boolean,
        @SerialName("reasoning_effort") val reasoningEffort: String,
    )

    @Serializable
    private class Message(val role: String, val content: String)

    @Serializable
    private class ChatChunk(val choices: List<Choice> = emptyList(), val error: WireError? = null)

    @Serializable
    private class Choice(val delta: Delta? = null)

    @Serializable
    private class Delta(val content: String? = null)

    @Serializable
    private class WireError(val message: String = "error")

    private companion object {
        val JSON = "application/json".toMediaType()
        const val DATA = "data:"
        const val DONE = "[DONE]"
    }
}
