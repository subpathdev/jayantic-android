package de.subpath.jayantic.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

private val T0: Instant = Instant.parse("2026-12-26T10:00:00Z")

private class FakeClock(var now: Instant = T0) : AuthClock {
    override fun now(): Instant = now
}

private class FakeStore(var login: StoredLogin? = null) : LoginStore {
    var saves = 0
    override fun load(): StoredLogin? = login
    override fun save(login: StoredLogin) { this.login = login; saves++ }
    override fun clear() { login = null }
}

private fun grant(access: String, expiresAt: Instant, refresh: String? = null, person: String? = null) = Grant(
    BearerToken.parse(access),
    expiresAt,
    refresh?.let(RefreshToken::parse),
    person?.let(Person::parse),
)

private class FakeOidc(private val clock: FakeClock) : OidcClient {
    var refreshCalls = 0
    var authorizeResult: () -> Grant = { grant("a0", clock.now.plusSeconds(600), "r0", "Jan") }
    var refreshResult: suspend (RefreshToken) -> Grant = { grant("a${refreshCalls}", clock.now.plusSeconds(600)) }
    override suspend fun authorize(): Grant = authorizeResult()
    override suspend fun refresh(token: RefreshToken): Grant {
        refreshCalls++
        return refreshResult(token)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AuthTest {
    private val clock = FakeClock()
    private val oidc = FakeOidc(clock)
    private val store = FakeStore()
    private fun auth(): SwitchableAuth = newAuth(oidc, store, clock)

    @Test
    fun `changing the provider forgets the login before the change runs`() = runTest {
        val auth = auth()
        auth.signIn()
        var loginAtChange: StoredLogin? = StoredLogin(RefreshToken.parse("unset"), null)
        auth.changeProvider { loginAtChange = store.login }
        assertNull(loginAtChange)
        assertEquals(SessionState.SignedOut(), auth.state.value)
        assertThrows(AuthException::class.java) { kotlinx.coroutines.runBlocking { auth.accessToken() } }
        assertEquals(0, oidc.refreshCalls)
    }

    @Test
    fun `a provider is checked part by part`() {
        val other = AuthConfig.of("https://id.example", " client ", "https://api.example/voice")
        assertEquals("client", other.clientId.toString())
        assertFalse(other.sameAs(AuthConfig.jayantic()))
        assertThrows(IllegalArgumentException::class.java) { AuthConfig.of("http://id.example", "c", "https://api.example") }
        assertThrows(IllegalArgumentException::class.java) { AuthConfig.of("https://id.example", "", "https://api.example") }
    }

    @Test
    fun `starts signed out without a stored login and signed in with one`() {
        assertEquals(SessionState.SignedOut(), auth().state.value)
        store.login = StoredLogin(RefreshToken.parse("r"), Person.parse("Jan"))
        assertEquals(SessionState.SignedIn(Person.parse("Jan")), auth().state.value)
    }

    @Test
    fun `sign-in stores the refresh token and keeps the access token in memory`() = runTest {
        val auth = auth()
        assertEquals(SignInResult.SIGNED_IN, auth.signIn())
        assertEquals(SessionState.SignedIn(Person.parse("Jan")), auth.state.value)
        assertEquals(RefreshToken.parse("r0"), store.login!!.refreshToken)
        assertEquals(BearerToken.parse("a0"), auth.accessToken())
        assertEquals(0, oidc.refreshCalls)
    }

    @Test
    fun `sign-in without a refresh token fails and stores nothing`() = runTest {
        oidc.authorizeResult = { grant("a0", clock.now.plusSeconds(600)) }
        val auth = auth()
        assertEquals(SignInResult.FAILED, auth.signIn())
        assertNull(store.login)
        assertEquals(SessionState.SignedOut(), auth.state.value)
    }

    @Test
    fun `a cancelled or failed sign-in goes back to the earlier state`() = runTest {
        val auth = auth()
        for ((failure, expected) in listOf(
            OidcFailure.CANCELLED to SignInResult.CANCELLED,
            OidcFailure.UNAVAILABLE to SignInResult.FAILED,
            OidcFailure.REJECTED to SignInResult.FAILED,
        )) {
            oidc.authorizeResult = { throw OidcException(failure, "x") }
            assertEquals(expected, auth.signIn())
            assertEquals(SessionState.SignedOut(), auth.state.value)
        }
    }

    @Test
    fun `a second sign-in while the browser is open does nothing`() = runTest {
        val browser = CompletableDeferred<Grant>()
        val slow = object : OidcClient {
            override suspend fun authorize(): Grant = browser.await()
            override suspend fun refresh(token: RefreshToken): Grant = error("unused")
        }
        val auth = newAuth(slow, store, clock)
        val first = async { auth.signIn() }
        advanceUntilIdle()
        assertEquals(SessionState.SigningIn, auth.state.value)
        assertEquals(SignInResult.CANCELLED, auth.signIn())
        browser.complete(grant("a", clock.now.plusSeconds(600), "r"))
        assertEquals(SignInResult.SIGNED_IN, first.await())
    }

    @Test
    fun `token is reused until one minute before expiry, then refreshed`() = runTest {
        val auth = auth()
        auth.signIn() // a0 expires T0+600s
        val table = listOf(
            0L to false,    // fresh
            538L to false,  // 62 s left
            539L to false,  // 61 s left
            540L to true,   // exactly 60 s left: refresh (not "more than the margin")
            541L to true,
            700L to true,   // already expired
        )
        for ((elapsed, refreshes) in table) {
            val s = auth()
            s.signIn()
            clock.now = T0.plusSeconds(elapsed)
            val before = oidc.refreshCalls
            s.accessToken()
            assertEquals("elapsed $elapsed s", refreshes, oidc.refreshCalls == before + 1)
            clock.now = T0
        }
    }

    @Test
    fun `concurrent requests share one refresh`() = runTest {
        val auth = auth()
        auth.signIn()
        clock.now = T0.plusSeconds(590)
        val gate = CompletableDeferred<Unit>()
        oidc.refreshResult = { gate.await(); grant("fresh", clock.now.plusSeconds(600)) }
        val callers = List(5) { async { auth.accessToken() } }
        advanceUntilIdle()
        assertEquals(1, oidc.refreshCalls)
        gate.complete(Unit)
        assertTrue(callers.all { it.await() == BearerToken.parse("fresh") })
        assertEquals(1, oidc.refreshCalls)
    }

    @Test
    fun `a rotated refresh token replaces the stored one`() = runTest {
        val auth = auth()
        auth.signIn()
        clock.now = T0.plusSeconds(590)
        oidc.refreshResult = { grant("a1", clock.now.plusSeconds(600), refresh = "r1") }
        auth.accessToken()
        assertEquals(RefreshToken.parse("r1"), store.login!!.refreshToken)
        assertEquals(Person.parse("Jan"), store.login!!.person)
    }

    @Test
    fun `refresh without rotation does not rewrite the store`() = runTest {
        val auth = auth()
        auth.signIn()
        val saves = store.saves
        clock.now = T0.plusSeconds(590)
        auth.accessToken()
        assertEquals(saves, store.saves)
    }

    @Test
    fun `invalid_grant signs out and forgets the refresh token`() = runTest {
        val auth = auth()
        auth.signIn()
        clock.now = T0.plusSeconds(590)
        oidc.refreshResult = { throw OidcException(OidcFailure.INVALID_GRANT, "invalid_grant") }
        val e = assertThrows(AuthException::class.java) { kotlinx.coroutines.runBlocking { auth.accessToken() } }
        assertEquals(AuthException.Reason.NOT_SIGNED_IN, e.reason)
        assertEquals(SessionState.SignedOut(expired = true), auth.state.value)
        assertNull(store.login)
        // and it does not ask the provider again
        val calls = oidc.refreshCalls
        assertThrows(AuthException::class.java) { kotlinx.coroutines.runBlocking { auth.accessToken() } }
        assertEquals(calls, oidc.refreshCalls)
    }

    @Test
    fun `a failure that may pass keeps the login and tries again on the next request`() = runTest {
        val auth = auth()
        auth.signIn()
        clock.now = T0.plusSeconds(590)
        oidc.refreshResult = { throw OidcException(OidcFailure.UNAVAILABLE, "offline") }
        val e = assertThrows(AuthException::class.java) { kotlinx.coroutines.runBlocking { auth.accessToken() } }
        assertEquals(AuthException.Reason.UNAVAILABLE, e.reason)
        assertEquals(SessionState.RefreshFailed, auth.state.value)
        assertEquals(RefreshToken.parse("r0"), store.login!!.refreshToken)
        oidc.refreshResult = { grant("back", clock.now.plusSeconds(600)) }
        assertEquals(BearerToken.parse("back"), auth.accessToken())
        assertEquals(SessionState.SignedIn(Person.parse("Jan")), auth.state.value)
    }

    @Test
    fun `sign-out clears the store and the token`() = runTest {
        val auth = auth()
        auth.signIn()
        auth.signOut()
        assertNull(store.login)
        assertEquals(SessionState.SignedOut(), auth.state.value)
        val e = assertThrows(AuthException::class.java) { kotlinx.coroutines.runBlocking { auth.accessToken() } }
        assertEquals(AuthException.Reason.NOT_SIGNED_IN, e.reason)
        assertEquals(0, oidc.refreshCalls)
    }

    @Test
    fun `a stored login refreshes on first use after a restart`() = runTest {
        store.login = StoredLogin(RefreshToken.parse("r9"), null)
        val auth = auth()
        assertEquals(BearerToken.parse("a1"), auth.accessToken())
        assertEquals(1, oidc.refreshCalls)
    }

    @Test
    fun `a cancelled caller does not break the refresh for the next one`() = runTest {
        val auth = auth()
        auth.signIn()
        clock.now = T0.plusSeconds(590)
        val gate = CompletableDeferred<Unit>()
        oidc.refreshResult = { gate.await(); grant("x", clock.now.plusSeconds(600)) }
        val first = launch { auth.accessToken() }
        advanceUntilIdle()
        first.cancel()
        advanceUntilIdle()
        oidc.refreshResult = { grant("y", clock.now.plusSeconds(600)) }
        assertEquals(BearerToken.parse("y"), auth.accessToken())
    }

    @Test
    fun `secrets print redacted`() {
        val text = listOf(
            BearerToken.parse("s3cret-access").toString(),
            RefreshToken.parse("s3cret-refresh").toString(),
            grant("s3cret-access", T0, "s3cret-refresh").toString(),
            StoredLogin(RefreshToken.parse("s3cret-refresh"), null).toString(),
        ).joinToString()
        assertFalse(text.contains("s3cret"))
        assertEquals(Duration.ofMinutes(1), Auth.REFRESH_MARGIN)
    }
}
