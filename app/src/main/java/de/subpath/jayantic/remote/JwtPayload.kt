package de.subpath.jayantic.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.util.Base64

/**
 * The claims of a JWT, read without checking the signature: the app got the token from the
 * token endpoint over TLS and only reads who it is for and when it ends. The service that
 * receives the token does the real validation. Never put the token or the claims' values other
 * than the audience into a log.
 */
internal class JwtPayload private constructor(private val claims: JsonObject) {
    /** The `aud` claim, which is a string or a list of strings. */
    val audiences: List<String>
        get() = when (val aud = claims["aud"]) {
            is JsonPrimitive -> listOfNotNull(aud.contentOrNull)
            is JsonArray -> aud.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            else -> emptyList()
        }

    val expiresAt: Instant? get() = claims["exp"]?.let { (it as? JsonPrimitive)?.longOrNull }?.let(Instant::ofEpochSecond)

    /** `name`, else `preferred_username`, if non-blank. */
    val displayName: String?
        get() = listOf("name", "preferred_username")
            .firstNotNullOfOrNull { (claims[it] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }

    /** Which claims are there, for a log line that must not show values. */
    val claimNames: Set<String> get() = claims.keys

    companion object {
        /** Null if [jwt] is not a JWT (an opaque token, for one). */
        fun parse(jwt: String): JwtPayload? {
            val parts = jwt.split('.')
            if (parts.size != 3) return null
            return try {
                val json = Base64.getUrlDecoder().decode(parts[1]).toString(Charsets.UTF_8)
                JwtPayload(Json.parseToJsonElement(json).jsonObject)
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: kotlinx.serialization.SerializationException) {
                null
            }
        }
    }
}
