package com.girish.expensetracker.data

import androidx.test.core.app.ApplicationProvider
import com.girish.expensetracker.core.Classifier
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
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 1.4.1 through the real Store and snapshot(): naming an unnamed transfer, and what Worth a look asks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V141RepoTest {

    private val acct = Source("HDFC", "1234", SourceType.ACCOUNT)
    private lateinit var store: Store
    private lateinit var repo: Repo
    private val day: LocalDate = LocalDate.now().minusDays(3)
    private fun millis(d: LocalDate) = d.atTime(14, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val neft = "Amt Deducted! Rs.400000 from your HDFC Bank A/c XX1234 for NEFT txn via HDFC Bank Online Banking Not you?Call 18002586161"
    private val rfx get() = "UPDATE: INR 1,88,900.00 debited from HDFC Bank XX1234 on ${day.format(DateTimeFormatter.ofPattern("dd-MMM-yy", Locale.ENGLISH)).uppercase()}. Info: RFX 161126BTT00001 USD2000.0@94.45. Avl bal:INR 1,00,000.00"

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.deleteDatabase("spend.db")
        store = Store(ctx)
        store.track(acct)
        repo = Repo(store)
    }

    private fun neftRow() = repo.snapshot().rows.single { it.txn.amountPaise == 400_000_00L }

    @Test fun anUnnamedNeftIsAskedAboutNotCalledUnusual() {
        repo.ingest("VD-HDFCBK-S", neft, millis(day))
        val snap = repo.snapshot()
        assertEquals(1, snap.askAbout.size)
        val keys = snap.unusual.map { it.key }
        assertTrue(keys.toString(), keys.any { it.startsWith("who|") })
        assertTrue(keys.toString(), keys.none { it.startsWith("big|") })
    }

    @Test fun namingItThenFilingItAsFamily() {
        repo.ingest("VD-HDFCBK-S", neft, millis(day))
        repo.nameDebit(neftRow(), "Mother")
        val named = neftRow()
        assertEquals("Mother", named.txn.parsed.counterparty)
        assertEquals(PayeeType.PERSON, named.txn.payeeType)
        // Not asked again once named.
        assertTrue(repo.snapshot().askAbout.isEmpty())
        // "Every payment to Mother is Family": a later NEFT named Mother files itself.
        repo.retag("Mother", PayeeType.PERSON, "Family")
        assertEquals("Family", neftRow().txn.category)
    }

    @Test fun namingItAFriendAndLendingIsNotSpend() {
        repo.ingest("VD-HDFCBK-S", neft, millis(day))
        repo.nameDebit(neftRow(), "A Friend")
        repo.overrideRow(neftRow(), Classifier.LENT, PayeeType.PERSON)
        val r = neftRow()
        assertEquals(Kind.LENT, r.txn.kind)
        assertTrue(repo.snapshot().debts.any { it.name.contains("Friend") })
    }

    @Test fun backToWhatTheBankPrinted() {
        repo.ingest("VD-HDFCBK-S", neft, millis(day))
        repo.nameDebit(neftRow(), "Mother")
        repo.nameDebit(neftRow(), null)
        assertEquals(null, neftRow().txn.parsed.counterparty)
        assertEquals(1, repo.snapshot().askAbout.size)
    }

    @Test fun aRemittanceIsAskedOnceAndCountedOnce() {
        repo.ingest("VM-HDFCBK-S", rfx, millis(day))
        // The same debit seen again as a notification copy must not double it.
        repo.ingest("VM-HDFCBK-S", rfx, millis(day) + 60_000)
        val snap = repo.snapshot()
        val rows = snap.rows.filter { it.txn.amountPaise == 188_900_00L }
        assertEquals(1, rows.size)
        assertEquals(Kind.INVESTMENT_LUMPSUM, rows.single().txn.kind)
        assertTrue(snap.unusual.map { it.key }.toString(), snap.unusual.any { it.key.startsWith("rfx|") })
        // No foreign-charge prompt for it: entering a rupee amount there would count it twice.
        assertTrue(snap.unusual.none { it.key.startsWith("fx|") })
        // Filed (as anything, here family support) -> not asked again, and not an investment.
        repo.overrideRow(rows.single(), "Family", PayeeType.PERSON)
        val after = repo.snapshot()
        assertTrue(after.askAbout.isEmpty())
        assertEquals(Kind.SPEND, after.rows.single { it.txn.amountPaise == 188_900_00L }.txn.kind)
    }
}
