package de.subpath.jayantic.remote

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Where the call service is. A plain settings record; [parse] checks it.
 *
 * @property url the WebSocket endpoint, e.g. `wss://mcp.subpath.de/voice/v1/call`, stored as the
 *   equivalent http(s) URL because that is what OkHttp's request builder takes.
 */
class CallConfig private constructor(val url: HttpUrl) {
    /** True for `ws://`: only for a development service on the home network. */
    val cleartext: Boolean get() = !url.isHttps

    override fun toString(): String = "CallConfig(${if (cleartext) "ws" else "wss"}://${url.host}:${url.port}${url.encodedPath})"

    companion object {
        /** The path of the call endpoint, appended when the address names only a host. */
        const val PATH = "/v1/call"

        /**
         * Builds the config from an address: `wss://host/voice/v1/call`, or `ws://` if
         * [allowCleartext] (development builds). A bare host with no path gets [PATH]. Returns null
         * if [text] is blank; throws [IllegalArgumentException] for a malformed or disallowed value.
         */
        fun parse(text: String, allowCleartext: Boolean = false): CallConfig? {
            val raw = text.trim()
            if (raw.isEmpty()) return null
            val http = when {
                raw.startsWith("wss://", ignoreCase = true) -> "https://" + raw.substring(6)
                raw.startsWith("ws://", ignoreCase = true) -> "http://" + raw.substring(5)
                else -> throw IllegalArgumentException("the call URL must start with wss://")
            }
            val url = requireNotNull(http.toHttpUrlOrNull()) { "call URL is not a URL" }
            require(url.isHttps || allowCleartext) { "ws:// is only allowed in debug builds, use wss://" }
            val full = if (url.encodedPath == "/") url.newBuilder().encodedPath(PATH).build() else url
            return CallConfig(full)
        }
    }
}
