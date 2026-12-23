package com.girish.expensetracker.core

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Money that is expected to go out soon. */
data class Upcoming(
    val name: String,
    val day: LocalDate,
    val paise: Long,
    val type: Type,
    /** Charged to a card: it leaves the bank with that card's next bill, not on this day. */
    val onCard: Boolean = false,
    /** Worked out from earlier months, so the amount and day can differ a little. */
    val estimated: Boolean = true,
) {
    enum class Type { CARD_BILL, BILL, INVESTMENT }
}

/** What can still be spent this month without going past the owner's usual month (or their budget). */
data class Left(val targetPaise: Long, val isBudget: Boolean, val spentPaise: Long, val toComePaise: Long, val daysLeft: Int) {
    val paise: Long get() = targetPaise - spentPaise - toComePaise
    /** Warms up over the last fifth of the target. */
    val heat: Float get() = if (targetPaise <= 0) 0f else (1f - paise.toFloat() / targetPaise / 0.2f).coerceIn(0f, 1f).let { if (paise < 0) 1f else it * 0.6f }
    val perDay: Long get() = paise.coerceAtLeast(0) / daysLeft.coerceAtLeast(1)
}

/**
 * How warm an amount feels, from 0 (calm) through 0.5 (getting close) to 1 (past it). It only colours things, blending
 * smoothly, so nothing flips at a limit and nothing is spelled out.
 */
object Heat {
    private fun between(x: Double, calm: Double, close: Double, past: Double): Float = when {
        x <= calm -> 0.0
        x <= close -> 0.5 * (x - calm) / (close - calm)
        x <= past -> 0.5 + 0.5 * (x - close) / (past - close)
        else -> 1.0
    }.toFloat()

    /** Today against its even share of what was left this morning. */
    fun today(paise: Long, allowed: Long): Float = if (paise <= 0) 0f else if (allowed <= 0) 1f else between(paise.toDouble() / allowed, 0.6, 0.95, 1.4)

    /** A day against a usual day: days swing a lot, so it warms up slowly. */
    fun day(paise: Long, usual: Long?): Float = if (usual == null || usual <= 0) 0f else between(paise.toDouble() / usual, 1.0, 1.7, 2.8)

    /** A finished month against the usual one. */
    fun month(paise: Long, usual: Long?): Float = if (usual == null || usual <= 0) 0f else between(paise.toDouble() / usual, 1.0, 1.15, 1.4)
}

/**
 * Two separate answers: how much to spend ([left]) and how much to keep in the bank ([keep]). They are never mixed: a
 * card bill needs money in the bank, but its purchases were counted as spend the day they were made.
 */
object Outlook {

    /** A payment expected this many days ago and not seen is dropped: it was skipped or paid some other way. */
    private const val LATE_DAYS = 7L

    /** The day the next salary is expected, or null when no salary came in the last two months. */
    fun nextSalary(txns: List<Txn>, today: LocalDate, salaryDay: Int): LocalDate? {
        val salaries = txns.filter { it.isSalary && it.day > today.minusDays(62) && it.day <= today }.map { it.day }
        if (salaries.isEmpty()) return null
        fun on(m: YearMonth) = m.atDay(salaryDay.coerceIn(1, m.lengthOfMonth()))
        val month = YearMonth.from(today)
        // Nearest pay day that is not clearly over; pay can come some days early.
        val due = listOf(on(month.minusMonths(1)), on(month), on(month.plusMonths(1)), on(month.plusMonths(2)))
            .first { d -> d >= today.minusDays(5) && salaries.none { it >= d.minusDays(12) } }
        return maxOf(due, today.plusDays(1))
    }

