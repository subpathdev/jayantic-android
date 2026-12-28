package de.subpath.jayantic.remote

import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** A local HTTPS server with a throwaway certificate, and a client that trusts only it. */
internal class GatewayTestServer : AutoCloseable {
    private val certificate = HeldCertificate.Builder()
        .addSubjectAlternativeName(InetAddress.getByName("localhost").canonicalHostName)
        .addSubjectAlternativeName("localhost")
        .build()

    val server = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory())
        start()
    }

    private val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()

    val client: OkHttpClient = OkHttpClient.Builder()
        .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    fun config(path: String = "/"): GatewayConfig = GatewayConfig(server.url(path))

    fun gateway(path: String = "/", tokens: TokenSource = newStaticTokenSource(AccessToken.parse(KEY))): HomeGateway =
        newHomeGateway(config(path), tokens, client)

    override fun close() = server.close()

    companion object {
        const val KEY = "test-key-0123"
    }
}

/** A source that always returns [token]. */
fun newStaticTokenSource(token: AccessToken): TokenSource = object : TokenSource {
    override suspend fun token(): AccessToken = token

    override fun toString(): String = "StaticTokenSource(redacted)"
}
