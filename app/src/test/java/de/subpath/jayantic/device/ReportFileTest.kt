package de.subpath.jayantic.device

import de.subpath.jayantic.report.ReportId
import de.subpath.jayantic.report.ReportReason
import de.subpath.jayantic.report.ReportStoreException
import de.subpath.jayantic.report.ReportedAnswer
import de.subpath.jayantic.report.restoreReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class ReportFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "reports.v1.json") }

    private fun report(id: String, reason: ReportReason) = restoreReport(
        ReportId.parse(id)!!, Instant.parse("2026-01-01T10:00:00.123Z"), reason,
        ReportedAnswer.parse("Zeile eins\n\"zwei\" ü")!!,
    )

    @Test
    fun noFileMeansNoReports() {
        assertEquals(emptyList<Any>(), fileReportStore(file).load())
    }

    @Test
    fun reportsSurviveANewStore() {
        val reports = ReportReason.entries.map { report(it.name, it) }

        fileReportStore(file).save(reports)

        assertEquals(reports, fileReportStore(file).load())
        assertFalse(File(folder.root, "reports.v1.json.tmp").exists())
    }

    @Test
    fun savingNothingRemovesTheFile() {
        val store = fileReportStore(file)
        store.save(listOf(report("a", ReportReason.OTHER)))

        store.save(emptyList())

        assertFalse(file.exists())
    }

    @Test
    fun aDamagedFileCountsAsEmpty() {
        for (content in listOf("", "not json", "{}", "[]", """{"reports":[{"id":"a"}]}""")) {
            file.writeText(content)

            assertEquals("content '$content'", emptyList<Any>(), fileReportStore(file).load())
        }
    }

    @Test
    fun anInvalidEntryIsSkippedAndTheOthersKept() {
        val good = """{"id":"a","time":"2026-01-01T10:00:00Z","reason":"other","answer":"ok"}"""
        for (bad in listOf(
            good.replace("\"a\"", "\"\""),
            good.replace("2026-01-01T10:00:00Z", "yesterday"),
            good.replace("\"other\"", "\"unknown\""),
            good.replace("\"ok\"", "\"  \""),
        )) {
            file.writeText("""{"reports":[$bad,$good]}""")

            assertEquals("entry $bad", listOf("a"), fileReportStore(file).load().map { it.id.value() })
        }
    }

    @Test
    fun aFailingWriteIsReported() {
        val store = fileReportStore(File(folder.root, "missing/reports.v1.json"))

        assertThrows(ReportStoreException::class.java) { store.save(listOf(report("a", ReportReason.OTHER))) }
    }
}
