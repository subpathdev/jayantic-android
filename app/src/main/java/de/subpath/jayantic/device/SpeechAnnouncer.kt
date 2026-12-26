package de.subpath.jayantic.device

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import de.subpath.jayantic.R
import de.subpath.jayantic.voice.Announcer
import de.subpath.jayantic.voice.Cue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Says notices with the phone's own text-to-speech engine, which works while the home server
 * sleeps. Speaks in the app's language, as assistant speech (so in the car with Android Auto).
 * A notice is optional: without an engine or a voice for the language it stays silent.
 */
fun newSpeechAnnouncer(context: Context): Announcer = SpeechAnnouncer(context.applicationContext)

/** True if [result] of `setLanguage` means the engine can speak that language. */
internal fun languageUsable(result: Int): Boolean =
    result == TextToSpeech.LANG_AVAILABLE ||
        result == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
        result == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE

private class SpeechAnnouncer(private val context: Context) : Announcer {
    /**
     * Starts an engine for this notice and shuts it down afterwards: notices are rare, and an
     * engine kept around would hold a service connection for the life of the process.
     */
    override suspend fun announce(cue: Cue) {
        val tts = start() ?: return
        try {
            speak(tts, context.getString(textOf(cue)))
        } finally {
            tts.shutdown()
        }
    }

    private fun textOf(cue: Cue): Int = when (cue) {
        Cue.WAKING_UP -> R.string.cue_waking_up
    }

    /** Returns a ready engine that speaks the app's language, or null. */
    private suspend fun start(): TextToSpeech? {
        val ready = CompletableDeferred<Boolean>()
        val tts = withContext(Dispatchers.Main) {
            TextToSpeech(context) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
        }
        val usable = try {
            ready.await() && languageUsable(tts.setLanguage(context.resources.configuration.locales[0]))
        } catch (e: Throwable) {
            tts.shutdown()
            throw e
        }
        if (!usable) {
            tts.shutdown()
            return null
        }
        tts.setAudioAttributes(ASSISTANT_SPEECH)
        return tts
    }

    private suspend fun speak(tts: TextToSpeech, text: String) = suspendCancellableCoroutine { cont ->
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                if (cont.isActive) cont.resume(Unit)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (cont.isActive) cont.resume(Unit)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (cont.isActive) cont.resume(Unit)
            }
        })
        cont.invokeOnCancellation { tts.stop() }
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "notice") != TextToSpeech.SUCCESS) {
            cont.resume(Unit)
        }
    }
}
