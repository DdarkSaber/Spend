package com.girish.expensetracker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OutlookTest {

    private val acct = Source("HDFC", "1234", SourceType.ACCOUNT)
    private val card = Source("HDFC", "9876", SourceType.CARD)
    private fun d(s: String) = LocalDate.parse(s)

    private fun t(day: String, rs: Long, to: String, cat: String, kind: Kind = Kind.SPEND, from: Source = acct, salary: Boolean = false) = Txn(
        ParsedSms(Template.HDFC_UPI_SENT, if (salary) Direction.CREDIT else Direction.DEBIT, rs * 100, from, to, d(day), null, null),
        kind, PayeeType.MERCHANT, cat, d(day).atTime(13, 0), isSalary = salary,
    )

    private fun salary(day: String) = t(day, 100_000, "EMPLOYER", "Salary", Kind.INCOME, salary = true)

    /** Three finished months: rent, SIP and Netflix on a card every month, ₹10,000 of food. */
    private val history = listOf("2026-09", "2026-10", "2026-11").flatMap { m ->
        listOf(t("$m-05", 20_000, "LANDLORD", "Rent"), t("$m-26", 5_000, "GROWW", "Investment", Kind.INVESTMENT_SIP),
            t("$m-27", 649, "NETFLIX", "Subscriptions", Kind.SUBSCRIPTION, card), t("$m-01", 4_000, "SWIGGY", "Food"), t("$m-15", 6_000, "SWIGGY", "Food"))
    }

    private fun fixed(txns: List<Txn>, today: String) = FixedCosts.find(txns, Ledger.cycles(d(today), txns, 4).drop(1))

    private fun up(txns: List<Txn>, today: String, until: String, cards: List<CardHealth> = emptyList()) =
        Outlook.upcoming(txns, d(today), d(until), cards, fixed(txns, today), Subscriptions.find(txns, d(today)), emptyList()) { "Card" }

    private fun bill(due: String, rs: Long) = CardHealth(
        card, null, false, rs * 100, CardStatement("HDFC", "9876", d(due).minusDays(18), rs * 100, null, d(due)), null, 0,
    )

    @Test fun cardBillNeedsMoneyInTheBankButIsNotSpendAgain() {
        val txns = history + t("2026-12-05", 20_000, "LANDLORD", "Rent") + t("2026-12-10", 3_000, "SWIGGY", "Food", from = card)
        val u = up(txns, "2026-12-23", "2026-12-27", listOf(bill("2026-12-24", 14_200)))
        assertEquals(listOf(Upcoming.Type.CARD_BILL, Upcoming.Type.INVESTMENT, Upcoming.Type.BILL), u.map { it.type })
        assertTrue("Netflix goes on the card", u.last().onCard)
        assertEquals("card bill and SIP; Netflix comes with a later bill", 19_200_00L, Outlook.keep(u))
        val left = Outlook.left(txns, d("2026-12-01"), d("2026-12-23"), null, u)!!
        assertEquals(30_649_00L, left.targetPaise)
        assertEquals(23_000_00L, left.spentPaise)
        assertEquals("only Netflix is own spend still to come", 649_00L, left.toComePaise)
        assertEquals(7_000_00L, left.paise)
        assertEquals("23rd to 31st, today included", 9, left.daysLeft)
    }

    @Test fun rentIsSpokenForUntilPaidAndLeavesTheListOnce() {
        assertEquals(listOf("LANDLORD"), up(history, "2026-12-03", "2026-12-20").map { it.name })
        assertEquals("a few days late still shows", 1, up(history, "2026-12-10", "2026-12-20").size)
        assertEquals("long past: it was paid some other way", 0, up(history, "2026-12-14", "2026-12-20").size)
        assertEquals("paid early", 0, up(history + t("2026-11-29", 20_000, "LANDLORD", "Rent"), "2026-12-03", "2026-12-20").size)
        assertEquals("next month's too when salary is far", listOf(d("2027-01-05")),
            up(history + t("2026-12-05", 20_000, "LANDLORD", "Rent"), "2026-12-29", "2027-01-20").filter { it.name == "LANDLORD" }.map { it.day })
    }

    @Test fun overdueCardBillStaysUntilPaid() {
        assertEquals(1, up(history, "2026-12-23", "2026-12-24", listOf(bill("2026-12-10", 900))).size)
    }

    @Test fun cardsWhoseBillCannotBeSeenAreNamed() {
        val b = bill("2026-12-24", 14_200)
        assertEquals(emptyList<CardHealth>(), Outlook.unseenBills(listOf(b.copy(outstandingPaise = 100_00)), d("2026-12-23")))
        val stale = bill("2026-10-21", 307).copy(outstandingPaise = 100_00) // limit SMS still come, statements don't
        val noAmount = b.copy(outstandingPaise = 100_00, statement = b.statement!!.copy(totalDuePaise = null))
        assertEquals(2, Outlook.unseenBills(listOf(stale, noAmount, stale.copy(outstandingPaise = 0), noAmount.copy(markedPaid = true)), d("2026-12-23")).size)
        assertEquals("an old bill marked paid doesn't hide the newer one", 1, Outlook.unseenBills(listOf(stale.copy(markedPaid = true)), d("2026-12-23")).size)
        assertTrue("nothing guessed into the total", up(history, "2026-12-23", "2026-12-24", listOf(stale)).isEmpty())
    }

    @Test fun todayWarmsUpSmoothlyAndRentDayStaysCalm() {
        // Usual ₹30,649, today the 22nd: ten days left, today included, so ₹1,000 for today.
        fun heat(rs: Long, before: Long = 20_649) = (history + t("2026-12-02", before, "SHOP", "Shopping") + t("2026-12-22", rs, "SWIGGY", "Food")).let { x ->
            Outlook.todayHeat(x, d("2026-12-22"), Outlook.left(x, d("2026-12-01"), d("2026-12-22"), null, emptyList()), fixed(x, "2026-12-22"))
        }
        assertEquals(0f, heat(600), 0.001f)
        assertEquals("orange just before the day's share", 0.5f, heat(950), 0.001f)
        assertEquals(1f, heat(1_400), 0.001f)
        val steps = (100L..1_600L step 100).map { heat(it) }
        assertEquals("never cools as more is spent", steps.sorted(), steps)
        assertTrue("no jumps", steps.zipWithNext().all { (a, b) -> b - a < 0.3f })
        assertEquals("month already used up", 1f, heat(10, before = 40_000), 0f)
        val rent = history + t("2026-12-05", 20_000, "LANDLORD", "Rent")
        assertEquals("rent day is not a splurge", 0f, Outlook.todayHeat(rent, d("2026-12-05"), Outlook.left(rent, d("2026-12-01"), d("2026-12-05"), null, emptyList()), fixed(rent, "2026-12-05")), 0f)
        assertEquals("nothing to compare with yet", 0f, Heat.day(99_999, null), 0f)
    }

    @Test fun budgetWinsOverTheUsualMonthAndNewUsersGetNothing() {
        assertEquals(50_000_00L, Outlook.left(history, d("2026-12-01"), d("2026-12-02"), 50_000_00L, emptyList())!!.targetPaise)
        assertNull(Outlook.left(listOf(t("2026-12-10", 100, "SWIGGY", "Food")), d("2026-12-01"), d("2026-12-23"), null, emptyList()))
    }

    @Test fun goingPastTheUsualIsNegativeWithNoDailyAmount() {
        val l = Outlook.left(history + t("2026-12-02", 40_000, "SHOP", "Shopping"), d("2026-12-01"), d("2026-12-20"), null, emptyList())!!
        assertEquals(-9_351_00L, l.paise)
        assertEquals(0L, l.perDay)
    }

    @Test fun familyMoneyChangesNeitherUsualNorLeft() {
        val a = Outlook.left(history, d("2026-12-01"), d("2026-12-20"), null, emptyList())
        val more = history + t("2026-11-10", 80_000, "PHONE SHOP", SpendView.FOR_FAMILY) + t("2026-12-10", 30_000, "PHONE SHOP", SpendView.FOR_FAMILY)
        assertEquals(a, Outlook.left(more, d("2026-12-01"), d("2026-12-20"), null, emptyList()))
    }

    @Test fun nextSalaryDay() {
        val nov = listOf(salary("2026-10-28"), salary("2026-11-27"))
        assertEquals(d("2026-12-28"), Outlook.nextSalary(nov, d("2026-12-23"), 28))
        assertEquals("came early: the next one is January's", d("2027-01-28"), Outlook.nextSalary(nov + salary("2026-12-24"), d("2026-12-26"), 28))
        assertEquals("late by a day: expected any time", d("2026-12-30"), Outlook.nextSalary(nov, d("2026-12-29"), 28))
        assertEquals("paid on the 31st, short month", d("2027-02-28"), Outlook.nextSalary(listOf(salary("2027-01-29")), d("2027-02-10"), 31))
        assertEquals("paid on the 1st", d("2027-01-01"), Outlook.nextSalary(listOf(salary("2026-12-01")), d("2026-12-23"), 1))
        assertNull(Outlook.nextSalary(emptyList(), d("2026-12-23"), 28))
    }

    @Test fun rentWeekIsNotASplurge() {
        // Mon 30 Nov to Sun 6 Dec: ₹20,000 rent, ₹1,500 food, ₹700 to family.
        val txns = history + listOf(t("2026-12-05", 20_000, "LANDLORD", "Rent"), t("2026-12-01", 1_000, "SWIGGY", "Food"), t("2026-12-06", 500, "UBER", "Transport"),
            t("2026-12-02", 700, "SHOP", SpendView.FOR_FAMILY), t("2026-11-24", 900, "SWIGGY", "Food"), t("2026-11-29", 300, "SWIGGY", "Food"))
        val w = WeekRecaps.of(txns, d("2026-11-30"), d("2026-12-20"), fixed(txns, "2026-12-20"))
        assertEquals(1_500_00L, w.total)
        assertEquals(20_000_00L, w.bills)
        assertEquals(700_00L, w.family)
        assertEquals(1_200_00L, w.before)
        assertEquals(listOf("Food" to 1_000_00L, "Transport" to 500_00L), w.byCategory)
    }

    @Test fun aRunningWeekIsComparedWithTheSameDays() {
        val txns = listOf(t("2026-12-14", 500, "A", "Food"), t("2026-12-20", 5_000, "A", "Food"), t("2026-12-21", 400, "A", "Food"), t("2026-10-01", 1, "A", "Food"))
        val w = WeekRecaps.of(txns, d("2026-12-21"), d("2026-12-23"), emptyList())
        assertTrue(w.running)
        assertEquals("Mon to Wed only", 500_00L, w.before)
        assertNull("no week before the first one", WeekRecaps.of(txns, d("2026-09-28"), d("2026-12-23"), emptyList()).before)
        assertEquals(d("2026-12-21"), WeekRecaps.monday(d("2026-12-27")))
    }
}
