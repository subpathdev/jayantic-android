package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.AudioClip
import de.subpath.jayantic.voice.Backend
import de.subpath.jayantic.voice.ChatModel
import de.subpath.jayantic.voice.Language
import de.subpath.jayantic.voice.Sentence
import de.subpath.jayantic.voice.SpeechToText
import de.subpath.jayantic.voice.TextToSpeech
import de.subpath.jayantic.voice.Transcript
import kotlinx.coroutines.flow.Flow

/**
 * The gateway at the address [address] names now, so a change in the settings applies without a
 * restart. A blank or invalid address gives a gateway that says so. [connect] builds the adapters
 * and is called again only when the address changes.
 */
fun newSwitchingGateway(address: () -> String, connect: (GatewayConfig) -> HomeGateway): HomeGateway =
    Switching(address, connect)

private class Switching(
    private val address: () -> String,
    private val connect: (GatewayConfig) -> HomeGateway,
) : HomeGateway {
    private var last: Pair<String, HomeGateway>? = null

    // One object per port: Backend and ChatModel both declare prepare().
    override val backend = object : Backend {
        override suspend fun prepare() = current().backend.prepare()
    }

    override val speechToText = object : SpeechToText {
        override suspend fun transcribe(recording: AudioClip, language: Language): Transcript? =
            current().speechToText.transcribe(recording, language)
    }

    override val chatModel = object : ChatModel {
        override suspend fun prepare() = current().chatModel.prepare()

        override fun answer(instructions: String, question: Transcript): Flow<String> =
            current().chatModel.answer(instructions, question)
    }

    override val textToSpeech = object : TextToSpeech {
        override suspend fun synthesize(sentence: Sentence): AudioClip = current().textToSpeech.synthesize(sentence)
    }

    @Synchronized
    private fun current(): HomeGateway {
        val now = address()
        last?.let { (built, gateway) -> if (built == now) return gateway }
        return build(now).also { last = now to it }
    }

    private fun build(url: String): HomeGateway {
        val config = try {
            GatewayConfig.parse(url)
        } catch (e: IllegalArgumentException) {
            return newUnconfiguredGateway("invalid gateway address: ${e.message}")
        }
        return config?.let(connect) ?: newUnconfiguredGateway("not configured")
    }
}
