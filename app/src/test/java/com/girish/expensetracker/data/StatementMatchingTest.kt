package com.girish.expensetracker.data

import androidx.test.core.app.ApplicationProvider
import com.girish.expensetracker.core.Classifier
import com.girish.expensetracker.core.CsvRow
import com.girish.expensetracker.core.Kind
import com.girish.expensetracker.core.PayeeType
import com.girish.expensetracker.core.Source
import com.girish.expensetracker.core.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** Statement rows against alerts in the real Store and snapshot(): overlapping imports, card statements, loans. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StatementMatchingTest {

    private val acct = Source("HDFC", "1234", SourceType.ACCOUNT)
    private val cardA = Source("HDFC", "1111", SourceType.CARD)
    private val cardB = Source("HDFC", "2222", SourceType.CARD)
    private lateinit var store: Store
    private lateinit var repo: Repo
    // A few days ago, so every row is inside the snapshot and the current month logic doesn't matter.
    private val day: LocalDate = LocalDate.now().minusDays(5)
    private val dd = day.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yy"))
    private fun millis(d: LocalDate) = d.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.deleteDatabase("spend.db")
        store = Store(ctx)
        listOf(acct, cardA, cardB).forEach(store::track)
        repo = Repo(store)
    }

    private fun stmtRows() = repo.snapshot().rows.filter { it.channel == "stmt" }

    @Test fun theSameMonthImportedTwiceCountsOnce() {
        repo.ingest("AD-HDFCBK-T", "Sent Rs.250.00 From HDFC Bank A/C *1234 To SHOP On $dd Ref 600000000001", millis(day))
        // CSV wording first, then the PDF's: one payment the SMS has, one only the statements have.
        repo.importStatement(acct, listOf(CsvRow(day, 250_00, true, "UPI-SHOP-600000000001"), CsvRow(day, 1_000_00, false, "NEFT CR-FRIEND ONE")), day, day)
        Thread.sleep(5)
        repo.importStatement(acct, listOf(CsvRow(day, 250_00, true, "UPI/DR/600000000001/SHOP"), CsvRow(day.plusDays(1), 1_000_00, false, "BY TRANSFER FRIEND ONE")), day, day.plusDays(1))
        val rows = stmtRows()
        assertEquals(rows.map { it.rawBody }.toString(), 1, rows.size)
        assertEquals(1_000_00L, rows.single().txn.amountPaise)
    }

    @Test fun twoEqualPaymentsInOneStatementAreBothKept() {
        repo.importStatement(acct, listOf(CsvRow(day, 30_00, true, "METRO"), CsvRow(day, 30_00, true, "METRO")), day, day)
        assertEquals(2, stmtRows().size)
    }

    @Test fun aCardStatementDoesNotCoverAnotherSeparatelyBilledCard() {
        repo.ingest("VM-HDFCBK-S", "Spent Rs.500 On HDFC Bank Card 2222 At SHOP On $day:10:00:00", millis(day))
        repo.importStatement(cardA, listOf(CsvRow(day, 500_00, true, "OTHER SHOP")), day.minusDays(20), day.plusDays(5))
        val snap = repo.snapshot()
        // Card A's own ₹500 counts, and card B's alert isn't "missing from the statement".
        assertEquals(1, snap.rows.count { it.channel == "stmt" })
        assertTrue(snap.notInStatement.isEmpty())
    }

    @Test fun groupedCardsShareOneStatement() {
        repo.saveCardGroup(null, "HDFC", listOf(cardA, cardB), sharedLimit = true)
        repo.ingest("VM-HDFCBK-S", "Spent Rs.500 On HDFC Bank Card 2222 At SHOP On $day:10:00:00", millis(day))
        repo.importStatement(cardA, listOf(CsvRow(day, 500_00, true, "SHOP")), day.minusDays(20), day.plusDays(5))
        assertTrue(stmtRows().isEmpty())
    }

    @Test fun aLoanFiledOnAStatementRowCanBeSettled() {
        repo.importStatement(acct, listOf(CsvRow(day, 2_000_00, true, "UPI-FRIEND ONE-600000000009")), day, day)
        val row = stmtRows().single()
        repo.overrideRow(row, Classifier.LENT, PayeeType.PERSON)
        val owed = repo.snapshot()
        assertEquals(Kind.LENT, owed.rows.single { it.stmtId == row.stmtId }.txn.kind)
        val debt = owed.debts.single()
        repo.settleDebt(debt, owed.rows)
        val after = repo.snapshot()
        assertTrue(after.debts.isEmpty())
        assertEquals(Kind.REPAID, after.rows.single { it.stmtId == row.stmtId }.txn.kind)
    }
}
