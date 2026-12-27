package de.subpath.jayantic

import de.subpath.jayantic.auth.SessionState
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadinessTest {
    @Test
    fun `what may run for each login state`() {
        val both = Readiness(ask = true, call = true)
        val askOnly = Readiness(ask = true, call = false)
        val cases = listOf(
            Triple(SessionState.SignedIn(null), false, both),
            Triple(SessionState.SignedIn(null), true, both),
            Triple(SessionState.SignedOut(), false, Readiness.NONE),
            Triple(SessionState.SignedOut(), true, both),
            Triple(SessionState.SigningIn, false, Readiness.NONE),
            Triple(SessionState.SigningIn, true, askOnly),
            Triple(SessionState.RefreshFailed, false, Readiness.NONE),
            Triple(SessionState.RefreshFailed, true, askOnly),
        )
        for ((session, devKey, expected) in cases) {
            assertEquals("$session devKey=$devKey", expected, Readiness.of(session, devKey))
        }
    }
}
