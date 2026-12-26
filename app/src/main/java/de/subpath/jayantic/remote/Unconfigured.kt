package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.AudioClip
import de.subpath.jayantic.voice.ChatModel
import de.subpath.jayantic.voice.Backend
import de.subpath.jayantic.voice.Language
import de.subpath.jayantic.voice.Sentence
import de.subpath.jayantic.voice.ServiceException
import de.subpath.jayantic.voice.SpeechToText
import de.subpath.jayantic.voice.TextToSpeech
import de.subpath.jayantic.voice.Transcript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A gateway for a build without an address or key: every call fails with [reason], so a turn
 * ends as "server unreachable: not configured" instead of crashing.
 */
fun newUnconfiguredGateway(reason: String): HomeGateway = Unconfigured(reason)

private class Unconfigured(private val reason: String) :
    HomeGateway, Backend, SpeechToText, ChatModel, TextToSpeech {
    override val backend: Backend get() = this
    override val speechToText: SpeechToText get() = this
    override val chatModel: ChatModel get() = this
    override val textToSpeech: TextToSpeech get() = this

    override suspend fun prepare() = fail()

    override suspend fun transcribe(recording: AudioClip, language: Language): Transcript = fail()

    override fun answer(instructions: String, question: Transcript): Flow<String> = flow { fail() }

    override suspend fun synthesize(sentence: Sentence): AudioClip = fail()

    private fun fail(): Nothing = throw ServiceException(reason)
}
