package de.subpath.jayantic.phone

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.subpath.jayantic.BuildConfig
import de.subpath.jayantic.R
import de.subpath.jayantic.auth.AuthConfig
import de.subpath.jayantic.auth.SessionState
import de.subpath.jayantic.device.UrlStore
import de.subpath.jayantic.parts
import de.subpath.jayantic.remote.CallConfig
import de.subpath.jayantic.remote.GatewayConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Everything that can be set up (the login, the addresses of the services) and the reported answers. */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            JayanticTheme {
                val session by parts.auth.state.collectAsState()
                Scaffold { padding ->
                    Column(
                        modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineMedium)
                            OutlinedButton(onClick = ::finish) { Text(stringResource(R.string.call_back)) }
                        }
                        Account(session, ::signIn) { parts.scope.launch { parts.auth.signOut() } }
                        LoginSetting(
                            current = parts.providers.load(),
                            enabled = session !is SessionState.SigningIn,
                            onChange = ::changeProvider,
                        )
                        HorizontalDivider()
                        AddressSetting(
                            title = R.string.gateway_settings,
                            hint = R.string.gateway_url_hint,
                            saved = R.string.gateway_url_saved,
                            store = parts.gatewayUrls,
                            check = { GatewayConfig.parse(it) },
                        )
                        HorizontalDivider()
                        AddressSetting(
                            title = R.string.call_settings,
                            hint = R.string.call_url_hint,
                            saved = R.string.call_url_saved,
                            store = parts.callUrls,
                            check = { CallConfig.parse(it, allowCleartext = BuildConfig.DEBUG) },
                        )
                        HorizontalDivider()
                        ReportList(parts.reports)
                    }
                }
            }
        }
    }

    /** Runs on the application's scope: the browser round trip must outlive this screen. */
    private fun signIn() {
        // Not `this`: the toast may come after this screen is gone.
        val context = applicationContext
        parts.scope.launch {
            parts.auth.signIn(onFailedContext = Dispatchers.Main) {
                Toast.makeText(context, R.string.sign_in_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Signs out first, then saves: see [de.subpath.jayantic.auth.SwitchableAuth.changeProvider]. Null is the default. */
    private fun changeProvider(config: AuthConfig?) {
        val providers = parts.providers
        if ((config ?: AuthConfig.jayantic()).sameAs(providers.load())) {
            providers.save(config)
            return
        }
        parts.scope.launch { parts.auth.changeProvider { providers.save(config) } }
    }

    companion object {
        fun open(context: Context) {
            context.startActivity(Intent(context, SettingsActivity::class.java))
        }
    }
}

/** Who is signed in, and the sign-in and sign-out buttons. */
@Composable
private fun Account(session: SessionState, onSignIn: () -> Unit, onSignOut: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (session) {
            is SessionState.SignedIn -> {
                Text(
                    session.person?.let { stringResource(R.string.signed_in_as, it.name) } ?: stringResource(R.string.signed_in),
                    style = MaterialTheme.typography.bodyLarge,
                )
                OutlinedButton(onClick = onSignOut) { Text(stringResource(R.string.sign_out)) }
            }
            SessionState.SigningIn -> Text(stringResource(R.string.signing_in))
            SessionState.RefreshFailed -> {
                Text(stringResource(R.string.sign_in_refresh_failed))
                Button(onClick = onSignIn) { Text(stringResource(R.string.sign_in)) }
            }
            is SessionState.SignedOut -> {
                Text(stringResource(if (session.expired) R.string.sign_in_expired else R.string.sign_in_needed))
                Button(onClick = onSignIn) { Text(stringResource(R.string.sign_in)) }
            }
        }
    }
}

/** The provider to sign in with: what a self-hosted OpenID provider hands out for a public client. */
@Composable
private fun LoginSetting(current: AuthConfig, enabled: Boolean, onChange: (AuthConfig?) -> Unit) {
    var issuer by rememberSaveable { mutableStateOf(current.issuer.toString()) }
    var clientId by rememberSaveable { mutableStateOf(current.clientId.toString()) }
    var resource by rememberSaveable { mutableStateOf(current.resource.toString()) }
    var message by remember { mutableStateOf<String?>(null) }
    val invalid = stringResource(R.string.login_invalid, "")
    val done = stringResource(R.string.login_saved)
    Text(stringResource(R.string.login_settings), style = MaterialTheme.typography.titleMedium)
    for ((label, value, set) in listOf(
        Triple(R.string.login_issuer, issuer) { text: String -> issuer = text },
        Triple(R.string.login_client_id, clientId) { text: String -> clientId = text },
        Triple(R.string.login_resource, resource) { text: String -> resource = text },
    )) {
        OutlinedTextField(
            value = value,
            onValueChange = { set(it); message = null },
            label = { Text(stringResource(label)) },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Text(stringResource(R.string.login_redirect, current.redirect.toString()), style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = enabled, onClick = {
            message = try {
                onChange(AuthConfig.of(issuer, clientId, resource))
                done
            } catch (e: IllegalArgumentException) {
                invalid + e.message
            }
        }) { Text(stringResource(R.string.url_save)) }
        OutlinedButton(enabled = enabled, onClick = {
            val default = AuthConfig.jayantic()
            issuer = default.issuer.toString()
            clientId = default.clientId.toString()
            resource = default.resource.toString()
            onChange(null)
            message = done
        }) { Text(stringResource(R.string.url_default)) }
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

/**
 * One service address: the saved one, or the build's default when empty. [check] throws
 * [IllegalArgumentException] for an address that must not be saved.
 */
@Composable
private fun AddressSetting(title: Int, hint: Int, saved: Int, store: UrlStore, check: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(store.saved().orEmpty()) }
    var message by remember { mutableStateOf<String?>(null) }
    val invalid = stringResource(R.string.url_invalid, "")
    val done = stringResource(saved)
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; message = null },
        placeholder = { Text(stringResource(hint)) },
        singleLine = true,
        // An address: no autocorrect, and the keyboard for URLs.
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            message = try {
                check(text)
                store.save(text)
                done
            } catch (e: IllegalArgumentException) {
                invalid + e.message
            }
        }) { Text(stringResource(R.string.url_save)) }
        OutlinedButton(onClick = { text = ""; store.save(null); message = done }) {
            Text(stringResource(R.string.url_default))
        }
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}
