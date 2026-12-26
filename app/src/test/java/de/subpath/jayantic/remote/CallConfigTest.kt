package de.subpath.jayantic.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CallConfigTest {
    @Test
    fun `wss addresses are kept`() {
        val c = CallConfig.parse("wss://mcp.subpath.de/voice/v1/call")!!
        assertEquals("https://mcp.subpath.de/voice/v1/call", c.url.toString())
        assertFalse(c.cleartext)
    }

    @Test
    fun `a bare host gets the call path`() {
        assertEquals("/v1/call", CallConfig.parse("wss://call.example")!!.url.encodedPath)
    }

    @Test
    fun `blank means not configured`() {
        assertNull(CallConfig.parse("   "))
    }

    @Test
    fun `ws needs the debug switch`() {
        val c = CallConfig.parse("ws://192.168.1.5:8080/v1/call", allowCleartext = true)!!
        assertTrue(c.cleartext)
        assertEquals(8080, c.url.port)
        for (text in listOf("ws://192.168.1.5:8080/v1/call", "https://x/v1/call", "nonsense")) {
            try {
                CallConfig.parse(text)
                fail("$text should be refused")
            } catch (_: IllegalArgumentException) {
            }
        }
    }
}
