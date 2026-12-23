package com.girish.expensetracker.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class SpendViewTest {
    private fun txn(rs: Int, cat: String) = Txn(
        ParsedSms(Template.STATEMENT_DEBIT, Direction.DEBIT, rs * 100L, Source("HDFC", "1234", SourceType.ACCOUNT), "SHOP", LocalDate.of(2026, 11, 5), null, "x"),
        Kind.SPEND, PayeeType.MERCHANT, cat, LocalDate.of(2026, 11, 5).atTime(12, 0),
    )

    @Test fun familyIsKeptApartButStillInTheTotal() {
        val food = txn(100, "Food"); val home = txn(900, SpendView.FOR_FAMILY); val old = txn(50, "Family"); val fd = txn(70, Ledger.SAVED_FOR_ME)
        assertEquals(listOf(10000L, 0L, 0L, 0L), listOf(food, home, old, fd).map(SpendView::mine))
        assertEquals(listOf(0L, 90000L, 5000L, 0L), listOf(food, home, old, fd).map(SpendView::family))
        val nov = LocalDate.of(2026, 11, 1)..LocalDate.of(2026, 11, 30)
        val r = MonthReports.of(listOf(food, home), nov, null, running = false)
        assertEquals(10000L, r.own); assertEquals(90000L, r.family); assertEquals(r.total, r.own + r.family)
    }

    @Test fun familyPlacesComeFromTheTag() {
        val t = txn(1, SpendView.FOR_FAMILY)
        fun p(tag: String?) = SpendView.place(t, tag).let { "${it.group}/${it.line}" }
        assertEquals("Home/Sent home", p("family-mom")); assertEquals("Home/Jewellery", p("family-jewellery")); assertEquals("Home/Home things", p("family-home"))
        assertEquals("Home/Shopping card", p("mom-card")); assertEquals("Brother/Card", p("brother-card")); assertEquals("Brother/College", p("brother-college"))
        assertEquals("Brother/Sent", p("family-brother")); assertEquals("Brother/Gifts", p("laptop-for-brother")); assertEquals("Home/Sent home", p(null))
        assertEquals(listOf("Home", "Brother"), listOf("Brother", "Home").sortedWith(SpendView.groups))
    }

    @Test fun linesAlwaysAddUp() {
        val parts = mapOf("a" to 60L, "b" to 50L, "c" to 40L, "d" to 30L, "e" to 20L, "f" to 10L, "g" to 5L, "Paid back" to -10L)
        val l = SpendView.top(parts, 205)
        assertEquals(listOf("a", "b", "c", "d", "e", "Others"), l.map { it.first }); assertEquals(205L, l.sumOf { it.second }); assertEquals(5L, l.last().second)
    }

    /** A big transfer home last month must not make this month look cheap, nor count as a purchase or a habit. */
    @Test fun familyMoneyStaysOutOfEveryComparison() {
        val day = LocalDate.of(2026, 11, 5); val start = LocalDate.of(2026, 11, 1)
        val food = txn(100, "Food"); val home = txn(60_000, SpendView.FOR_FAMILY); val all = listOf(food, home)
        assertEquals(food.ownPaise, Ledger.pace(all, start, 5).last())
        assertEquals(food.ownPaise, Forecasts.of(all, start, day, emptyList()).everydaySoFar)
        assertEquals(food.ownPaise, Budgets.lines(all, start, day, 1_000_00, emptyMap()).single().spentPaise)
        assertEquals(food.ownPaise, Habits.of(all, emptyList(), day, 7).perDay[day])
        val r = MonthReports.of(all, start..day, null, true)
        assertEquals(food.ownPaise, r.own); assertEquals(home.ownPaise, r.family)
        assertEquals("Food", r.largestPurchase?.category)
    }

    /** A SIP or family payment still to come is not own spend, so it can't raise the month-end forecast. */
    @Test fun forecastIgnoresInvestmentsAndFamilyStillToCome() {
        val fixed = listOf(FixedCost("sip", "SIP", "Investment", 5_000_00, 10), FixedCost("grt", "GRT", SpendView.FOR_FAMILY, 15_000_00, 8), FixedCost("rent", "Rent", "Rent", 10_000_00, 28))
        val f = Forecasts.of(emptyList(), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 5), fixed)
        assertEquals(10_000_00L, f.totalPaise); assertEquals(listOf("rent"), f.stillToCome.map { it.key })
    }

    /** Rent already paid is not a daily habit: with 25 days left it must not be added again and again. */
    @Test fun rentPaidIsNotSpreadOverTheDaysLeft() {
        val f = Forecasts.of(listOf(txn(15_000, "Rent"), txn(500, "Food")), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 5), emptyList())
        assertEquals(txn(500, "Food").ownPaise / 5, f.perDay)
        assertEquals(txn(15_000, "Rent").ownPaise + txn(500, "Food").ownPaise + f.perDay * 25, f.totalPaise)
    }

    /** Not only one owner's family: any partner or child gets a block, and an unknown tag reads as itself. */
    @Test fun otherFamiliesFitToo() {
        val t = txn(1, SpendView.FOR_FAMILY)
        fun at(tag: String?) = SpendView.place(t, tag).let { it.group to it.line }
        assertEquals("Wife" to "Card", at("wife-card")); assertEquals("Son" to "School fees", at("son-school-fees"))
        assertEquals("Daughter" to "Gifts", at("cycle-for-daughter")); assertEquals("Sister" to "Sent", at("family-sister"))
        assertEquals("Home" to "School fees", at("school-fees")); assertEquals("Home" to "Personal loan", at("personal-loan"))
        assertEquals("Home" to "Sent home", at(null)); assertEquals("Home" to "Sent home", at("family-dad"))
        assertEquals("Home" to "Home things", at("family-home")); assertEquals("Home" to "Shopping card", at("mom-card"))
    }

    /** What the picker writes is read back as the same place, for the usual people, Home and any typed name. */
    @Test fun familyTagsReadBackAsPicked() {
        val t = txn(1, SpendView.FOR_FAMILY)
        fun back(who: String, what: String?) = SpendView.place(t, SpendView.familyTag(who, what)).let { it.group to it.line }
        for (who in SpendView.usualPeople + "Grandma" + "Paula") {
            assertEquals(who to "Sent", back(who, null))
            for (what in SpendView.personLines + "School fees") assertEquals(who to what, back(who, what))
        }
        for (what in SpendView.homeLines - "Card") assertEquals("Home" to what, back("Home", what))
        assertEquals("Home" to "Shopping card", back("Home", "Card")); assertEquals("Home" to "Sent home", back("Home", null))
    }
}
