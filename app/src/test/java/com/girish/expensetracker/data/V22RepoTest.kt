package com.girish.expensetracker.data

import androidx.test.core.app.ApplicationProvider
import com.girish.expensetracker.core.Kind
import com.girish.expensetracker.core.Ledger
import com.girish.expensetracker.core.PayeeType
import com.girish.expensetracker.core.SettleUp
import com.girish.expensetracker.core.Source
import com.girish.expensetracker.core.SourceType
import com.girish.expensetracker.core.SpendExport
import com.girish.expensetracker.core.SplitShare
import com.girish.expensetracker.ui.CsvExport
import com.girish.expensetracker.ui.canFile
import com.girish.expensetracker.ui.tripNear
import com.girish.expensetracker.ui.tripViews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.StringWriter
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 2.2 through the real Store and snapshot(): tags in bulk, trips from tags, settling up, the longer CSV. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V22RepoTest {

    private lateinit var store: Store
    private lateinit var repo: Repo
    private var ref = 100000000000L
    private val today: LocalDate = LocalDate.now()

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.deleteDatabase("spend.db")
        store = Store(ctx)
        store.track(Source("HDFC", "1234", SourceType.ACCOUNT))
        repo = Repo(store)
    }

    /** A UPI payment out; [ago] days before today. Returns its alert id. */
    private fun pay(rupees: Int, to: String, ago: Long, hour: Int = 12): Long {
        val d = today.minusDays(ago)
        val sms = "Sent Rs.$rupees.00 From HDFC Bank A/C *1234 To $to On ${d.format(DateTimeFormatter.ofPattern("dd/MM/yy"))} Ref ${ref++} Not You? Call 18002586161"
        return repo.ingestId("VM-HDFCBK-S", sms, d.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())!!
    }

    private fun row(id: Long) = repo.snapshot().rows.single { it.smsId == id }
    private fun own() = repo.snapshot().rows.sumOf { Ledger.ownAmount(it.txn) }

    @Test fun lastUsedTagLeadsAndSpellingStaysOne() {
        val a = pay(100, "CAFE ONE", 40); val b = pay(200, "CAFE TWO", 20)
        assertEquals("Goa", repo.setTags(listOf(row(a)), " Goa "))
        repo.setTags(listOf(row(b)), "office")
        assertEquals("office", repo.snapshot().tagsFor(today).first())
        assertEquals("Goa", repo.setTags(listOf(row(b)), "goa"))
        assertEquals(listOf("Goa", "office"), repo.snapshot().recentTags)
        assertEquals("Goa", repo.snapshot().tagsFor(today).first())
    }

    @Test fun bulkTagAndItsUndo() {
        val ids = listOf(pay(100, "CAFE ONE", 5), pay(200, "CAFE TWO", 4), pay(300, "CAFE THREE", 3))
        repo.setTags(listOf(row(ids[0])), "office")
        val rows = ids.map(::row)
        val snap = repo.snapshot()
        val before = rows.associate { it.key!! to snap.tagOf(it) }
        repo.setTags(rows, "Goa")
        assertEquals(setOf("Goa"), repo.snapshot().tags.values.toSet())
        repo.restoreTags(before)
        val after = repo.snapshot()
        assertEquals(listOf("office", null, null), ids.map { id -> after.tagOf(row(id)) })
    }

    @Test fun bulkFilingLeavesThePayeeAloneAndUndoes() {
        val a = pay(100, "CAFE ONE", 5); val b = pay(200, "CAFE TWO", 4); val other = pay(50, "CAFE ONE", 2)
        val was = listOf(a, b).map { row(it).txn.category }
        val rows = listOf(row(a), row(b)); assertTrue(rows.all(::canFile))
        val before = repo.fileAll(rows, "Food", PayeeType.MERCHANT)
        assertEquals(listOf("Food", "Food"), listOf(a, b).map { row(it).txn.category })
        assertEquals(was[0], row(other).txn.category)
        repo.restoreFiling(before)
        assertEquals(was, listOf(a, b).map { row(it).txn.category })
    }

    @Test fun aTripBuildsItselfFromTagsAndOffersTheRest() {
        val inTrip = listOf(pay(100, "CAFE ONE", 12), pay(200, "CAFE TWO", 9)); val flight = pay(5000, "SOME AIR", 30)
        val forgotten = pay(300, "CAFE THREE", 10); val before = pay(400, "SHOE SHOP", 15); val far = pay(500, "CAFE FOUR", 60)
        val snap0 = repo.snapshot()
        listOf(inTrip[0], inTrip[1], flight, forgotten, before, far).map(::row).filter { it.txn.payeeType != PayeeType.MERCHANT }
            .let { repo.fileAll(it, "Food", PayeeType.MERCHANT) }
        assertTrue(tripViews(snap0).isEmpty())
        repo.setTags((inTrip + flight).map(::row), "Goa")
        val snap = repo.snapshot()
        val v = tripViews(snap).single()
        assertEquals(today.minusDays(12) to today.minusDays(9), v.start to v.end)
        assertEquals(5_300_00L, v.rows.sumOf { it.txn.amountPaise })
        val near = tripNear(snap, v)
        assertEquals(listOf(forgotten), near.during.map { it.smsId })
        assertEquals(listOf(before), near.around.map { it.smsId })
    }

    /** The owner paid 4,000 split in half; the friend paid 5,326 for both; the owner sent 663 to close it. */
    private fun trip(marked: Boolean): Pair<Long, Long> {
        val hotel = pay(4000, "HILL HOTEL", 10); repo.fileAll(listOf(row(hotel)), "Travel", PayeeType.MERCHANT)
        repo.setSplit(row(hotel), listOf(SplitShare("John Smith", 2_000_00, "JOHN SMITH", settled = marked)))
        val last = pay(663, "JOHN SMITH", 5); repo.fileAll(listOf(row(last)), "Travel", PayeeType.PERSON)
        return hotel to last
    }

    private fun settle(last: Long, marked: Boolean): Repo.SettledUp {
        val net = repo.snapshot().let { s -> s.debts.sumOf { it.leftPaise } - s.iOwe.sumOf { it.leftPaise } } + if (marked) 2_000_00 else 0
        val x = row(last).txn
        val r = SettleUp.work(listOf(SettleUp.Friend("John Smith", "JOHN SMITH", net)), 0, SettleUp.End.Paid(x.amountPaise - x.settlesPaise)) as SettleUp.Result.Add
        assertEquals(2_663_00L, r.totalPaise)
        return repo.settleUp(r.parts, today.minusDays(10), "Travel", "", "Goa", row(last)) { marked }
    }

    @Test fun settlingUpLeavesNoBalanceAndTheRealShare() {
        val (_, last) = trip(marked = false)
        val ownBefore = own()
        val done = settle(last, false)
        val snap = repo.snapshot()
        assertTrue("debts ${snap.debts}", snap.debts.isEmpty()); assertTrue("iOwe ${snap.iOwe}", snap.iOwe.isEmpty())
        // Half of the hotel plus half of what the friend paid.
        assertEquals(4_663_00L, own())
        assertEquals("Goa", snap.tagOf(snap.rows.single { it.manualId != null }))
        repo.undoSettleUp(done)
        assertEquals(ownBefore, own())
        assertEquals(2_000_00L, repo.snapshot().debts.sumOf { it.leftPaise })
        assertTrue(repo.snapshot().rows.none { it.manualId != null })
        assertTrue(repo.snapshot().tags.isEmpty())
    }

    @Test fun sharesTickedPaidBeforehandStillSettle() {
        val (hotel, last) = trip(marked = true)
        val done = settle(last, true)
        val snap = repo.snapshot()
        assertTrue("debts ${snap.debts}", snap.debts.isEmpty()); assertTrue("iOwe ${snap.iOwe}", snap.iOwe.isEmpty())
        assertEquals(4_663_00L, own())
        repo.undoSettleUp(done)
        assertTrue(row(hotel).txn.splitWith.single().settled)
    }

    @Test fun anEntryTypedLateIsStillSettledByTheEarlierTransfer() {
        val last = pay(600, "JOHN SMITH", 3); repo.fileAll(listOf(row(last)), "Travel", PayeeType.PERSON)
        repo.addTheyPaid(today.minusDays(4), 600_00, "John Smith", "JOHN SMITH", "Food", "")
        val snap = repo.snapshot()
        assertTrue("iOwe ${snap.iOwe}", snap.iOwe.isEmpty())
        assertEquals(Kind.REPAID, snap.rows.single { it.smsId == last }.txn.kind)
        assertEquals(600_00L, own())
    }

    @Test fun theLongerCsvStillReadsBack() {
        val (_, last) = trip(marked = false)
        repo.setTags(repo.snapshot().rows, "Goa, 2026")
        val snap = repo.snapshot()
        val text = StringWriter().also { CsvExport.write(snap, it) }.toString()
        val head = text.lineSequence().first().split(",")
        assertEquals(18, head.size)
        val hotel = text.lines().single { "HILL HOTEL" in it }
        assertTrue(hotel, hotel.endsWith(""","2000.00","Goa, 2026","Goa, 2026",John Smith,2000.00,no,out,merchant""".replaceFirst("\"2000.00\"", "2000.00")))
        // Cleared by settling up, though nobody ticked the share.
        settle(last, false)
        val after = StringWriter().also { CsvExport.write(repo.snapshot(), it) }.toString().lines().single { "HILL HOTEL" in it }
        assertTrue(after, after.endsWith("John Smith,2000.00,yes,out,merchant"))
        assertTrue(SpendExport.isExport(text))
        val back = SpendExport.parse(text)
        assertEquals(snap.rows.size, back.rows.size)
        assertEquals(snap.rows.sumOf { it.txn.amountPaise }, back.rows.sumOf { it.amountPaise })
        assertNull(snap.rows.firstOrNull { it.key == null }); assertTrue(last > 0)
    }

    @Test fun filingTagsCashEntries() {
        val id = store.addManual(today, 5000, "Tea", "Food"); val sms = pay(100, "CAFE ONE", 1)
        val said = repo.applyFiling("# spend filing\ntag|cash:$id|group-split\ntag|$sms|office\ntag|cash:x|bad")
        assertTrue(said, "Filed 2 payments" in said && "1 lines not understood" in said)
        val s = repo.snapshot()
        assertEquals("group-split", s.tagOf(s.rows.single { it.manualId == id })); assertEquals("office", s.tagOf(s.rows.single { it.smsId == sms }))
    }

    @Test fun filingMarksReturnsAndUndoesSplits() {
        val bill = pay(1000, "CAFE ONE", 5)
        val d = today.minusDays(4)
        val back = repo.ingestId("VM-HDFCBK-S", "Credit Alert! Rs.300.00 credited to HDFC Bank A/c XX1234 on ${d.format(DateTimeFormatter.ofPattern("dd-MM-yy"))} from VPA emmaray@okaxis (UPI ${ref++})", d.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())!!
        assertEquals(Kind.PERSON_CREDIT, row(back).txn.kind); assertEquals(100000L, own())
        repo.applyFiling("# spend filing\nback|$back"); repo.applyFiling("# spend filing\nback|$back")
        assertEquals(70000L, own())
        repo.applyFiling("# spend filing\nsplit|$bill|Emma|400|x|settled"); assertEquals(30000L, own())
        repo.applyFiling("# spend filing\nunsplit|$bill"); assertEquals(70000L, own())
    }
}
