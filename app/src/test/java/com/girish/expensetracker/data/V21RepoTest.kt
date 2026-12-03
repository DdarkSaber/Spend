package com.girish.expensetracker.data

import androidx.test.core.app.ApplicationProvider
import com.girish.expensetracker.core.Archive
import com.girish.expensetracker.core.Ledger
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

/** 2.1 through the real Store and snapshot(): hidden twins, foreign charges, Dismiss, cards from a history file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V21RepoTest {

    private val acct = Source("HDFC", "1234", SourceType.ACCOUNT)
    private val icici = Source("ICICI", "4321", SourceType.CARD)
    private lateinit var store: Store
    private lateinit var repo: Repo
    private val day: LocalDate = LocalDate.now().minusDays(2)
    private fun millis(d: LocalDate, h: Int = 14, m: Int = 0) = d.atTime(h, m).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val iciciDay get() = day.format(DateTimeFormatter.ofPattern("dd-MMM-yy", Locale.ENGLISH))

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.deleteDatabase("spend.db")
        store = Store(ctx)
        store.track(acct); store.track(icici)
        repo = Repo(store)
    }

    private fun usd(amount: String, limit: String) =
        "USD $amount spent using ICICI Bank Card XX4321 on $iciciDay on ANTHROPIC, PBC. Avl Limit: INR $limit. If not you, call 1800 2662/SMS BLOCK 4321 to 9215676766."

    @Test fun aHiddenAlertStillStandsForItsStatementRow() {
        val sms = "Sent Rs.50000.00 From HDFC Bank A/C *1234 To ASHA RAO On ${day.format(DateTimeFormatter.ofPattern("dd/MM/yy"))} Ref 123456789012 Not You? Call 18002586161"
        val id = repo.ingestId("VM-HDFCBK-S", sms, millis(day))!!
        store.addStatementRows(acct, listOf(StatementRow(day, 50_000_00, true, "UPI-ASHA RAO-asha@okaxis-123456789012", batch = "b1")))
        assertEquals(1, repo.snapshot().rows.count { it.txn.amountPaise == 50_000_00L })
        repo.markNotSpend(id)
        assertEquals(0, repo.snapshot().rows.count { it.txn.amountPaise == 50_000_00L })
    }

    @Test fun aForeignChargeIsCountedFromTheLimitDrop() {
        repo.ingest("JX-ICICIT-S", "INR 500.00 spent using ICICI Bank Card XX4321 on $iciciDay on SOME SHOP. Avl Limit: INR 1,50,000.00. If not you, call 1800 2662", millis(day, 13, 40))
        repo.ingest("JM-ICICIT-S", usd("53.10", "1,45,051.08"), millis(day, 14, 14))
        val snap = repo.snapshot()
        val row = snap.rows.single { it.txn.parsed.counterparty == "ANTHROPIC, PBC" }
        assertEquals(4_948_92L, row.txn.amountPaise)
        assertTrue(snap.foreign.isEmpty())
        assertTrue(snap.unparsed.isEmpty())
    }

    @Test fun aForeignChargeEnteredInRupeesGivesWayToTheStatementRow() {
        repo.ingest("JM-ICICIT-S", usd("53.10", "1,45,051.08"), millis(day))
        val charge = repo.snapshot().foreign.single()
        repo.enterForeign(charge, day, 4_950_00, "Foreign charge USD 53.10", "Subscriptions")
        var snap = repo.snapshot()
        assertTrue(snap.foreign.isEmpty())
        assertEquals(4_950_00L, snap.rows.single { it.manualId != null }.txn.amountPaise)
        // The card statement brings the exact rupees: it replaces the entry, in the owner's category, counted once.
        store.addStatementRows(icici, listOf(StatementRow(day, 4_948_92, true, "ANTHROPIC, PBC SAN FRANCISCO US", batch = "pdf1")))
        snap = repo.snapshot()
        assertTrue(snap.rows.none { it.manualId != null })
        val stmt = snap.rows.single { it.stmtId != null && it.txn.amountPaise == 4_948_92L }
        assertEquals("Subscriptions", stmt.txn.category)
        assertEquals(4_948_92L, snap.rows.filter { it.txn.day == day }.sumOf { Ledger.ownAmount(it.txn) })
    }

    @Test fun aDismissedItemStaysGoneAfterARestore() {
        repo.ingest("JM-ICICIT-S", usd("53.10", "1,45,051.08"), millis(day))
        val key = repo.snapshot().unusual.single { it.key.startsWith("fx|") }.key
        repo.dismissLook(key)
        assertTrue(repo.snapshot().unusual.none { it.key == key })
        val backup = store.dump()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.deleteDatabase("spend.db")
        val fresh = Store(ctx).apply { restore(backup) }
        assertTrue(Repo(fresh).snapshot().unusual.none { it.key == key })
    }

    @Test fun cardsSeenOnlyInAHistoryFileAreCounted() {
        val old = Source("HDFC", "9876", SourceType.CARD)
        val lines = listOf("""{"format":"spend-archive","v":1}""") + (1..3).map { i ->
            val d = day.minusDays(40L + i)
            val body = "Rs.${100 * i} spent on HDFC Bank Card x9876 at SHOP $i on ${d}:10:00:0$i.Not U? To Block & Reissue Call 18002586161/SMS BLOCK CC 9876 to 7308080808"
            """{"t":"alert","channel":"archive:truecaller","sender":"TC-HDFCBK-T","body":"$body","at":${millis(d)}}"""
        }
        repo.importArchive(Archive.parse(lines))
        assertTrue(old in store.tracked())
        assertEquals(3, repo.snapshot().rows.count { it.txn.parsed.source == old })
    }
}
