package de.subpath.jayantic.phone

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import de.subpath.jayantic.R
import de.subpath.jayantic.parts
import de.subpath.jayantic.report.ReportReason
import de.subpath.jayantic.report.ReportStoreException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The button under an answer. */
@Composable
fun ReportAnswerButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.report_answer)) }
}

/**
 * The dialog that asks for the reason. Returns the function that opens it for an answer.
 *
 * Call it at the top of a screen, not next to the button: the card or the answer may leave the
 * screen (scrolling, the next turn of a call) while the dialog is open. The answer is the one
 * shown at the tap.
 */
@Composable
fun rememberReportDialog(): (String) -> Unit {
    var answer by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current.applicationContext
    answer?.let { reported ->
        AlertDialog(
            onDismissRequest = { answer = null },
            title = { Text(stringResource(R.string.report_answer)) },
            text = {
                Column {
                    Text(stringResource(R.string.report_explanation))
                    for (reason in ReportReason.entries) {
                        TextButton(onClick = {
                            answer = null
                            val parts = context.parts
                            // On the application's scope: saving outlives the screen.
                            parts.scope.launch(Dispatchers.IO) {
                                val message = try {
                                    parts.reports.file(reported, reason)
                                    R.string.report_saved
                                } catch (e: ReportStoreException) {
                                    R.string.report_failed
                                }
                                withContext(Dispatchers.Main) { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
                            }
                        }) { Text(stringResource(reason.label())) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { answer = null }) { Text(stringResource(R.string.report_cancel)) } },
        )
    }
    return { answer = it }
}

/** The name of a reason on screen. */
fun ReportReason.label(): Int = when (this) {
    ReportReason.OFFENSIVE -> R.string.report_offensive
    ReportReason.WRONG_OR_HARMFUL -> R.string.report_wrong_or_harmful
    ReportReason.OTHER -> R.string.report_other
}