    /** Card bills, learned monthly costs, SIPs, subscriptions and instalments from [today] through [until], by date. */
    fun upcoming(
        txns: List<Txn>, today: LocalDate, until: LocalDate, cards: List<CardHealth>, fixed: List<FixedCost>,
        subscriptions: List<Subscription>, emis: List<Emi>, cardName: (CardHealth) -> String,
    ): List<Upcoming> {
        val from = today.minusDays(LATE_DAYS)
        val out = mutableListOf<Upcoming>()
        cards.forEach { c ->
            if (oldBill(c, today)) return@forEach
            val due = c.statement?.dueDate ?: return@forEach
            val left = c.billLeftPaise ?: return@forEach
            // A bill stays until it's paid, also past its date.
            if (left > 0 && due <= until) out += Upcoming(cardName(c), due, left, Upcoming.Type.CARD_BILL, estimated = false)
        }
        fixed.forEach { f ->
            val paid = txns.filter { Forecasts.pays(it, f) }
            val last = paid.maxByOrNull { it.day }
            var m = YearMonth.from(from)
            while (!m.atDay(1).isAfter(until)) {
                val due = m.atDay(f.usualDay.coerceIn(1, m.lengthOfMonth()))
                // Paid up to ten days early still counts for this month.
                if (due in from..until && paid.none { it.day >= due.minusDays(10) }) {
                    val type = if (Ledger.notMine(f.category)) Upcoming.Type.INVESTMENT else Upcoming.Type.BILL
                    out += Upcoming(f.name, due, f.typicalPaise, type, onCard = last?.parsed?.source?.type == SourceType.CARD)
                }
                m = m.plusMonths(1)
            }
        }
        val known = fixed.map { it.key }.toMutableSet()
        fun key(name: String) = normalizeName(name).take(14)
        emis.forEach { e ->
            if (known.add(key(e.name)) && e.next in from..until)
                out += Upcoming(e.name, e.next, e.monthlyPaise, Upcoming.Type.BILL, onCard = txns.filter { key(it.parsed.counterparty.orEmpty()) == key(e.name) }.maxByOrNull { it.day }?.parsed?.source?.type == SourceType.CARD)
        }
        subscriptions.forEach { s ->
            if (known.add(key(s.name)) && s.nextDay in from..until)
                out += Upcoming(s.name, s.nextDay, s.lastPaise, if (Ledger.notMine(s.category) || s.category == SpendView.FOR_FAMILY) Upcoming.Type.INVESTMENT else Upcoming.Type.BILL, onCard = s.source.type == SourceType.CARD)
        }
        return out.sortedWith(compareBy({ it.day }, { -it.paise }))
    }

    /**
     * A newer statement should have come by now. Not [CardHealth.statementStale]: an available-limit SMS makes the
     * balance current again, but says nothing about the bill.
     */
    fun oldBill(c: CardHealth, today: LocalDate): Boolean =
        c.statement?.statementDate?.plusMonths(1)?.plusDays(Credit.STALE_GRACE_DAYS)?.isBefore(today) == true

    /**
     * Cards with money used whose bill can't be listed: no recent statement SMS came, or it had no amount. They are
     * named on the page, so a small [keep] is never mistaken for "nothing to pay".
     */
    fun unseenBills(cards: List<CardHealth>, today: LocalDate): List<CardHealth> = cards.filter { c ->
        // "Marked paid" is about one statement: once that one is old, it says nothing about the bill after it.
        c.outstandingPaise > 0 && (oldBill(c, today) || !c.markedPaid && (c.statement?.dueDate == null || c.billLeftPaise == null))
    }

    /** What has to stay in the bank for these; card charges are paid later, with the card's bill. */
    fun keep(items: List<Upcoming>): Long = items.filter { !it.onCard }.sumOf { it.paise }

    /** The middle one of the last six finished months of own spend, so one big month doesn't set the bar. Null for a new user. */
    fun usualMonth(txns: List<Txn>, today: LocalDate): Long? {
        val first = txns.minOfOrNull { it.day } ?: return null
        return Ledger.cycles(today, txns, 7).drop(1)
            .filter { first <= it.start.plusDays(6) }
            .map { r -> txns.filter { it.day in r }.sumOf(SpendView::mine) }.filter { it > 0 }
            .let(::middle)
    }

