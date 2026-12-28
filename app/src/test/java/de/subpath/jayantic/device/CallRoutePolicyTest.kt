package de.subpath.jayantic.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRoutePolicyTest {
    @Test
    fun `without a headset the loudspeaker is used, not the earpiece`() {
        assertTrue(preferSpeaker(EndpointKind.EARPIECE, listOf(EndpointKind.EARPIECE, EndpointKind.SPEAKER)))
        assertFalse(preferSpeaker(EndpointKind.EARPIECE, listOf(EndpointKind.EARPIECE)))
    }

    @Test
    fun `the car or a headset is left as it is`() {
        for (kind in listOf(EndpointKind.BLUETOOTH, EndpointKind.WIRED_HEADSET, EndpointKind.SPEAKER, EndpointKind.OTHER)) {
            assertFalse(preferSpeaker(kind, listOf(kind, EndpointKind.EARPIECE, EndpointKind.SPEAKER)))
        }
    }

    @Test
    fun `only headsets count as no acoustic path`() {
        assertEquals(listOf(true, true, false, false, false), EndpointKind.entries.map { it.route.headset })
    }
}
