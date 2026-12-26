package de.subpath.jayantic.auth

import java.net.URI
import java.time.Instant

/** The OpenID provider's issuer, e.g. `https://id.subpath.de`: an https URL without query or fragment. */
class Issuer private constructor(private val text: String) {
    override fun toString(): String = text

    override fun equals(other: Any?): Boolean = other is Issuer && other.text == text

    override fun hashCode(): Int = text.hashCode()

    companion object {
        fun parse(text: String): Issuer {
            val uri = parseUri(text, "issuer")
            require(uri.scheme == "https" && !uri.host.isNullOrEmpty()) { "issuer must be an https URL" }
            require(uri.rawQuery == null && uri.rawFragment == null) { "issuer must have no query or fragment" }
            return Issuer(text)
        }
    }
}

/** The public client's ID at the provider. Never blank, no white space. Not a secret. */
class ClientId private constructor(private val text: String) {
    override fun toString(): String = text

    override fun equals(other: Any?): Boolean = other is ClientId && other.text == text

    override fun hashCode(): Int = text.hashCode()

    companion object {
        fun parse(text: String): ClientId {
            require(text.isNotEmpty() && text.none { it.isWhitespace() }) { "client ID must be non-empty without white space" }
            return ClientId(text)
        }
    }
}

/** The API the access token is for (the token's audience), e.g. `https://mcp.subpath.de/voice`. */
class Resource private constructor(private val text: String) {
    override fun toString(): String = text

    override fun equals(other: Any?): Boolean = other is Resource && other.text == text

    override fun hashCode(): Int = text.hashCode()

    companion object {
        fun parse(text: String): Resource {
            val uri = parseUri(text, "resource")
            require(uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.rawFragment == null) {
                "resource must be an https URL without fragment"
            }
            return Resource(text)
        }
    }
}

/** Where the provider sends the browser back to, e.g. `de.subpath.jayantic:/oauth2redirect`. */
class RedirectUri private constructor(private val text: String) {
    /** The URI scheme the app's redirect activity must claim. */
    val scheme: String get() = URI(text).scheme

    override fun toString(): String = text

    override fun equals(other: Any?): Boolean = other is RedirectUri && other.text == text

    override fun hashCode(): Int = text.hashCode()

    companion object {
        fun parse(text: String): RedirectUri {
            val uri = parseUri(text, "redirect URI")
            require(!uri.scheme.isNullOrEmpty() && uri.rawFragment == null) { "redirect URI needs a scheme and no fragment" }
            return RedirectUri(text)
        }
    }
}

/** The OAuth scopes asked for. Always contains `openid`; kept in the order given. */
class Scopes private constructor(private val list: List<String>) {
    /** True if `offline_access` (a refresh token) is among them. */
    val offline: Boolean get() = "offline_access" in list

    /** The scopes in the form of the `scope` parameter: space separated. */
    override fun toString(): String = list.joinToString(" ")

    override fun equals(other: Any?): Boolean = other is Scopes && other.list == list

    override fun hashCode(): Int = list.hashCode()

    companion object {
        fun parse(text: String): Scopes {
            val list = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.distinct()
            require("openid" in list) { "scopes must include openid" }
            return Scopes(list)
        }
    }
}

/** An access token. Prints redacted; [reveal] is for the adapters that put it on the wire. */
class BearerToken private constructor(private val secret: String) {
    internal fun reveal(): String = secret

    override fun toString(): String = "BearerToken(redacted)"

    override fun equals(other: Any?): Boolean = other is BearerToken && other.secret == secret

    override fun hashCode(): Int = secret.hashCode()

    companion object {
        fun parse(text: String): BearerToken {
            require(text.isNotEmpty() && text.none { it.isWhitespace() || it.isISOControl() }) { "token must be non-empty without white space" }
            return BearerToken(text)
        }
    }
}

/** The long-lived refresh token. Prints redacted; [reveal] is for the adapters (provider, store). */
class RefreshToken private constructor(private val secret: String) {
    internal fun reveal(): String = secret

    override fun toString(): String = "RefreshToken(redacted)"

    override fun equals(other: Any?): Boolean = other is RefreshToken && other.secret == secret

    override fun hashCode(): Int = secret.hashCode()

    companion object {
        fun parse(text: String): RefreshToken {
            require(text.isNotEmpty() && text.none { it.isWhitespace() || it.isISOControl() }) { "token must be non-empty without white space" }
            return RefreshToken(text)
        }
    }
}

/** Who is signed in, as the provider names them (`name` or `preferred_username`). Never blank. */
class Person private constructor(val name: String) {
    override fun toString(): String = name

    override fun equals(other: Any?): Boolean = other is Person && other.name == name

    override fun hashCode(): Int = name.hashCode()

    companion object {
        fun parse(text: String): Person {
            require(text.isNotBlank()) { "name must not be blank" }
            return Person(text.trim())
        }
    }
}

/**
 * What the provider handed out after a sign-in or a refresh.
 *
 * @property refreshToken null if the provider kept the old one (a refresh that did not rotate it).
 * @property person null if the provider did not say who it is (a refresh has no ID token).
 */
class Grant(
    val accessToken: BearerToken,
    val expiresAt: Instant,
    val refreshToken: RefreshToken?,
    val person: Person?,
) {
    override fun toString(): String = "Grant(expiresAt=$expiresAt)"
}

/** What survives a restart: the refresh token and the person's name (not secret). */
class StoredLogin(val refreshToken: RefreshToken, val person: Person?) {
    override fun toString(): String = "StoredLogin(redacted)"
}

private fun parseUri(text: String, what: String): URI = try {
    require(text.none { it.isWhitespace() }) { "$what must not contain white space" }
    URI(text)
} catch (e: java.net.URISyntaxException) {
    throw IllegalArgumentException("$what is not a URI", e)
}
