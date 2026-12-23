package com.girish.expensetracker.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DemoDataTest {
    @Test fun demoSnapshotBuildsWithEveryState() {
        val s = DemoData.snapshot(LocalDate.of(2026, 10, 27))
        assertTrue("rows: ${s.rows.size}", s.rows.size > 60)
        assertEquals(1, s.unparsed.size)
        assertEquals(1, s.newSources.size)
        assertTrue(s.todayTotal > 0)
        assertTrue(s.monthTotal > s.todayTotal)
        assertEquals(LocalDate.of(2026, 10, 1), s.cycleStart)
        println("demo: rows=${s.rows.size} today=${rupees(s.todayTotal)} month=${rupees(s.monthTotal)}")
    }

    @Test fun homeTotalMatchesThisMonthWhenRefundsBeatSpendingOnADay() {
        var refundDays = 0
        for (day in 1..31) {
            val s = DemoData.snapshot(LocalDate.of(2026, 12, day))
            val h = heroSeries(s, 1)
            refundDays += h.now.count { it < 0 }
            assertEquals(s.monthTotal, h.now.sum())
            assertEquals(s.txns.filter { it.day in s.today.minusDays(6)..s.today }.sumOf(com.girish.expensetracker.core.SpendView::mine), heroSeries(s, 0).now.sum())
        }
        assertTrue("the case is covered", refundDays > 0)
    }
}
