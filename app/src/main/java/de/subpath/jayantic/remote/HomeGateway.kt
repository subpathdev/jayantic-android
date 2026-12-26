package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.Backend
import de.subpath.jayantic.voice.ChatModel
import de.subpath.jayantic.voice.SpeechToText
import de.subpath.jayantic.voice.TextToSpeech
import okhttp3.OkHttpClient

/**
 * The home services behind the gateway, as the voice domain's ports. Everything goes to one
 * OpenAI-compatible root with one token source: the model (Ollama), speech-to-text (speaches) and
 * text-to-speech (voice-router, which picks the Piper voice per sentence).
 */
interface HomeGateway {
    val backend: Backend
    val speechToText: SpeechToText
    val chatModel: ChatModel
    val textToSpeech: TextToSpeech
}

/** Creates the gateway adapters on [client] (see [newGatewayHttpClient]). */
fun newHomeGateway(config: GatewayConfig, tokens: TokenSource, client: OkHttpClient): HomeGateway = Gateway(
    backend = GatewayBackend(config, tokens, client),
    speechToText = OpenAiSpeechToText(config, tokens, client),
    chatModel = OpenAiChatModel(config, tokens, client),
    textToSpeech = OpenAiTextToSpeech(config, tokens, client),
)

private class Gateway(
    override val backend: Backend,
    override val speechToText: SpeechToText,
    override val chatModel: ChatModel,
    override val textToSpeech: TextToSpeech,
) : HomeGateway
