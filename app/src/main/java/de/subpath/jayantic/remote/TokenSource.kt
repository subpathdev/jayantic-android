package de.subpath.jayantic.remote

/**
 * An access token for the gateway. Prints redacted, so it never lands in a log. Created only
 * through [parse].
 */
class AccessToken private constructor(private val secret: String) {
    /** The `Authorization` header value. */
    internal fun header(): String = "Bearer $secret"

    /** The token itself, for the call service's own message format. */
    internal fun reveal(): String = secret

    override fun toString(): String = "AccessToken(redacted)"

    override fun equals(other: Any?): Boolean = other is AccessToken && other.secret == secret

    override fun hashCode(): Int = secret.hashCode()

    companion object {
        /** Rejects blank tokens and tokens with white space or control characters. */
        fun parse(text: String): AccessToken {
            require(text.isNotEmpty() && text.none { it.isWhitespace() || it.isISOControl() }) {
                "token must be non-empty without white space"
            }
            return AccessToken(text)
        }
    }
}

/**
 * Where the gateway adapters get the token for each request. A source may refresh a token that
 * has expired, so [token] suspends and is asked per request, never cached by the caller.
 */
interface TokenSource {
    /** Returns a token that is valid now. Throws [de.subpath.jayantic.voice.ServiceException] if there is none. */
    suspend fun token(): AccessToken
}
