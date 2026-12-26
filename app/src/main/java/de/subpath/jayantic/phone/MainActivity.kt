package de.subpath.jayantic.phone

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import de.subpath.jayantic.device.LocalNetwork
import de.subpath.jayantic.parts
import de.subpath.jayantic.label
import de.subpath.jayantic.voice.TurnResult
import java.time.Instant

/** Phone screen: a large microphone button that starts a voice turn, its status and the recent results. */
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
        val turn = parts.turn
        setContent {
            MaterialTheme {
                val results by log.results.collectAsState()
                val status by turn.status.collectAsState()
                VoiceScreen(status.label(this), results, onStart = ::startSession, onCall = { CallActivity.open(this) })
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
        val REQUIRED = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS) +
            LocalNetwork.required()
    }
}

@Composable
private fun VoiceScreen(status: String?, results: List<TurnResult>, onStart: () -> Unit, onCall: () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Row(
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                MicButton(
                    onClick = onStart,
                    enabled = status == null,
                    label = status ?: stringResource(R.string.ask),
                    icon = R.drawable.ic_mic,
                    description = stringResource(R.string.ask),
                )
                MicButton(
                    onClick = onCall,
                    enabled = true,
                    label = stringResource(R.string.call),
                    icon = R.drawable.ic_call,
                    description = stringResource(R.string.call),
                )
            }
            if (results.isEmpty()) {
                Text(stringResource(R.string.no_results))
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(results) { TurnCard(it) }
            }
        }
    }
}

/** What was said and answered (on the phone only), and the measurements. */
@Composable
private fun TurnCard(result: TurnResult) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        result.transcript?.let { Text(stringResource(R.string.you_said, it.text), style = MaterialTheme.typography.bodyMedium) }
        result.answerText?.let { Text(stringResource(R.string.answer, it), style = MaterialTheme.typography.bodyMedium) }
        Text(result.summary(), style = MaterialTheme.typography.bodySmall)
    }
}

/** A large round microphone button, easy to hit without looking. */
@Composable
private fun MicButton(
    onClick: () -> Unit,
    enabled: Boolean,
    label: String,
    icon: Int,
    description: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(128.dp)) {
            Icon(
                painter = painterResource(icon),
                contentDescription = description,
                modifier = Modifier.size(64.dp),
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}
