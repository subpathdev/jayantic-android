package de.subpath.jayantic.device

import android.os.Build

/**
 * The runtime permission Android 17 (API 37) requires before an app may connect to addresses on the
 * local network. The home gateway lives on the LAN, so without it every turn fails with a connect
 * timeout. Older Android versions have no such permission.
 */
object LocalNetwork {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    /** The permissions to request on this device: the local-network one from API 37 on, else none. */
    fun required(sdkInt: Int = Build.VERSION.SDK_INT): List<String> =
        if (sdkInt >= FIRST_API_WITH_PERMISSION) listOf(PERMISSION) else emptyList()

    private const val FIRST_API_WITH_PERMISSION = 37
}
