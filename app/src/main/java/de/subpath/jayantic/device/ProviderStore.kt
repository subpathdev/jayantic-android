package de.subpath.jayantic.device

import android.content.Context
import de.subpath.jayantic.auth.AuthConfig
import de.subpath.jayantic.auth.ProviderStore

/** The provider in private preferences. None of it is secret. */
fun newProviderStore(context: Context): ProviderStore = PreferencesProviderStore(
    context.applicationContext.getSharedPreferences("login_provider", Context.MODE_PRIVATE),
)

private class PreferencesProviderStore(private val prefs: android.content.SharedPreferences) : ProviderStore {
    override fun load(): AuthConfig {
        val issuer = prefs.getString(ISSUER, null)
        val clientId = prefs.getString(CLIENT_ID, null)
        val resource = prefs.getString(RESOURCE, null)
        if (issuer == null || clientId == null || resource == null) return AuthConfig.jayantic()
        return try {
            AuthConfig.of(issuer, clientId, resource)
        } catch (e: IllegalArgumentException) {
            AuthConfig.jayantic()
        }
    }

    override fun save(config: AuthConfig?) {
        prefs.edit().apply {
            if (config == null) {
                clear()
            } else {
                putString(ISSUER, config.issuer.toString())
                putString(CLIENT_ID, config.clientId.toString())
                putString(RESOURCE, config.resource.toString())
            }
        }.apply()
    }

    private companion object {
        const val ISSUER = "issuer"
        const val CLIENT_ID = "client_id"
        const val RESOURCE = "resource"
    }
}
