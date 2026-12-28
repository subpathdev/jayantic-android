package de.subpath.jayantic.remote

import de.subpath.jayantic.voice.ServiceException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SwitchingGatewayTest {
    private var address = ""
    private val connected = mutableListOf<String>()
    private val gateway = newSwitchingGateway({ address }) { config ->
        connected += config.baseUrl.host
        newUnconfiguredGateway(config.baseUrl.host)
    }

    private fun reason(): String? =
        assertThrows(ServiceException::class.java) { runTest { gateway.backend.prepare() } }.message

    @Test
    fun followsTheAddressAndReconnectsOnlyOnChange() {
        address = "https://one.example/"
        assertEquals("one.example", reason())
        assertEquals("one.example", reason())
        address = "https://two.example/"
        assertEquals("two.example", reason())
        assertEquals(listOf("one.example", "two.example"), connected)
    }

    @Test
    fun saysWhenThereIsNoUsableAddress() {
        assertEquals("not configured", reason())
        address = "http://plain.example/"
        assertEquals("invalid gateway address: the gateway must be reached over HTTPS", reason())
        assertEquals(emptyList<String>(), connected)
    }
}
