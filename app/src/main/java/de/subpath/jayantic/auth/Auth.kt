package de.subpath.jayantic.auth

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration

/** Where the person's login stands. */
sealed interface SessionState {
    /** Nobody is signed in. [expired] is true if there was a login that the provider ended (refresh token expired or revoked). */
    data class SignedOut(val expired: Boolean = false) : SessionState

    /** The browser is open. */
    data object SigningIn : SessionState

    /** A refresh token is stored. [person] is who it is, if the provider said. */
    data class SignedIn(val person: Person?) : SessionState

    /** The last refresh failed for a reason that may pass (no network, provider down). The login is kept; the next request tries again. */
    data object RefreshFailed : SessionState
}

enum class SignInResult { SIGNED_IN, CANCELLED, FAILED }

/** Thrown by [Auth.accessToken] if there is no token to give. */
class AuthException(val reason: Reason, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Reason {
        /** Nobody is signed in, or the login ended: the person has to sign in. */
        NOT_SIGNED_IN,

        /** The provider could not be asked now: the login is still good. */
        UNAVAILABLE,
    }
}

/** The person's login: sign in, sign out, and a valid access token whenever one is asked for. */
interface Auth {
    val state: StateFlow<SessionState>

    /** Opens the browser login. Does nothing and returns [SignInResult.CANCELLED] if one is already open. */
    suspend fun signIn(): SignInResult

    /** Forgets the login on this phone. */
    suspend fun signOut()

    /**
     * A token that is valid now and for at least [REFRESH_MARGIN]. Refreshes it first if it is
     * not; callers that ask at the same time share one refresh. Throws [AuthException].
     */
    suspend fun accessToken(): BearerToken

    companion object {
        /** A token with less than this left is refreshed before it is handed out. */
        val REFRESH_MARGIN: Duration = Duration.ofMinutes(1)
    }
}

/** An [Auth] whose provider can be changed while the app runs. */
interface SwitchableAuth : Auth {
    /**
     * Forgets the login and then runs [change], which switches the provider. No refresh runs in
     * between, so the old provider's refresh token never reaches the new one.
     */
    suspend fun changeProvider(change: () -> Unit)
}

fun newAuth(oidc: OidcClient, store: LoginStore, clock: AuthClock, log: AuthLog = AuthLog {}): SwitchableAuth =
    AuthImpl(oidc, store, clock, log)

private class AuthImpl(
    private val oidc: OidcClient,
    private val store: LoginStore,
    private val clock: AuthClock,
    private val log: AuthLog,
) : SwitchableAuth {
    /** Guards [login], [cached] and the refresh: one refresh at a time. */
    private val lock = Mutex()
    private var login: StoredLogin? = store.load()

    @Volatile
    private var cached: Grant? = null

    private val mutableState = MutableStateFlow<SessionState>(
        login?.let { SessionState.SignedIn(it.person) } ?: SessionState.SignedOut(),
    )
    override val state: StateFlow<SessionState> = mutableState

    override suspend fun signIn(): SignInResult {
        val before = mutableState.value
        if (before is SessionState.SigningIn) return SignInResult.CANCELLED
        mutableState.value = SessionState.SigningIn
        val grant = try {
            oidc.authorize()
        } catch (e: OidcException) {
            mutableState.value = before
            log.log("sign-in failed: ${e.failure} ${e.message}")
            return if (e.failure == OidcFailure.CANCELLED) SignInResult.CANCELLED else SignInResult.FAILED
        } catch (e: kotlinx.coroutines.CancellationException) {
            mutableState.value = before
            throw e
        }
        val refresh = grant.refreshToken
        if (refresh == null) {
            mutableState.value = before
            log.log("sign-in failed: the provider gave no refresh token (is offline_access allowed?)")
            return SignInResult.FAILED
        }
        lock.withLock {
            val stored = StoredLogin(refresh, grant.person)
            store.save(stored)
            login = stored
            cached = grant
            mutableState.value = SessionState.SignedIn(grant.person)
        }
        log.log("signed in; access token expires at ${grant.expiresAt}")
        return SignInResult.SIGNED_IN
    }

    override suspend fun signOut() {
        lock.withLock { forget() }
        log.log("signed out")
    }

    override suspend fun changeProvider(change: () -> Unit) {
        lock.withLock {
            forget()
            change()
        }
        log.log("login provider changed, signed out")
    }

    /** Must be called with [lock] held. */
    private fun forget() {
        store.clear()
        login = null
        cached = null
        mutableState.value = SessionState.SignedOut()
    }

    override suspend fun accessToken(): BearerToken {
        cached?.takeIf { fresh(it) }?.let { return it.accessToken }
        return lock.withLock {
            // Another caller may have refreshed while this one waited for the lock.
            cached?.takeIf { fresh(it) }?.let { return it.accessToken }
            val current = login ?: throw AuthException(AuthException.Reason.NOT_SIGNED_IN, "not signed in")
            val grant = try {
                oidc.refresh(current.refreshToken)
            } catch (e: OidcException) {
                throw refreshFailed(e)
            }
            val rotated = grant.refreshToken
            val person = grant.person ?: current.person
            if (rotated != null && rotated != current.refreshToken) {
                val stored = StoredLogin(rotated, person)
                store.save(stored)
                login = stored
            }
            cached = grant
            mutableState.value = SessionState.SignedIn(person)
            log.log("refreshed; access token expires at ${grant.expiresAt}")
            grant.accessToken
        }
    }

    /** Must be called with [lock] held. */
    private fun refreshFailed(e: OidcException): AuthException {
        log.log("refresh failed: ${e.failure} ${e.message}")
        return if (e.failure == OidcFailure.UNAVAILABLE) {
            mutableState.value = SessionState.RefreshFailed
            AuthException(AuthException.Reason.UNAVAILABLE, "cannot refresh the login now", e)
        } else {
            // invalid_grant (and a refusal): the stored login can never work again.
            store.clear()
            login = null
            cached = null
            mutableState.value = SessionState.SignedOut(expired = true)
            AuthException(AuthException.Reason.NOT_SIGNED_IN, "the login ended, sign in again", e)
        }
    }

    private fun fresh(grant: Grant): Boolean =
        clock.now().plus(Auth.REFRESH_MARGIN).isBefore(grant.expiresAt)
}
