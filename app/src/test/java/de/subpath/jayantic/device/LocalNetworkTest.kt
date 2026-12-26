package de.subpath.jayantic.device

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalNetworkTest {
    @Test
    fun `requests the permission from API 37`() {
        assertEquals(listOf(LocalNetwork.PERMISSION), LocalNetwork.required(sdkInt = 37))
        assertEquals(listOf(LocalNetwork.PERMISSION), LocalNetwork.required(sdkInt = 38))
    }

    @Test
    fun `requests nothing before API 37`() {
        assertEquals(emptyList<String>(), LocalNetwork.required(sdkInt = 36))
        assertEquals(emptyList<String>(), LocalNetwork.required(sdkInt = 34))
    }
}
