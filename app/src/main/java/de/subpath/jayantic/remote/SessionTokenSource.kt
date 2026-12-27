package de.subpath.jayantic.remote

import de.subpath.jayantic.auth.Auth
import de.subpath.jayantic.auth.AuthException
import de.subpath.jayantic.voice.ServiceException

/**
 * The token source for a signed-in person: the access token of the Pocket ID login, refreshed by
 * [auth] when it is about to end (ADR-0030).
 */
fun newSessionTokenSource(auth: Auth): TokenSource = SessionTokenSource(auth)

private class SessionTokenSource(private val auth: Auth) : TokenSource {
    override suspend fun token(): AccessToken {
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
