package de.subpath.jayantic.report

import java.time.Instant

/**
 * Answers the user flagged. They stay on the phone: there is no port that sends them anywhere.
 * The methods block on storage; call them off the main thread.
 */
interface Reports {
    /** Newest first. Throws [ReportStoreException]. */
    fun all(): List<Report>

    /**
     * Saves a report of [answer] and returns it, or null for a blank answer (nothing is saved).
     * Throws [ReportStoreException].
     */
    fun file(answer: String, reason: ReportReason): Report?

    /** Removes the report; an unknown id changes nothing. Throws [ReportStoreException]. */
    fun delete(id: ReportId)
}

/** Where reports are kept. */
interface ReportStore {
    /** Throws [ReportStoreException]. */
    fun load(): List<Report>

    /** Replaces everything kept with [reports]. Throws [ReportStoreException]. */
    fun save(reports: List<Report>)
}

/** The reports could not be read or written. */
class ReportStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The time source; injected so the rules can be tested. */
fun interface ReportClock {
    fun now(): Instant
}

fun newReports(store: ReportStore, clock: ReportClock, newId: () -> ReportId = ReportId::random): Reports =
    StoredReports(store, clock, newId)

private class StoredReports(
    private val store: ReportStore,
    private val clock: ReportClock,
    private val newId: () -> ReportId,
) : Reports {
    @Synchronized
    override fun all(): List<Report> = store.load().sortedByDescending { it.time }

    // Read, change and write as one step, so two reports at once don't lose one.
    @Synchronized
    override fun file(answer: String, reason: ReportReason): Report? {
        val reported = ReportedAnswer.parse(answer) ?: return null
        val report = restoreReport(newId(), clock.now(), reason, reported)
        store.save(store.load() + report)
        return report
    }

    @Synchronized
    override fun delete(id: ReportId) {
        val reports = store.load()
        val kept = reports.filterNot { it.id == id }
        if (kept.size != reports.size) store.save(kept)
    }
}
