package de.subpath.jayantic.auth

import java.time.Instant

/**
 * Ports the auth domain needs. Adapters in other packages implement them; this package knows
 * nothing about Android, AppAuth or the Keystore.
 */

/** The OpenID provider, for one client and one API. */
interface OidcClient {
    /** Signs the person in with the browser and returns once they finish. Throws [OidcException]. */
    suspend fun authorize(): Grant

    /** Trades [token] for a fresh access token (and maybe a rotated refresh token). Throws [OidcException]. */
    suspend fun refresh(token: RefreshToken): Grant
}

/** Why the provider did not give a grant. */
enum class OidcFailure {
    /** The person closed the browser or backed out. */
    CANCELLED,

    /** The refresh token is expired, revoked or unknown (`invalid_grant`): signing in again is the only way. */
    INVALID_GRANT,

    /** The provider could not be reached or answered with something unusable; trying later may work. */
    UNAVAILABLE,

    /** The provider refused (not allowed, wrong audience, no refresh token granted). Signing in again will not help by itself. */
    REJECTED,
}

class OidcException(val failure: OidcFailure, message: String, cause: Throwable? = null) : Exception(message, cause)

/** The login provider the person chose in the settings. */
interface ProviderStore {
    /** The chosen provider, or the app's default. */
    fun load(): AuthConfig

    /** Null goes back to the default. */
    fun save(config: AuthConfig?)
}

/** Keeps the login across restarts. Holds the only long-lived secret. */
interface LoginStore {
    /** Null if there is none, or if it cannot be read (then it is gone). */
    fun load(): StoredLogin?

    fun save(login: StoredLogin)

    fun clear()
}

fun interface AuthClock {
    fun now(): Instant
}

/** Receives one line per event: never a token. */
fun interface AuthLog {
    fun log(line: String)
}
