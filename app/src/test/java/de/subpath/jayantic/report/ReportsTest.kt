package de.subpath.jayantic.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class ReportsTest {
    private class FakeStore : ReportStore {
        var kept = emptyList<Report>()
        var saves = 0

        override fun load(): List<Report> = kept

        override fun save(reports: List<Report>) {
            kept = reports
            saves++
        }
    }

    private val store = FakeStore()
    private var now = Instant.parse("2026-01-01T10:00:00Z")
    private var ids = 0
    private val reports = newReports(store, { now }, { ReportId.parse("r${++ids}")!! })

    @Test
    fun answers() {
        for ((input, want) in listOf(
            "" to null,
            "  \n\t " to null,
            "no" to "no",
            "  padded answer \n" to "padded answer",
        )) {
            assertEquals("input '$input'", want, ReportedAnswer.parse(input)?.text())
        }
    }

    @Test
    fun ids() {
        for ((input, want) in listOf("" to null, "a b" to null, " " to null, "a-1" to "a-1")) {
            assertEquals("input '$input'", want, ReportId.parse(input)?.value())
        }
    }

    @Test
    fun theAnswerPrintsRedacted() {
        val report = reports.file("the secret answer", ReportReason.OTHER)!!

        assertEquals("ReportedAnswer(17 chars)", report.answer.toString())
        assertEquals(false, report.toString().contains("secret"))
    }

    @Test
    fun aReportTakesTheClocksTimeAndTheReason() {
        for (reason in ReportReason.entries) {
            val report = reports.file("answer", reason)!!

            assertEquals(now, report.time)
            assertEquals(reason, report.reason)
            assertEquals(report, store.kept.last())
        }
    }

    @Test
    fun aBlankAnswerSavesNothing() {
        assertNull(reports.file("   ", ReportReason.OFFENSIVE))
        assertEquals(0, store.saves)
    }

    @Test
    fun newestFirst() {
        reports.file("old", ReportReason.OTHER)
        now = now.plusSeconds(60)
        reports.file("new", ReportReason.OTHER)

        assertEquals(listOf("new", "old"), reports.all().map { it.answer.text() })
    }

    @Test
    fun deleteRemovesOnlyThatReport() {
        val first = reports.file("first", ReportReason.OTHER)!!
        reports.file("second", ReportReason.OTHER)

        reports.delete(first.id)

        assertEquals(listOf("second"), reports.all().map { it.answer.text() })
    }

    @Test
    fun deletingAnUnknownIdWritesNothing() {
        reports.file("first", ReportReason.OTHER)

        reports.delete(ReportId.parse("unknown")!!)

        assertEquals(1, store.saves)
    }
}
