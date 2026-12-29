package de.subpath.jayantic.device

import android.content.Context
import de.subpath.jayantic.report.Report
import de.subpath.jayantic.report.ReportId
import de.subpath.jayantic.report.ReportReason
import de.subpath.jayantic.report.ReportStore
import de.subpath.jayantic.report.ReportStoreException
import de.subpath.jayantic.report.ReportedAnswer
import de.subpath.jayantic.report.restoreReport
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * The reports in one file in the app's private storage, excluded from backup and device transfer
 * like everything else there (`data_extraction_rules.xml`, `allowBackup=false`).
 */
fun newFileReportStore(context: Context): ReportStore =
    fileReportStore(File(context.applicationContext.filesDir, "reports.v1.json"))

internal fun fileReportStore(file: File): ReportStore = FileReportStore(file)

private class FileReportStore(private val file: File) : ReportStore {
    @Serializable
    private class Contents(val reports: List<Entry>)

    @Serializable
    private class Entry(val id: String, val time: String, val reason: String, val answer: String)

    override fun load(): List<Report> {
        val text = try {
            if (!file.exists()) return emptyList()
            file.readText()
        } catch (e: IOException) {
            throw ReportStoreException("reports not readable", e)
        }
        val contents = try {
            Json.decodeFromString(Contents.serializer(), text)
        } catch (e: SerializationException) {
            // The message may quote the file, so it is not passed on. A damaged file counts as empty.
            return emptyList()
        } catch (e: IllegalArgumentException) {
            return emptyList()
        }
        return contents.reports.mapNotNull(::report)
    }

    override fun save(reports: List<Report>) {
        val temp = File(file.parentFile, file.name + ".tmp")
        try {
            // Nothing left to keep: no file with old answers stays behind.
            if (reports.isEmpty()) {
                Files.deleteIfExists(temp.toPath())
                Files.deleteIfExists(file.toPath())
                return
            }
            val contents = Contents(reports.map(::entry))
            temp.writeText(Json.encodeToString(Contents.serializer(), contents))
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            temp.delete()
            throw ReportStoreException("reports not writable", e)
        }
    }

    private fun entry(report: Report) =
        Entry(report.id.value(), report.time.toString(), code(report.reason), report.answer.text())

    /** Null for an entry that is not valid; the others are kept. */
    private fun report(entry: Entry): Report? {
        val id = ReportId.parse(entry.id) ?: return null
        val time = try {
            Instant.parse(entry.time)
        } catch (e: DateTimeParseException) {
            return null
        }
        val reason = ReportReason.entries.firstOrNull { code(it) == entry.reason } ?: return null
        val answer = ReportedAnswer.parse(entry.answer) ?: return null
        return restoreReport(id, time, reason, answer)
    }

    /** The reason as written in the file, independent of the enum's names. */
    private fun code(reason: ReportReason): String = when (reason) {
        ReportReason.OFFENSIVE -> "offensive"
        ReportReason.WRONG_OR_HARMFUL -> "wrong_or_harmful"
        ReportReason.OTHER -> "other"
    }
}
