package com.girish.expensetracker.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A tag as used on one payment. */
data class TagUse(val tag: String, val day: LocalDate)

/** A trip worked out from a tag alone: the days its payments cover, with no dates typed by the owner. */
data class TagTrip(val name: String, val start: LocalDate, val end: LocalDate)

/**
 * Tags, compared without capitals ("Goa" and "goa" are one). A payment's suggestions are, in order: trips
 * whose days hold it, tags used last (most recent first), then the owner's other tags.
 */
object Tags {

    /** Chips shown under the tag field. */
    const val SHOWN = 5
    /** How many recently used tags are remembered. */
    const val REMEMBERED = 20
    /** Tagged payments further apart than this are not one trip (a flight booked weeks before doesn't stretch it). */
    private const val MAX_GAP_DAYS = 5L
    /** A tag used day after day for longer than this ("office") is a habit, not a trip. */
    private const val MAX_TRIP_DAYS = 45L
    /** Payments this close to a trip are suggested its tag too (the cab home, a dinner the night before). */
    const val NEAR_DAYS = 2L

    fun same(a: String, b: String): Boolean = a.trim().equals(b.trim(), ignoreCase = true)

    /** One spelling per tag, the first one met; order kept, blanks dropped. */
    fun distinct(tags: Iterable<String>): List<String> {
        val seen = HashSet<String>()
        return tags.map { it.trim() }.filter { it.isNotEmpty() && seen.add(it.lowercase()) }
    }

    /** [typed] in the spelling already in use, so one trip never ends up under two tags. */
    fun canonical(typed: String, known: Iterable<String>): String =
        typed.trim().replace('\n', ' ').let { t -> known.firstOrNull { same(it, t) }?.trim() ?: t }

    /** [tag] moved to the front of the recently used list. */
    fun touch(recent: List<String>, tag: String): List<String> = distinct(listOf(tag) + recent).take(REMEMBERED)

    /** The busiest run of [days] (one entry per tagged payment) that reads as a trip; null when there is none. */
    fun span(days: List<LocalDate>): Pair<LocalDate, LocalDate>? {
        val runs = mutableListOf<MutableList<LocalDate>>()
        for (d in days.sorted()) {
            val run = runs.lastOrNull()
            if (run != null && ChronoUnit.DAYS.between(run.last(), d) <= MAX_GAP_DAYS) run += d else runs += mutableListOf(d)
        }
        // The busiest run; of two alike, the later one.
        val best = runs.filter { it.first() != it.last() }.maxWithOrNull(compareBy({ it.size }, { it.last() })) ?: return null
        return (best.first() to best.last()).takeIf { ChronoUnit.DAYS.between(it.first, it.second) < MAX_TRIP_DAYS }
    }

    /** Trips the owner never entered, one per tag that reads as one; tags of a trip in [dated] are that trip's. */
    fun trips(uses: List<TagUse>, dated: List<Trip>): List<TagTrip> = uses
        .groupBy { it.tag.trim().lowercase() }.values
        .filter { u -> dated.none { same(it.name, u.first().tag) } }
        .mapNotNull { u -> span(u.map { it.day })?.let { TagTrip(u.first().tag.trim(), it.first, it.second) } }
        .sortedByDescending { it.start }

    private fun distance(day: LocalDate, start: LocalDate, end: LocalDate): Long = when {
        day < start -> ChronoUnit.DAYS.between(day, start)
        day > end -> ChronoUnit.DAYS.between(end, day)
        else -> 0
    }

    /** Every tag worth offering for a payment on [day], best first. */
    fun ranked(day: LocalDate, uses: List<TagUse>, dated: List<Trip>, recent: List<String>): List<String> {
        val spans = dated.map { TagTrip(it.name, it.start, it.end) } + trips(uses, dated)
        val onTrip = spans.map { it to distance(day, it.start, it.end) }.filter { it.second <= NEAR_DAYS }
            .sortedWith(compareBy<Pair<TagTrip, Long>> { it.second }.thenByDescending { it.first.start }).map { it.first.name }
        val byUse = uses.sortedByDescending { it.day }.map { it.tag }
        return distinct(onTrip + recent + byUse + dated.sortedByDescending { it.start }.map { it.name })
    }

    /** The chips for a payment: the best few, or while something is typed, the tags that match it. */
    fun chips(ranked: List<String>, typed: String, current: String?): List<String> {
        val q = typed.trim()
        if (q.isEmpty() || (current != null && same(q, current))) return ranked.take(SHOWN)
        return ranked.filter { it.contains(q, ignoreCase = true) }.sortedByDescending { it.startsWith(q, ignoreCase = true) }.take(SHOWN)
    }
}
