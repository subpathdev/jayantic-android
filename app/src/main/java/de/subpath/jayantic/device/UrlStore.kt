package de.subpath.jayantic.device

import android.content.Context

/** A service address the user chose in the settings; null means the build's default. */
interface UrlStore {
    fun saved(): String?

    /** Saves [url]; null or blank goes back to the default. */
    fun save(url: String?)
}

fun newCallUrlStore(context: Context): UrlStore = preferencesStore(context, "call")

fun newGatewayUrlStore(context: Context): UrlStore = preferencesStore(context, "gateway")

private fun preferencesStore(context: Context, name: String): UrlStore = PreferencesUrlStore(
    context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE),
)

private class PreferencesUrlStore(private val prefs: android.content.SharedPreferences) : UrlStore {
    override fun saved(): String? = prefs.getString(KEY, null)?.takeIf { it.isNotBlank() }

    override fun save(url: String?) {
        prefs.edit().apply { if (url.isNullOrBlank()) remove(KEY) else putString(KEY, url.trim()) }.apply()
    }

    private companion object {
        const val KEY = "url"
    }
}
