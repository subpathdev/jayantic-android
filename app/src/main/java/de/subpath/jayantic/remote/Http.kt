package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.ServiceException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** JSON as the gateway's services speak it: unknown fields are ignored, nulls left out. */
internal val wireJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

/**
 * An HTTP client for the gateway. The read timeout is long because the first request after the
 * backend slept waits for it to wake; the domain sets the real limits per stage.
 */
fun newGatewayHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(180, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .build()

/** Adds the `Authorization` header with a token that is valid now. */
internal suspend fun Request.Builder.authorized(tokens: TokenSource): Request.Builder =
    header("Authorization", tokens.token().header())

/**
 * Runs [request] off the main thread and returns the response if it is 2xx. Cancelling the
 * coroutine interrupts the call. Network errors and other statuses become [ServiceException].
 */
internal suspend fun OkHttpClient.send(request: Request): Response {
    val response = blocking { newCall(request).execute() }
    if (!response.isSuccessful) {
        val detail = blocking { response.use { it.peekBody(MAX_ERROR_BYTES).string() } }
        throw ServiceException("HTTP ${response.code}${detail.oneLine()}")
    }
    return response
}

/**
 * Runs blocking I/O on the IO dispatcher, interruptible by cancellation. I/O errors become
 * [ServiceException] unless the coroutine was cancelled.
 */
internal suspend fun <T> blocking(block: () -> T): T =
    try {
        runInterruptible(Dispatchers.IO, block)
    } catch (e: IOException) {
        currentCoroutineContext().ensureActive()
        throw ServiceException("network: ${e.message ?: e.javaClass.simpleName}", e)
    }

private fun String.oneLine(): String {
    val text = replace(Regex("\\s+"), " ").trim().take(200)
    return if (text.isEmpty()) "" else ": $text"
}

private const val MAX_ERROR_BYTES = 1024L
