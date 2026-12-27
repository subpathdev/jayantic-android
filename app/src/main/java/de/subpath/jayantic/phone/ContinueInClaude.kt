package de.subpath.jayantic.phone

import android.widget.Toast
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import de.subpath.jayantic.R
import de.subpath.jayantic.device.newIntentShareStarter
import de.subpath.jayantic.handoff.HandoffResult
import de.subpath.jayantic.handoff.newClaudeHandoff
import de.subpath.jayantic.voice.Transcript

/** Opens what was said as a chat in the Claude app. */
@Composable
internal fun ContinueInClaudeButton(transcript: Transcript) {
    val context = LocalContext.current
    val handoff = remember(context) { newClaudeHandoff(newIntentShareStarter(context)) }
    OutlinedButton(
        onClick = {
            if (handoff.open(transcript) == HandoffResult.APP_MISSING) {
                Toast.makeText(context, R.string.claude_app_missing, Toast.LENGTH_LONG).show()
            }
        },
    ) { Text(stringResource(R.string.continue_in_claude)) }
}
