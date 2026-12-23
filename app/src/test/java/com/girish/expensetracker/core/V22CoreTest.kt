package com.girish.expensetracker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 2.2: tag suggestions, trips read from tags, and settling up with friends who used another app. */
class V22CoreTest {

    private fun d(day: Int, month: Int = 12) = LocalDate.of(2026, month, day)
    private fun uses(tag: String, vararg days: LocalDate) = days.map { TagUse(tag, it) }

    @Test fun lastUsedTagComesFirst() {
        val u = uses("office", d(1)) + uses("gift", d(3))
        assertEquals(listOf("office", "gift"), Tags.ranked(d(20), u, emptyList(), listOf("office")))
        // Never touched in the recent list: the latest payment decides.
        assertEquals(listOf("gift", "office"), Tags.ranked(d(20), u, emptyList(), emptyList()))
    }

    @Test fun aTripsDaysBeatTheLastUsedTag() {
        val u = uses("goa", d(9), d(11), d(14)) + uses("office", d(20))
        for (day in listOf(7, 9, 12, 16)) assertEquals("goa", Tags.ranked(d(day), u, emptyList(), listOf("office")).first())
        assertEquals("office", Tags.ranked(d(17), u, emptyList(), listOf("office")).first())
    }

    @Test fun capitalsMakeNoSecondTag() {
        assertEquals("Goa", Tags.canonical(" goa ", listOf("office", "Goa")))
        assertEquals("Manali", Tags.canonical("Manali", listOf("Goa")))
        assertEquals(listOf("GOA", "x"), Tags.touch(listOf("goa", "x"), "GOA"))
        assertEquals(1, Tags.trips(uses("Goa", d(1)) + uses("goa", d(2)), emptyList()).size)
    }

    @Test fun recentListIsCapped() =
        assertEquals(Tags.REMEMBERED, (1..40).fold(emptyList<String>()) { l, i -> Tags.touch(l, "t$i") }.size)

    @Test fun aFlightBookedEarlyDoesNotStretchTheTrip() =
        assertEquals(d(9) to d(14), Tags.span(listOf(d(5, 11), d(9), d(10), d(14))))

    @Test fun oneDayOrAHabitIsNoTrip() {
        assertNull(Tags.span(listOf(d(9), d(9))))
        assertNull(Tags.span((0L..60L).map { d(1, 9).plusDays(it) }))
        assertNull(Tags.span(emptyList()))
    }

    @Test fun aTripWithDatesIsNotListedTwice() =
        assertTrue(Tags.trips(uses("goa", d(9), d(10)), listOf(Trip(1, "Goa", d(8), d(11)))).isEmpty())

    @Test fun typingFindsOlderTags() {
        val r = listOf("a", "b", "c", "d", "e", "Old Goa", "Goa")
        assertEquals(5, Tags.chips(r, "", null).size)
        assertEquals(listOf("Goa", "Old Goa"), Tags.chips(r, "go", null))
        assertEquals(5, Tags.chips(r, "goa", "Goa").size)
    }

    private fun f(net: Long, name: String = "John") = SettleUp.Friend(name, null, net)
    private fun paid(r: SettleUp.Result) = (r as SettleUp.Result.Add).parts.map { it.name to it.paise }

    @Test fun whatAFriendPaidIsTheBalancePlusTheFinalPayment() {
        // Shared 10,000 of the owner's payments, then paid 600 more: the friend must have covered 10,600.
        assertEquals(listOf("John" to 10_600_00L), paid(SettleUp.work(listOf(f(10_000_00)), 0, SettleUp.End.Paid(600_00))))
        assertEquals(listOf("John" to 10_000_00L), paid(SettleUp.work(listOf(f(10_000_00)), 0, SettleUp.End.Square)))
        assertEquals(listOf("John" to 9_000_00L), paid(SettleUp.work(listOf(f(10_000_00)), 0, SettleUp.End.ToGet(1_000_00))))
        assertEquals(listOf("John" to 11_000_00L), paid(SettleUp.work(listOf(f(10_000_00)), 0, SettleUp.End.ToPay(1_000_00))))
    }

    @Test fun agreeingOrOwingMoreAddsNothing() {
        assertEquals(SettleUp.Result.Agrees, SettleUp.work(listOf(f(0)), 0, SettleUp.End.GotPaid))
        assertEquals(SettleUp.Result.MissingSplits("John", 500_00), SettleUp.work(listOf(f(500_00)), 0, SettleUp.End.ToGet(1_000_00)))
    }

    @Test fun onlyOneOfSeveralFriendsHasTheFinalPayment() = assertEquals(
        listOf("John" to 1_000_00L, "Carol" to 2_500_00L),
        paid(SettleUp.work(listOf(f(1_000_00), f(2_000_00, "Carol")), 1, SettleUp.End.Paid(500_00))),
    )
}
