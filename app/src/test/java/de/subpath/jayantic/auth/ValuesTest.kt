package de.subpath.jayantic.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ValuesTest {
    @Test
    fun `issuer and resource need https`() {
        assertEquals("https://id.subpath.de", Issuer.parse("https://id.subpath.de").toString())
        assertEquals("https://mcp.subpath.de/voice", Resource.parse("https://mcp.subpath.de/voice").toString())
        for (bad in listOf("", "http://id.subpath.de", "id.subpath.de", "https://id.subpath.de?x=1", "https:// bad")) {
            assertThrows(bad, IllegalArgumentException::class.java) { Issuer.parse(bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { Resource.parse("http://mcp.subpath.de/voice") }
        assertThrows(IllegalArgumentException::class.java) { Resource.parse("https://mcp.subpath.de/voice#x") }
    }

    @Test
    fun `client id and person are never blank`() {
        assertThrows(IllegalArgumentException::class.java) { ClientId.parse("") }
        assertThrows(IllegalArgumentException::class.java) { ClientId.parse("a b") }
        assertThrows(IllegalArgumentException::class.java) { Person.parse("  ") }
        assertEquals("Jan", Person.parse(" Jan ").name)
    }

    @Test
    fun `redirect uri keeps its scheme`() {
        assertEquals("de.subpath.jayantic", RedirectUri.parse("de.subpath.jayantic:/oauth2redirect").scheme)
        assertThrows(IllegalArgumentException::class.java) { RedirectUri.parse("/oauth2redirect") }
    }

    @Test
    fun `scopes need openid and know offline access`() {
        val scopes = Scopes.parse("openid  offline_access openid")
        assertEquals("openid offline_access", scopes.toString())
        assertTrue(scopes.offline)
        assertFalse(Scopes.parse("openid").offline)
        assertThrows(IllegalArgumentException::class.java) { Scopes.parse("profile") }
        assertThrows(IllegalArgumentException::class.java) { Scopes.parse("") }
    }

    @Test
    fun `tokens are checked`() {
        assertThrows(IllegalArgumentException::class.java) { BearerToken.parse("a b") }
        assertThrows(IllegalArgumentException::class.java) { RefreshToken.parse("") }
    }
}
