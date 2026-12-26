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

    companion object {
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
