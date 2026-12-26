package de.subpath.jayantic.device

import android.speech.tts.TextToSpeech
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechAnnouncerTest {
    @Test
    fun `a language counts as usable only if the engine has its voice`() {
        assertTrue(languageUsable(TextToSpeech.LANG_AVAILABLE))
        assertTrue(languageUsable(TextToSpeech.LANG_COUNTRY_AVAILABLE))
        assertTrue(languageUsable(TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE))
        assertFalse(languageUsable(TextToSpeech.LANG_MISSING_DATA))
        assertFalse(languageUsable(TextToSpeech.LANG_NOT_SUPPORTED))
    }
}
