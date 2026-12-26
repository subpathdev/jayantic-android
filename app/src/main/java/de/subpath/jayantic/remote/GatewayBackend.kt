package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.Backend
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Asks the gateway for the model list. The gateway answers it from Ollama on the home server,
 * and its waker sends Wake-on-LAN first if the server is off, so the call returns once the
 * server is up. Cheap when it is already up: the list doesn't load a model.
 */
internal class GatewayBackend(
    private val config: GatewayConfig,
    private val tokens: TokenSource,
    private val client: OkHttpClient,
) : Backend {
    override suspend fun prepare() {
        val request = Request.Builder()
            .url(config.baseUrl.resolve("v1/models")!!)
            .authorized(tokens)
            .get()
            .build()
        client.send(request).close()
    }
}
