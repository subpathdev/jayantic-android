package de.subpath.jayantic

import de.subpath.jayantic.auth.SessionState
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadinessTest {
    @Test
    fun `only a signed-in person may ask or call`() {
        assertEquals(Readiness(ask = true, call = true), Readiness.of(SessionState.SignedIn(null)))
        for (session in listOf(SessionState.SignedOut(), SessionState.SigningIn, SessionState.RefreshFailed)) {
            assertEquals("$session", Readiness.NONE, Readiness.of(session))
        }
    }
}
