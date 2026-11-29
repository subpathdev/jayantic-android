package de.subpath.jayantic.phone

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.subpath.jayantic.R
import de.subpath.jayantic.parts
import de.subpath.jayantic.voice.SessionResult
import java.time.Instant

/** Phone screen: a large microphone button that starts a test session, and the recent results. */
class MainActivity : ComponentActivity() {
    private var pendingRequest: Instant? = null

    private val permissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        val requestedAt = pendingRequest ?: return@registerForActivityResult
        pendingRequest = null
        if (granted[Manifest.permission.RECORD_AUDIO] == true) {
            VoiceSessionService.start(this, requestedAt)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val log = parts.log
        setContent {
            MaterialTheme {
                val results by log.results.collectAsState()
                VoiceTestScreen(results, onStart = ::startSession)
            }
        }
    }

    private fun startSession() {
        val requestedAt = Instant.now()
        val missing = REQUIRED.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            VoiceSessionService.start(this, requestedAt)
        } else {
            pendingRequest = requestedAt
            permissions.launch(missing.toTypedArray())
        }
    }

    private companion object {
        val REQUIRED = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
    }
}

@Composable
private fun VoiceTestScreen(results: List<SessionResult>, onStart: () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            MicButton(onStart, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 24.dp))
            if (results.isEmpty()) {
                Text(stringResource(R.string.no_results))
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(results) { Text(it.summary(), style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

/** A large round microphone button, easy to hit without looking. */
@Composable
private fun MicButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(onClick = onClick, modifier = Modifier.size(160.dp)) {
            Icon(
                painter = painterResource(R.drawable.ic_mic),
                contentDescription = stringResource(R.string.start_voice_test),
                modifier = Modifier.size(80.dp),
            )
        }
        Text(
            stringResource(R.string.start_voice_test),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}
