package de.subpath.jayantic.remote

import de.subpath.jayantic.auth.Auth
import de.subpath.jayantic.auth.AuthException
import de.subpath.jayantic.auth.BearerToken
import de.subpath.jayantic.auth.SessionState
import de.subpath.jayantic.auth.SignInResult
import de.subpath.jayantic.voice.ServiceException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

private class FakeAuth(initial: SessionState, var next: () -> BearerToken) : Auth {
    override val state: MutableStateFlow<SessionState> = MutableStateFlow(initial)
    override suspend fun signIn(): SignInResult = error("unused")
    override suspend fun signOut() = error("unused")
    override suspend fun accessToken(): BearerToken = next()
}

class SessionTokenSourceTest {
    @Test
    fun `a signed-in person gets the user token`() = runTest {
        val auth = FakeAuth(SessionState.SignedIn(null)) { BearerToken.parse("user-token") }
        assertEquals(AccessToken.parse("user-token"), newSessionTokenSource(auth).token())
    }

    @Test
    fun `nobody signed in is a service error`() = runTest {
        val auth = FakeAuth(SessionState.SignedOut()) {
            throw AuthException(AuthException.Reason.NOT_SIGNED_IN, "not signed in")
        }
        assertThrows(ServiceException::class.java) { kotlinx.coroutines.runBlocking { newSessionTokenSource(auth).token() } }
    }

    @Test
    fun `the source does not print a token`() {
        val auth = FakeAuth(SessionState.SignedIn(null)) { BearerToken.parse("user-token") }
        assertFalse(newSessionTokenSource(auth).toString().contains("user-token"))
    }
}
