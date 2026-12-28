package de.subpath.jayantic.remote

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.subpath.jayantic.auth.AuthConfig
import de.subpath.jayantic.auth.AuthClock
import de.subpath.jayantic.auth.AuthLog
import de.subpath.jayantic.auth.BearerToken
import de.subpath.jayantic.auth.Issuer
import de.subpath.jayantic.auth.Grant
import de.subpath.jayantic.auth.OidcClient
import de.subpath.jayantic.auth.OidcException
import de.subpath.jayantic.auth.OidcFailure
import de.subpath.jayantic.auth.Person
import de.subpath.jayantic.auth.RefreshToken
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.GrantTypeValues
import net.openid.appauth.ResponseTypeValues
import net.openid.appauth.TokenRequest
import net.openid.appauth.TokenResponse
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Where the browser login meets the screen: AppAuth hands out an intent that must be started
 * for a result. [de.subpath.jayantic.phone.SignInActivity] takes it from here and delivers
 * what the browser returned.
 */
interface BrowserHandoff {
    /** The intent waiting to be started, once; null if there is none. */
    fun take(): Intent?

    /** The browser's result; null or an intent without a response means the person backed out. */
    fun deliver(data: Intent?)
}

/** The AppAuth adapter for [OidcClient], plus the [BrowserHandoff] its sign-in screen needs. */
interface AppAuthOidc : OidcClient, BrowserHandoff

/**
 * An OpenID provider (Pocket ID by default) through AppAuth: discovery document, authorization code with PKCE (S256) in the
 * system browser (a Custom Tab), `resource` on both requests so the access token is for the
 * Voice API, refresh with the refresh token.
 *
 * @param showSignIn starts the screen that runs the browser (must be able to start from the foreground app).
 */
fun newAppAuthOidc(
    context: Context,
    provider: () -> AuthConfig,
    clock: AuthClock,
    log: AuthLog,
    showSignIn: () -> Unit,
): AppAuthOidc = AppAuthOidcClient(context.applicationContext, provider, clock, log, showSignIn)

private val SIGN_IN_TIMEOUT: Duration = Duration.ofMinutes(10)

