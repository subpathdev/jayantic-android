package de.subpath.jayantic

import android.app.Application
import android.content.Context
import de.subpath.jayantic.device.newKeyguardLockState
import de.subpath.jayantic.voice.Announcer
import de.subpath.jayantic.voice.AudioClip
import de.subpath.jayantic.voice.AudioOutputException
import de.subpath.jayantic.voice.AudioPlayer
import de.subpath.jayantic.voice.Backend
import de.subpath.jayantic.voice.ChatModel
import de.subpath.jayantic.voice.Clock
import de.subpath.jayantic.voice.Cue
import de.subpath.jayantic.voice.Language
import de.subpath.jayantic.voice.ObservableTurnLog
import de.subpath.jayantic.voice.Playback
import de.subpath.jayantic.voice.Sentence
import de.subpath.jayantic.voice.ServiceException
import de.subpath.jayantic.voice.SpeechToText
import de.subpath.jayantic.voice.TextToSpeech
import de.subpath.jayantic.voice.Transcript
import de.subpath.jayantic.voice.TurnSettings
import de.subpath.jayantic.voice.VoicePorts
import de.subpath.jayantic.voice.VoiceTurn
import de.subpath.jayantic.voice.newInMemoryTurnLog
import de.subpath.jayantic.voice.newVoiceTurn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Instant

/** Logcat tag for turn results: `adb logcat -s JayanticVoice`. */
const val LOG_TAG = "JayanticVoice"

/** Wires the parts once per process. Transports get them through [Context.parts]. */
class JayanticApp : Application() {
    lateinit var parts: Parts
        private set

    override fun onCreate() {
        super.onCreate()
        val log = newInMemoryTurnLog(capacity = 20)
        val missing = MissingServices()
        parts = Parts(
            log = log,
            turn = newVoiceTurn(
                VoicePorts(
                    backend = missing,
                    speechToText = missing,
                    chatModel = missing,
                    textToSpeech = missing,
                    player = missing,
                    announcer = missing,
                    lockState = newKeyguardLockState(this),
                    log = log,
                    clock = Clock { Instant.now() },
                ),
                TurnSettings(),
                io = Dispatchers.IO,
            ),
        )
    }
}

/**
 * Stand-in for every service until the remote and device adapters land in the next changes:
 * a turn records, then ends as "backend unavailable".
 */
private class MissingServices :
    Backend, SpeechToText, ChatModel, TextToSpeech, AudioPlayer, Announcer {
    override suspend fun prepare() = fail()

    override suspend fun transcribe(recording: AudioClip, language: Language): Transcript = fail()

    override fun answer(instructions: String, question: Transcript): Flow<String> = flow { fail() }

    override suspend fun synthesize(sentence: Sentence): AudioClip = fail()

    override fun open(): Playback = throw AudioOutputException("not wired yet")

    override suspend fun announce(cue: Cue) = Unit

    private fun fail(): Nothing = throw ServiceException("not wired yet")
}

/** What the phone screen, the service and the car screen share. Plain holder, no rules. */
class Parts(
    val log: ObservableTurnLog,
    val turn: VoiceTurn,
)

val Context.parts: Parts
    get() = (applicationContext as JayanticApp).parts
