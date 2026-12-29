package de.subpath.jayantic.phone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.subpath.jayantic.R
import de.subpath.jayantic.call.CallState
import de.subpath.jayantic.call.CallStatus
import de.subpath.jayantic.device.LocalNetwork
import de.subpath.jayantic.parts
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

/**
 * The call screen: start and hang up, what the call is doing, a level meter and the last words.
 * The call itself lives in [CallService], so leaving the screen (or switching it off) doesn't end it.
 */
class CallActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted[Manifest.permission.RECORD_AUDIO] == true) CallService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runner = parts.call
        setContent {
            JayanticTheme {
                val status by runner.status.collectAsState()
                val level by runner.level.collectAsState()
                CallScreen(
                    status = status,
                    level = level.value.toFloat(),
                    onStart = ::startCall,
                    onHangUp = { CallService.hangUp(this) },
                    onBack = ::finish,
                )
            }
        }
    }

    private fun startCall() {
        val missing = REQUIRED.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            CallService.start(this)
            // Ask for the optional ones (notifications, Bluetooth, local network) without blocking the call.
            if (missing.isNotEmpty() && !askedOptional) {
                askedOptional = true
                permissions.launch(missing.toTypedArray())
            }
        } else {
            permissions.launch(missing.toTypedArray())
        }
    }

    private var askedOptional = false

    companion object {
        private val REQUIRED = listOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) + LocalNetwork.required()

        fun open(context: Context) {
            context.startActivity(Intent(context, CallActivity::class.java))
        }
    }
}

@Composable
private fun CallScreen(
    status: CallStatus,
    level: Float,
    onStart: () -> Unit,
    onHangUp: () -> Unit,
    onBack: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val report = rememberReportDialog()
    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.call_title), style = MaterialTheme.typography.headlineMedium)
                OutlinedButton(onClick = onBack) { Text(stringResource(R.string.call_back)) }
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val inCall = status.active
                FilledIconButton(
                    onClick = if (inCall) onHangUp else onStart,
                    modifier = Modifier.size(140.dp),
                    colors = if (inCall) {
                        IconButtonDefaults.filledIconButtonColors(
                            containerColor = HANG_UP_RED,
                            contentColor = Color.White,
                        )
                    } else {
                        IconButtonDefaults.filledIconButtonColors()
                    },
                ) {
                    Icon(
                        painterResource(R.drawable.ic_call),
                        contentDescription = stringResource(if (inCall) R.string.call_hang_up else R.string.call_start),
                        modifier = Modifier.size(64.dp),
                    )
                }
                Text(stringResource(if (inCall) R.string.call_hang_up else R.string.call_start), style = MaterialTheme.typography.titleMedium)
                Text(status.state.label(context), style = MaterialTheme.typography.titleLarge)
                Elapsed(status.startedAt, status.ended != null || status.state == CallState.IDLE)
            }
            if (status.active) {
                Text(stringResource(R.string.call_level), style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(progress = { level }, modifier = Modifier.fillMaxWidth())
            }
            status.notice?.let { Text(it.label(context), color = MaterialTheme.colorScheme.tertiary) }
            status.ended?.let { Text(it.label(context), color = MaterialTheme.colorScheme.error) }
            status.audioInfo(context)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            status.firstAudio?.let { Text(stringResource(R.string.call_first_audio, it.toMillis()), style = MaterialTheme.typography.bodySmall) }
            status.transcript?.let { Text(stringResource(R.string.you_said, it), style = MaterialTheme.typography.bodyLarge) }
            status.reply?.let {
                Text(stringResource(R.string.answer, it), style = MaterialTheme.typography.bodyLarge)
                ReportAnswerButton { report(it) }
            }
        }
    }
}

/** The same red in the light and the dark theme: the dark scheme's error colour is a pale pink. */
private val HANG_UP_RED = Color(0xFFB3261E)

/** Ticks once a second while the call runs; keeps the last value when it ended. */
@Composable
private fun Elapsed(startedAt: Instant?, finished: Boolean) {
    if (startedAt == null) return
    var seconds by remember(startedAt) { mutableLongStateOf(Duration.between(startedAt, Instant.now()).seconds) }
    LaunchedEffect(startedAt, finished) {
        while (!finished) {
            seconds = Duration.between(startedAt, Instant.now()).seconds
            delay(1_000)
        }
        seconds = Duration.between(startedAt, Instant.now()).seconds
    }
    Text(stringResource(R.string.call_elapsed, formatElapsed(seconds)), style = MaterialTheme.typography.bodyMedium)
}
