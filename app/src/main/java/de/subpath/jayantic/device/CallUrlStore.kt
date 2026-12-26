package de.subpath.jayantic.device

import android.content.Context

/** The call service address the user chose in the settings; null means the build's default. */
interface CallUrlStore {
    fun saved(): String?

    /** Saves [url]; null or blank goes back to the default. */
    fun save(url: String?)
}

fun newCallUrlStore(context: Context): CallUrlStore = PreferencesCallUrlStore(
    context.applicationContext.getSharedPreferences("call", Context.MODE_PRIVATE),
)

private class PreferencesCallUrlStore(private val prefs: android.content.SharedPreferences) : CallUrlStore {
    override fun saved(): String? = prefs.getString(KEY, null)?.takeIf { it.isNotBlank() }

    override fun save(url: String?) {
        prefs.edit().apply { if (url.isNullOrBlank()) remove(KEY) else putString(KEY, url.trim()) }.apply()
    }

    private companion object {
        const val KEY = "url"
    }
}
