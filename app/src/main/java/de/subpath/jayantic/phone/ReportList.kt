package de.subpath.jayantic.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.subpath.jayantic.R
import de.subpath.jayantic.report.Report
import de.subpath.jayantic.report.ReportStoreException
import de.subpath.jayantic.report.Reports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The reported answers, newest first, each with a button to delete it. */
@Composable
fun ReportList(reports: Reports) {
    var shown by remember { mutableStateOf<List<Report>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun update(change: Reports.() -> Unit) {
        try {
            shown = withContext(Dispatchers.IO) {
                reports.change()
                reports.all()
            }
            failed = false
        } catch (e: ReportStoreException) {
            failed = true
        }
    }
    LaunchedEffect(reports) { update {} }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.reports_title), style = MaterialTheme.typography.titleMedium)
        if (failed) Text(stringResource(R.string.reports_failed), color = MaterialTheme.colorScheme.error)
        if (shown?.isEmpty() == true) Text(stringResource(R.string.reports_none))
        val time = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault())
        for (report in shown.orEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${time.format(report.time)} · ${stringResource(report.reason.label())}",
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(report.answer.text(), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { scope.launch { update { delete(report.id) } } }) {
                    Text(stringResource(R.string.report_delete))
                }
            }
        }
    }
}
