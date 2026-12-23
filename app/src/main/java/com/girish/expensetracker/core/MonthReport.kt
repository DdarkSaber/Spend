package com.girish.expensetracker.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * One month, summed up for the Month screen: totals per category with the month before for comparison, and a
 * few figures worth a glance (salary, savings, the largest purchase). Pure: built from the ledger only.
 */
data class MonthReport(
    val range: ClosedRange<LocalDate>,
    /** Month amount per category (refunds and paybacks are negative). */
    val byCategory: Map<String, Long>,
    /** The month before, over the same number of days when this month is still running. */
    val before: Map<String, Long>,
    val salaryPaise: Long,
    /** When the salary was credited this month (null when no salary SMS fell in it). */
    val salaryDay: LocalDate? = null,
    val payments: Int,
    /** The owner's own spend ([SpendView.mine]: without money for family); [total] still holds every category for the donut. */
    val own: Long = 0,
    /** Own spend over the same days of the month before. */
    val ownBefore: Long = 0,
    val family: Long = 0,
    val invested: Long = 0,
    /** Salary and other income (dividends, interest); not refunds, paybacks or transfers. */
    val moneyIn: Long = 0,
    /** The biggest single own-spend payment (a transfer home is not a purchase). */
    val largestPurchase: Txn? = null,
) {
    /** In minus own spend minus money given to family; investments are savings. */
    val saved: Long get() = moneyIn - own - family
    val total: Long get() = byCategory.values.sum()
    val totalBefore: Long get() = before.values.sum()
    val days: Int get() = (ChronoUnit.DAYS.between(range.start, range.endInclusive) + 1).toInt()
    val perDay: Long get() = own / days.coerceAtLeast(1)
    val savingsRate: Double? get() = if (salaryPaise > 0) (salaryPaise - total).toDouble() / salaryPaise else null
}

object MonthReports {

    /**
     * [range] is the month to report; [previous] the month before it. A running month (one that ends today) is
     * compared with the same number of days of the month before, so the 10th isn't measured against a full month.
     */
    fun of(txns: List<Txn>, range: ClosedRange<LocalDate>, previous: ClosedRange<LocalDate>?, running: Boolean): MonthReport {
        val inMonth = txns.filter { it.day in range }
        val counted = inMonth.filter { Ledger.monthAmount(it) != 0L }
        val beforeRange = previous?.let { p ->
            if (!running) p else {
                val days = ChronoUnit.DAYS.between(range.start, range.endInclusive)
                p.start..minOf(p.endInclusive, p.start.plusDays(days))
            }
        }
        return MonthReport(
            range = range,
            byCategory = Ledger.byCategoryIn(txns, range),
            before = beforeRange?.let { Ledger.byCategoryIn(txns, it) }.orEmpty(),
            // The salary this month is lived on: credited from the 20th of the month before (see Ledger.salaryMonth).
            salaryPaise = Ledger.salariesFor(txns, range).sumOf { it.amountPaise },
            salaryDay = Ledger.salariesFor(txns, range).maxOfOrNull { it.day },
            payments = counted.count { Ledger.monthAmount(it) > 0 },
            own = inMonth.sumOf(SpendView::mine),
            ownBefore = beforeRange?.let { b -> txns.filter { it.day in b }.sumOf(SpendView::mine) } ?: 0,
            family = inMonth.sumOf(SpendView::family),
            invested = inMonth.sumOf(Ledger::investedAmount),
            // The salary this month lives on (it may land late the month before), plus other income in the month.
            moneyIn = Ledger.salariesFor(txns, range).sumOf { it.amountPaise } + inMonth.filter { it.kind == Kind.INCOME && !it.isSalary }.sumOf { it.amountPaise },
            largestPurchase = inMonth.filter { SpendView.mine(it) > 0 }.maxByOrNull(SpendView::mine),
        )
    }
}

/** Spending from one salary until the next (or today): what the salary paid for and how long it lasted. */
data class SalaryPeriodReport(
    val period: SalaryPeriod,
    val byCategory: Map<String, Long>,
    /** First day the running spend passed the salary, if it did. */
    val ranOutOn: LocalDate?,
    val running: Boolean,
) {
    val spent: Long get() = byCategory.values.sum()
    val left: Long get() = period.salaryPaise - spent
    val days: Int get() = (ChronoUnit.DAYS.between(period.range.start, period.range.endInclusive) + 1).toInt()
    val spentShare: Double? get() = if (period.salaryPaise > 0) spent.toDouble() / period.salaryPaise else null
}

object SalaryPeriodReports {
    fun of(txns: List<Txn>, period: SalaryPeriod, today: LocalDate): SalaryPeriodReport {
        val inPeriod = txns.filter { it.day in period.range }
        var running = 0L
        var ranOut: LocalDate? = null
        inPeriod.groupBy { it.day }.toSortedMap().forEach { (d, l) ->
            running += l.sumOf(Ledger::monthAmount)
            if (ranOut == null && running > period.salaryPaise) ranOut = d
        }
        return SalaryPeriodReport(period, Ledger.byCategoryIn(txns, period.range), ranOut, running = period.range.endInclusive >= today)
    }
}
