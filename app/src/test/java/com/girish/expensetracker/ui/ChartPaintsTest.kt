package com.girish.expensetracker.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ChartPaintsTest {
    @Test fun noTwoPiecesOfAChartLookTheSame() {
        for (list in listOf(
            listOf("Food", "Fuel", "Groceries", "Bills & EMI", "Entertainment", "Other"),
            listOf("Rent", "Subscriptions", "Bills", "Education", "Bills & EMI", "Other"),
            listOf("Private", "Uncategorised", "Food", "Travel", "Transport"),
        )) assertEquals(list.toString(), list.size, chartPaints(list).values.toSet().size)
    }

    @Test fun aCategoryKeepsItsOwnColourWhenFree() {
        val p = chartPaints(listOf("Shopping", "Food", "Entertainment", "Medical", "Rent", "Other"))
        for (c in listOf("Shopping", "Food", "Entertainment", "Medical", "Rent")) assertEquals(c, paintFor(c), p[c])
        assertEquals(OtherPaint, p["Other"])
    }
}