    fun left(txns: List<Txn>, cycleStart: LocalDate, today: LocalDate, budget: Long?, upcoming: List<Upcoming>): Left? {
        val target = budget?.takeIf { it > 0 } ?: usualMonth(txns, today) ?: return null
        val end = cycleStart.plusMonths(1).minusDays(1)
        // Whole rupees, so the three lines on the page add up to the number above them.
        fun whole(p: Long) = Math.round(p / 100.0) * 100
        return Left(
            targetPaise = whole(target),
            isBudget = budget != null && budget > 0,
            spentPaise = whole(txns.filter { it.day in cycleStart..today }.sumOf(SpendView::mine)),
            // Rent or a bill still to come is spoken for. Card bills and investments aren't spend.
            toComePaise = whole(upcoming.filter { it.type == Upcoming.Type.BILL && it.day <= end }.sumOf { it.paise }),
            daysLeft = (ChronoUnit.DAYS.between(today, end) + 1).toInt(),
        )
    }

    /**
     * Today's everyday spending against an even share of what was left this morning. Rent or a bill paid today is not
     * held against the day: it was already set aside in [Left].
     */
    fun todayHeat(txns: List<Txn>, today: LocalDate, left: Left?, fixed: List<FixedCost>): Float {
        if (left == null) return 0f
        val spent = txns.filter { it.day == today }.sumOf { WeekRecaps.everyday(it, fixed) }
        return Heat.today(spent, (left.paise + spent) / left.daysLeft.coerceAtLeast(1))
    }

    internal fun middle(values: List<Long>): Long? {
        val v = values.sorted()
        return if (v.isEmpty()) null else if (v.size % 2 == 1) v[v.size / 2] else (v[v.size / 2 - 1] + v[v.size / 2]) / 2
    }
}

/**
 * One week, Monday to Sunday. [total] is everyday own spending; rent, bills and subscriptions are kept apart with
 * family and investments, so the week rent goes out doesn't look like a splurge.
 */
data class WeekRecap(
    val start: LocalDate,
    val perDay: List<Long>,
    /** The week before; for a running week, the same days of it. Null before the first full week. */
    val before: Long?,
    /** The middle one of the eight full weeks before this one. */
    val usual: Long?,
    val running: Boolean,
    val byCategory: List<Pair<String, Long>>,
    val bills: Long,
    val family: Long,
    val invested: Long,
) {
    val total: Long get() = perDay.sum()
    val end: LocalDate get() = start.plusDays(6)
}

object WeekRecaps {

    fun monday(day: LocalDate): LocalDate = day.minusDays((day.dayOfWeek.value - 1).toLong())

    /** Everyday own spending: what a week is compared on. */
    fun everyday(t: Txn, fixed: List<FixedCost>): Long = if (Forecasts.monthly(t, fixed)) 0 else SpendView.mine(t)

    fun of(txns: List<Txn>, start: LocalDate, today: LocalDate, fixed: List<FixedCost>): WeekRecap {
        val first = txns.minOfOrNull { it.day } ?: start
        val byDay = txns.filter { it.day in start.minusWeeks(8)..start.plusDays(6) }.groupBy { it.day }
        fun sum(from: LocalDate, days: Int) = (0 until days).sumOf { k -> byDay[from.plusDays(k.toLong())].orEmpty().sumOf { everyday(it, fixed) } }
        val running = today in start..start.plusDays(6)
        val days = if (running) (ChronoUnit.DAYS.between(start, today) + 1).toInt() else 7
        val week = (0L..6L).flatMap { byDay[start.plusDays(it)].orEmpty() }
        val fullBefore = (1L..8L).map { start.minusWeeks(it) }.filter { it >= first }
        return WeekRecap(
            start = start,
            perDay = (0 until 7).map { sum(start.plusDays(it.toLong()), 1) },
            before = fullBefore.firstOrNull()?.let { sum(it, days) },
            usual = fullBefore.takeIf { it.size >= 3 }?.map { sum(it, 7) }?.let(Outlook::middle),
            running = running,
            byCategory = week.groupBy { it.category }.mapValues { (_, l) -> l.sumOf { everyday(it, fixed) } }.filterValues { it > 0 }.toList().sortedByDescending { it.second },
            bills = week.sumOf(SpendView::mine) - week.sumOf { everyday(it, fixed) },
            family = week.sumOf(SpendView::family),
            invested = week.sumOf(Ledger::investedAmount),
        )
    }
}
