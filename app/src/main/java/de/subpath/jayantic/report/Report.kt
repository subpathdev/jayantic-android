package de.subpath.jayantic.report

import java.time.Instant
import java.util.UUID

/** Why an answer is reported. */
enum class ReportReason {
    OFFENSIVE,
    WRONG_OR_HARMFUL,
    OTHER,
}

/** Identifies a saved report. Created through [parse] or [random]. */
class ReportId private constructor(private val id: String) {
    fun value(): String = id

    override fun toString(): String = id

    override fun equals(other: Any?): Boolean = other is ReportId && other.id == id

    override fun hashCode(): Int = id.hashCode()

    companion object {
        /** Returns null for a blank id or one with white space. */
        fun parse(text: String): ReportId? =
            text.takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) }?.let(::ReportId)

        fun random(): ReportId = ReportId(UUID.randomUUID().toString())
    }
}

/** The text of a reported answer. Never blank. Prints redacted: an answer never lands in a log. */
class ReportedAnswer private constructor(private val answer: String) {
    /** The answer itself, for the screen and the file. */
    fun text(): String = answer

    override fun toString(): String = "ReportedAnswer(${answer.length} chars)"

    override fun equals(other: Any?): Boolean = other is ReportedAnswer && other.answer == answer

    override fun hashCode(): Int = answer.hashCode()

    companion object {
        /** Returns null for blank text: there is nothing to report. */
        fun parse(text: String): ReportedAnswer? = text.trim().takeIf { it.isNotEmpty() }?.let(::ReportedAnswer)
    }
}

/** An answer the user flagged. */
interface Report {
    val id: ReportId
    val time: Instant
    val reason: ReportReason
    val answer: ReportedAnswer
}

/** A report from its parts, also for adapters reading storage. The parts carry the validation. */
fun restoreReport(id: ReportId, time: Instant, reason: ReportReason, answer: ReportedAnswer): Report =
    StoredReport(id, time, reason, answer)

private class StoredReport(
    override val id: ReportId,
    override val time: Instant,
    override val reason: ReportReason,
    override val answer: ReportedAnswer,
) : Report {
    override fun equals(other: Any?): Boolean =
        other is StoredReport && other.id == id && other.time == time && other.reason == reason && other.answer == answer

    override fun hashCode(): Int = id.hashCode()

    override fun toString(): String = "Report($id, $time, $reason, $answer)"
}
