package de.subpath.jayantic.phone

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import de.subpath.jayantic.parts

/**
 * No screen of its own: starts the browser login that [de.subpath.jayantic.remote.BrowserHandoff]
 * holds, hands the browser's result back and closes. If the process was killed while the
 * browser was open there is nothing waiting and it just closes; the person taps Sign in again.
 */
class SignInActivity : ComponentActivity() {
    private val browser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        parts.signInHandoff.deliver(result.data)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // the result of the running browser arrives through [browser]
        val intent = parts.signInHandoff.take()
        if (intent == null) {
            finish()
            return
        }
        browser.launch(intent)
    }
}
