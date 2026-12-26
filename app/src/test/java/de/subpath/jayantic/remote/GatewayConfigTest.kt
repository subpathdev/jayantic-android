package de.subpath.jayantic.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class GatewayConfigTest {
    @Test
    fun `a missing address means not configured`() {
        assertNull(GatewayConfig.parse(""))
        assertNull(GatewayConfig.parse("  "))
    }

    @Test
    fun `parses a valid address with the default models`() {
        val config = GatewayConfig.parse(" https://gw.example/ ")!!
        assertEquals("gw.example", config.baseUrl.host)
        assertEquals("gemma4:12b-it-q4_K_M", config.chatModel.name)
        assertEquals(SpeechVoice.AUTO, config.speechVoice)
        assertEquals(ReasoningEffort.NONE, config.reasoningEffort)
    }

    @Test
    fun `rejects plain HTTP and malformed values`() {
        assertThrows(IllegalArgumentException::class.java) { GatewayConfig.parse("http://gw.example/") }
        assertThrows(IllegalArgumentException::class.java) { GatewayConfig.parse("not a url") }
        assertThrows(IllegalArgumentException::class.java) { ModelName.parse(" gemma4") }
        assertThrows(IllegalArgumentException::class.java) { SpeechVoice.parse(" ") }
    }

    @Test
    fun `tokens are checked and never print`() {
        assertThrows(IllegalArgumentException::class.java) { AccessToken.parse("a b") }
        assertThrows(IllegalArgumentException::class.java) { AccessToken.parse("") }
        val token = AccessToken.parse("s3cret")
        assertEquals("AccessToken(redacted)", token.toString())
        assertFalse(newStaticTokenSource(token).toString().contains("s3cret"))
    }

    @Test
    fun `reasoning effort uses the gateway's words`() {
        assertEquals(listOf("none", "low", "medium", "high"), ReasoningEffort.entries.map { it.wire })
    }
}