private class AppAuthOidcClient(
    private val context: Context,
    private val provider: () -> AuthConfig,
    private val clock: AuthClock,
    private val log: AuthLog,
    private val showSignIn: () -> Unit,
) : AppAuthOidc {
    private val service by lazy { AuthorizationService(context) }

    @Volatile
    private var discovered: Pair<Issuer, AuthorizationServiceConfiguration>? = null

    private class Pending(val intent: Intent, val result: CompletableDeferred<Intent?>)

    private val pending = AtomicReference<Pending?>()
    private fun resourceParameter(config: AuthConfig) = mapOf("resource" to config.resource.toString())

    override fun take(): Intent? = pending.get()?.intent

    override fun deliver(data: Intent?) {
        pending.get()?.result?.complete(data)
    }

    override suspend fun authorize(): Grant {
        val config = provider()
        val serviceConfig = discover(config.issuer)
        val request = AuthorizationRequest.Builder(
            serviceConfig,
            config.clientId.toString(),
            ResponseTypeValues.CODE,
            Uri.parse(config.redirect.toString()),
        )
            .setScope(config.scopes.toString())
            .setAdditionalParameters(resourceParameter(config))
            .build()
        check(request.codeVerifierChallengeMethod == "S256") { "PKCE with S256 is required" }

        val entry = Pending(service.getAuthorizationRequestIntent(request), CompletableDeferred())
        check(pending.compareAndSet(null, entry)) { "a sign-in is already running" }
        val data = try {
            showSignIn()
            withTimeoutOrNull(SIGN_IN_TIMEOUT.toMillis()) { entry.result.await() }
        } finally {
            pending.set(null)
        }
        if (data == null) throw OidcException(OidcFailure.CANCELLED, "the browser login was not finished")
        val response = AuthorizationResponse.fromIntent(data)
        if (response == null) throw failure(AuthorizationException.fromIntent(data))

        val tokens = tokenRequest(response.createTokenExchangeRequest(resourceParameter(config)))
        return grantFrom(config, tokens, previousPerson = null)
    }

    override suspend fun refresh(token: RefreshToken): Grant {
        val config = provider()
        val request = TokenRequest.Builder(discover(config.issuer), config.clientId.toString())
            .setGrantType(GrantTypeValues.REFRESH_TOKEN)
            .setRefreshToken(token.reveal())
            .setAdditionalParameters(resourceParameter(config))
            .build()
        return grantFrom(config, tokenRequest(request), previousPerson = null)
    }

    private suspend fun discover(issuer: Issuer): AuthorizationServiceConfiguration {
        discovered?.let { (of, found) -> if (of == issuer) return found }
        val found = suspendCancellableCoroutine<AuthorizationServiceConfiguration> { cont ->
            AuthorizationServiceConfiguration.fetchFromIssuer(Uri.parse(issuer.toString())) { c, e ->
                when {
                    c != null -> cont.resume(c)
                    else -> cont.resumeWithException(failure(e))
                }
            }
        }
        discovered = issuer to found
        return found
    }

    private suspend fun tokenRequest(request: TokenRequest): TokenResponse =
        suspendCancellableCoroutine { cont ->
            service.performTokenRequest(request) { response, e ->
                when {
                    response != null -> cont.resume(response)
                    else -> cont.resumeWithException(failure(e))
                }
            }
        }

    private fun grantFrom(config: AuthConfig, tokens: TokenResponse, previousPerson: Person?): Grant {
        val access = tokens.accessToken ?: throw OidcException(OidcFailure.REJECTED, "the provider sent no access token")
        val jwt = JwtPayload.parse(access)
        if (jwt != null) {
            // Audience and expiry are not secret. The token is a JWT only if Pocket ID issues one for the API.
            log.log("access token audience=${jwt.audiences} exp=${jwt.expiresAt}")
            if (config.resource.toString() !in jwt.audiences) {
                throw OidcException(OidcFailure.REJECTED, "access token is not for ${config.resource}")
            }
        } else {
            log.log("access token is not a JWT; its audience cannot be checked here")
        }
        val expiresAt = tokens.accessTokenExpirationTime?.let(Instant::ofEpochMilli)
            ?: jwt?.expiresAt
            ?: clock.now().plus(Duration.ofMinutes(1))
        val idClaims = tokens.idToken?.let(JwtPayload::parse)
        if (idClaims != null) log.log("ID token claims: ${idClaims.claimNames.sorted()}")
        val person = idClaims?.displayName?.let(Person::parse) ?: previousPerson
        return try {
            Grant(
                accessToken = BearerToken.parse(access),
                expiresAt = expiresAt,
                refreshToken = tokens.refreshToken?.let(RefreshToken::parse),
                person = person,
            )
        } catch (e: IllegalArgumentException) {
            throw OidcException(OidcFailure.REJECTED, "the provider's token is malformed", e)
        }
    }

    /** Maps AppAuth's error to the domain's. Never includes more than the error code. */
    private fun failure(e: AuthorizationException?): OidcException {
        if (e == null) return OidcException(OidcFailure.UNAVAILABLE, "no answer from the provider")
        val what = "${e.type}/${e.code} ${e.error ?: ""}".trim()
        val kind = when {
            e.type == AuthorizationException.TYPE_OAUTH_TOKEN_ERROR &&
                e.code == AuthorizationException.TokenRequestErrors.INVALID_GRANT.code -> OidcFailure.INVALID_GRANT
            e.type == AuthorizationException.TYPE_GENERAL_ERROR &&
                (e.code == AuthorizationException.GeneralErrors.USER_CANCELED_AUTH_FLOW.code ||
                    e.code == AuthorizationException.GeneralErrors.PROGRAM_CANCELED_AUTH_FLOW.code) -> OidcFailure.CANCELLED
            e.type == AuthorizationException.TYPE_GENERAL_ERROR -> OidcFailure.UNAVAILABLE
            e.type == AuthorizationException.TYPE_OAUTH_AUTHORIZATION_ERROR &&
                e.code == AuthorizationException.AuthorizationRequestErrors.ACCESS_DENIED.code -> OidcFailure.CANCELLED
            else -> OidcFailure.REJECTED
        }
        return OidcException(kind, what, e)
    }

    override fun toString(): String = "AppAuthOidcClient(${provider()})"
}
