package de.subpath.jayantic.device

import de.subpath.jayantic.call.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallRoutePolicyTest {
    private fun choose(vararg kinds: DeviceKind): DeviceKind? =
        chooseCommunicationDevice(kinds.toList())?.let { kinds[it] }

    @Test
    fun `a Bluetooth headset wins over everything`() {
        assertEquals(DeviceKind.BLUETOOTH, choose(DeviceKind.EARPIECE, DeviceKind.SPEAKER, DeviceKind.WIRED_HEADSET, DeviceKind.BLUETOOTH))
    }

    @Test
    fun `a wired headset wins over the phone's own speaker`() {
        assertEquals(DeviceKind.WIRED_HEADSET, choose(DeviceKind.EARPIECE, DeviceKind.SPEAKER, DeviceKind.WIRED_HEADSET))
    }

    @Test
    fun `without a headset the loudspeaker is used, not the earpiece`() {
        assertEquals(DeviceKind.SPEAKER, choose(DeviceKind.EARPIECE, DeviceKind.SPEAKER))
        assertEquals(DeviceKind.EARPIECE, choose(DeviceKind.EARPIECE))
    }

    @Test
    fun `no usable device means no choice, not a crash`() {
        assertNull(chooseCommunicationDevice(emptyList()))
        assertNull(chooseCommunicationDevice(listOf(DeviceKind.OTHER)))
    }

    @Test
    fun `only headsets count as no acoustic path`() {
        assertEquals(listOf(true, true, false, false, false), DeviceKind.entries.map { it.route.headset })
        assertEquals(Route.HEADSET, DeviceKind.BLUETOOTH.route)
    }
}
