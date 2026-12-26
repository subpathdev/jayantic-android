package de.subpath.jayantic.remote

import de.subpath.jayantic.call.CallConnectException
import de.subpath.jayantic.call.CallConnection
import de.subpath.jayantic.call.CallToken
import de.subpath.jayantic.call.CallTokens
import de.subpath.jayantic.call.CallTransport
import de.subpath.jayantic.call.ClientMessage
import de.subpath.jayantic.call.ConnectFailure
import de.subpath.jayantic.call.ServerEvent
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * An HTTP client for call connections: no read timeout (a call is quiet between turns), a ping
 * every 10 s so a dead connection is noticed, and no `permessage-deflate` (the audio is PCM and
 * the protocol says not to offer it).
 */
fun newCallHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(0, TimeUnit.SECONDS)
    .writeTimeout(10, TimeUnit.SECONDS)
    .pingInterval(10, TimeUnit.SECONDS)
    // An application interceptor: network interceptors are skipped for WebSocket upgrades.
    .addInterceptor { chain ->
        chain.proceed(chain.request().newBuilder().removeHeader("Sec-WebSocket-Extensions").build())
    }
    .build()

/** The call transport over an OkHttp WebSocket. */
fun newOkHttpCallTransport(config: CallConfig, client: OkHttpClient): CallTransport = OkHttpCallTransport(config, client)

/** Maps the app's [TokenSource] to the call domain's [CallTokens]. */
fun newCallTokens(source: TokenSource): CallTokens = object : CallTokens {
    override suspend fun token(): CallToken = try {
        CallToken.parse(source.token().reveal())
    } catch (e: de.subpath.jayantic.voice.ServiceException) {
        throw CallConnectException(ConnectFailure.UNAUTHORIZED, "no token: ${e.message}", e)
    }
}

private class OkHttpCallTransport(private val config: CallConfig, private val client: OkHttpClient) : CallTransport {
    override suspend fun connect(token: CallToken): CallConnection = suspendCancellableCoroutine { cont ->
        val request = Request.Builder()
            .url(config.url)
            .header("Authorization", "Bearer ${token.reveal()}")
            .header("Sec-WebSocket-Protocol", SUBPROTOCOL)
            .build()
        val connection = Connection()
        val socket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    connection.socket = webSocket
                    cont.resume(connection)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    decodeEvent(text)?.let(connection::offer)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    decodeAudio(bytes)?.let(connection::offer)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(NORMAL, null)
                    connection.finish(code)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = connection.finish(code)

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (connection.socket == null) {
                        if (cont.isActive) cont.resumeWithException(refused(response, t))
                    } else {
                        connection.finish(LOST)
                    }
                }
            },
        )
        cont.invokeOnCancellation { socket.cancel() }
    }

    /** The domain failure for an upgrade that did not succeed; the status says why. */
    private fun refused(response: Response?, t: Throwable): CallConnectException {
        val failure = when (response?.code) {
            401 -> ConnectFailure.UNAUTHORIZED
            403 -> ConnectFailure.NOT_ALLOWED
            400 -> ConnectFailure.PROTOCOL
            429, 503 -> ConnectFailure.BUSY
            else -> ConnectFailure.UNREACHABLE
        }
        val detail = response?.let { "HTTP ${it.code}" } ?: (t as? IOException)?.message ?: t.javaClass.simpleName
        return CallConnectException(failure, "call connection refused: $detail", t)
    }

    private class Connection : CallConnection {
        @Volatile var socket: WebSocket? = null
        private val incoming = Channel<ServerEvent>(Channel.UNLIMITED)
        private val finished = AtomicBoolean(false)

        override val events: Flow<ServerEvent> = incoming.receiveAsFlow()

        fun offer(event: ServerEvent) {
            if (!finished.get()) incoming.trySend(event)
        }

        fun finish(code: Int) {
            if (finished.compareAndSet(false, true)) {
                incoming.trySend(ServerEvent.Closed(code))
                incoming.close()
            }
        }

        override fun send(message: ClientMessage): Boolean = socket?.send(encode(message)) ?: false

        override fun sendAudio(samples: ShortArray): Boolean =
            socket?.send(ByteString.of(*encodeAudio(samples))) ?: false

        override fun close() {
            socket?.close(NORMAL, "bye")
        }
    }

    private companion object {
        const val NORMAL = 1000

        /** No close frame arrived: the connection broke (the protocol's local 1006). */
        const val LOST = 1006
    }
}
