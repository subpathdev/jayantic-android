package de.subpath.jayantic.remote

import de.subpath.jayantic.auth.Auth
import de.subpath.jayantic.auth.AuthException
import de.subpath.jayantic.auth.SessionState
import de.subpath.jayantic.voice.ServiceException

/**
 * The gateway's token source for a signed-in person: the access token of the Pocket ID login,
 * refreshed by [auth] when it is about to end (ADR-0030).
 *
 * [devKey] is the development fallback: if it is set and **nobody is signed in**, that static
 * key is used instead. A signed-in person always gets the user token, also when the refresh
 * fails: the fallback never hides a broken login. Pass null in release builds.
 */
fun newSessionTokenSource(auth: Auth, devKey: AccessToken? = null): TokenSource = SessionTokenSource(auth, devKey)

private class SessionTokenSource(private val auth: Auth, private val devKey: AccessToken?) : TokenSource {
    override suspend fun token(): AccessToken {
        if (devKey != null && auth.state.value is SessionState.SignedOut) return devKey
        return try {
            AccessToken.parse(auth.accessToken().reveal())
        } catch (e: AuthException) {
            throw ServiceException(
                when (e.reason) {
                    AuthException.Reason.NOT_SIGNED_IN -> "not signed in"
                    AuthException.Reason.UNAVAILABLE -> "login could not be refreshed"
                },
                e,
            )
        }
    }

    override fun toString(): String = "SessionTokenSource(redacted)"
}
