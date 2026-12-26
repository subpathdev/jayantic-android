package de.subpath.jayantic.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import de.subpath.jayantic.R

/** Entry point for Android Auto. */
class JayanticCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator {
        // Debug builds accept any host, so the desktop head unit works. Release builds only
        // accept the known Android Auto and Android Automotive hosts (res/values/hosts_allowlist.xml).
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        return if (debuggable) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(R.array.car_hosts_allowlist)
                .build()
        }
    }

    override fun onCreateSession(): Session = VoiceCarSession()
}

private class VoiceCarSession : Session() {
    private val call by lazy { CarCall(carContext) }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = call.release()
        })
    }

    override fun onCreateScreen(intent: Intent): Screen = VoiceScreen(carContext, call)
}
