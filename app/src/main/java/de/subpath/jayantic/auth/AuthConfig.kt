package de.subpath.jayantic.auth

/**
 * Which provider, client and API the login is for. A plain settings record: every part is
 * already checked by its own type.
 */
class AuthConfig(
    val issuer: Issuer,
    val clientId: ClientId,
    val redirect: RedirectUri,
    val resource: Resource,
    val scopes: Scopes,
) {
    override fun toString(): String = "AuthConfig($issuer, client=$clientId, resource=$resource, scopes=$scopes)"

    /** True if this and [other] would sign in the same way. */
    fun sameAs(other: AuthConfig): Boolean =
        issuer == other.issuer && clientId == other.clientId && resource == other.resource

    companion object {
        /**
         * The app's login with another provider, client or API. The redirect and the scopes are the
         * app's own. Throws [IllegalArgumentException] for a part that is not valid.
         */
        fun of(issuer: String, clientId: String, resource: String): AuthConfig {
            val default = jayantic()
            return AuthConfig(
                Issuer.parse(issuer.trim()),
                ClientId.parse(clientId.trim()),
                default.redirect,
                Resource.parse(resource.trim()),
                default.scopes,
            )
        }

        /** Jayantic's Android client at Pocket ID, for the Voice API (ADR-0030). None of it is secret. */
        fun jayantic(): AuthConfig = AuthConfig(
            issuer = Issuer.parse("https://id.subpath.de"),
            clientId = ClientId.parse("d5ab0049-649b-4d1c-ae52-16fd473c0ed7"),
            redirect = RedirectUri.parse("de.subpath.jayantic:/oauth2redirect"),
            resource = Resource.parse("https://mcp.subpath.de/voice"),
            scopes = Scopes.parse("openid profile offline_access"),
        )
    }
}
