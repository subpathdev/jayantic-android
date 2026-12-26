package de.subpath.jayantic.remote

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A model name as the gateway's services know it, e.g. `gemma4:12b-it-q4_K_M`. Never blank. */
@JvmInline
value class ModelName private constructor(val name: String) {
    override fun toString(): String = name

    companion object {
        fun parse(text: String): ModelName {
            require(text.isNotBlank() && text.trim() == text) { "model name must be non-blank without outer spaces" }
            return ModelName(text)
        }
    }
}

/** A voice name as the speech service knows it; `auto` lets voice-router pick per sentence. Never blank. */
@JvmInline
value class SpeechVoice private constructor(val name: String) {
    override fun toString(): String = name

    companion object {
        val AUTO = SpeechVoice("auto")

        fun parse(text: String): SpeechVoice {
            require(text.isNotBlank() && text.trim() == text) { "voice must be non-blank without outer spaces" }
            return SpeechVoice(text)
        }
    }
}

/** How much the model may think before it answers. The wire values are the gateway's. */
enum class ReasoningEffort(val wire: String) {
    /** No thinking: a spoken answer can't wait for it (gemma4 thinks by default). */
    NONE("none"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
}

/**
 * Where the home gateway is and which models to use. A plain settings record; [parse] checks it.
 *
 * @property baseUrl the gateway's OpenAI-compatible root, e.g. `https://ollama.example/`; `/v1/...` is appended.
 * @property speechVoice the voice for [speechModel].
 * @property reasoningEffort how much the chat model may think before it answers.
 */
class GatewayConfig(
    val baseUrl: HttpUrl,
    val chatModel: ModelName = ModelName.parse("gemma4:12b-it-q4_K_M"),
    val transcriptionModel: ModelName = ModelName.parse("deepdml/faster-whisper-large-v3-turbo-ct2"),
    val speechModel: ModelName = ModelName.parse("auto"),
    val speechVoice: SpeechVoice = SpeechVoice.AUTO,
    val reasoningEffort: ReasoningEffort = ReasoningEffort.NONE,
) {
    init {
        require(baseUrl.isHttps) { "the gateway must be reached over HTTPS" }
    }

    override fun toString(): String = "GatewayConfig(${baseUrl.host}, $chatModel)"

    companion object {
        /**
         * Builds the config from the local address. Returns null if it is blank:
         * the app is then not configured. Throws [IllegalArgumentException] for a malformed value.
         */
        fun parse(url: String): GatewayConfig? {
            if (url.isBlank()) return null
            val base = requireNotNull(url.trim().toHttpUrlOrNull()) { "gateway URL is not a URL" }
            return GatewayConfig(base)
        }
    }
}
