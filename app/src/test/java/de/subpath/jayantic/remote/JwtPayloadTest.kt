package de.subpath.jayantic.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.util.Base64

class JwtPayloadTest {
    private fun jwt(payload: String): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        return listOf("""{"alg":"RS256"}""", payload, "sig").joinToString(".") { enc.encodeToString(it.toByteArray()) }
    }

    @Test
    fun `reads a single audience and the expiry`() {
        val p = JwtPayload.parse(jwt("""{"aud":"https://mcp.subpath.de/voice","exp":1798279200}"""))!!
        assertEquals(listOf("https://mcp.subpath.de/voice"), p.audiences)
        assertEquals(Instant.ofEpochSecond(1798279200), p.expiresAt)
    }

    @Test
    fun `reads a list of audiences`() {
        val p = JwtPayload.parse(jwt("""{"aud":["a","https://mcp.subpath.de/voice"]}"""))!!
        assertEquals(listOf("a", "https://mcp.subpath.de/voice"), p.audiences)
    }

    @Test
    fun `name wins over preferred_username and blank names are skipped`() {
        assertEquals("Jan U", JwtPayload.parse(jwt("""{"name":"Jan U","preferred_username":"jan"}"""))!!.displayName)
        assertEquals("jan", JwtPayload.parse(jwt("""{"name":" ","preferred_username":"jan"}"""))!!.displayName)
        assertNull(JwtPayload.parse(jwt("""{"sub":"x"}"""))!!.displayName)
    }

    @Test
    fun `an opaque or damaged token is not a JWT`() {
        assertNull(JwtPayload.parse("opaque-token"))
        assertNull(JwtPayload.parse("a.%%%.c"))
        assertNull(JwtPayload.parse(jwt("not json")))
        assertEquals(emptyList<String>(), JwtPayload.parse(jwt("{}"))!!.audiences)
    }
}
