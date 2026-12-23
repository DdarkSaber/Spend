package com.girish.expensetracker.data

import androidx.test.core.app.ApplicationProvider
import com.girish.expensetracker.core.Ledger
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Opens the spend.db from a debug bundle (-Dbundle=<spend.db>) with the real Store and prints what snapshot() makes of
 * it: the month, the rows given with -Dids=1,2,3, card OTPs without a spend, and "Worth a look". Report only, skipped
 * without the file, so CI and other machines are unaffected; the output stays on the machine that runs it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BundleReportTest {

    private fun rs(p: Long) = "%,d".format(p / 100)

    @Test fun report() {
        val path = System.getProperty("bundle").orEmpty()
        assumeTrue(path.isNotEmpty() && File(path).exists())
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.deleteDatabase("spend.db")
        File(path).copyTo(ctx.getDatabasePath("spend.db").apply { parentFile?.mkdirs() }, overwrite = true)
        val repo = Repo(Store(ctx))
        // -Dtrack=HDFC:1234:CARD,...: sources to track first; -Darchive=<file>: a history file imported first.
        System.getProperty("track")?.split(',')?.filter { it.count { c -> c == ':' } == 2 }?.forEach { t ->
            val (b, l, ty) = t.split(':'); repo.store.track(com.girish.expensetracker.core.Source(b, l, com.girish.expensetracker.core.SourceType.valueOf(ty)))
        }
        System.getProperty("archive")?.takeIf { it.isNotEmpty() }?.let { a ->
            println("REPORT archive " + repo.importArchive(com.girish.expensetracker.core.Archive.parse(File(a).readLines())))
        }
        // -Dfiling=<file>: a filing file applied first, to check it before it goes to the phone.
        System.getProperty("filing")?.takeIf { it.isNotEmpty() }?.let { println("REPORT filing " + repo.applyFiling(File(it).readText())) }
        val snap = repo.snapshot()
        println("REPORT today=${snap.today} month=${rs(snap.monthTotal)} rows=${snap.rows.size}")
        println("REPORT nis=${snap.notInStatement.size} ask=${snap.askAbout.size}")
        snap.cards.forEach { h -> println("REPORT card ${h.card.bank} ${h.card.last4} out=${rs(h.outstandingPaise)} stmt=${h.statement?.statementDate} due=${h.statement?.totalDuePaise?.let(::rs)} by=${h.statement?.dueDate} pdf=${h.statement?.fromPdf} paid=${rs(h.paidSinceStatementPaise)} left=${h.billLeftPaise?.let(::rs)}") }
        println("REPORT own month=${rs(snap.monthTotal)} week=${rs(snap.txns.filter { it.day > snap.today.minusDays(7) }.sumOf(com.girish.expensetracker.core.Ledger::ownAmount))}")
        snap.rows.filter { it.txn.kind == com.girish.expensetracker.core.Kind.INVESTMENT_LUMPSUM && it.txn.day > snap.today.minusDays(120) }.forEach { r -> println("REPORT inv ${r.txn.day} ${r.channel} ${rs(r.txn.amountPaise)} ${r.txn.parsed.source.bank}${r.txn.parsed.source.last4} ${(r.rawBody ?: r.txn.parsed.narration).orEmpty().take(90)}") }
        snap.rows.filter { com.girish.expensetracker.core.Ledger.ownAmount(it.txn) >= 1000000 }.forEach { r -> println("REPORT wk ${r.txn.day} ${r.channel} ${r.txn.kind} '${r.txn.category}' '${r.txn.parsed.counterparty}' ${rs(com.girish.expensetracker.core.Ledger.ownAmount(r.txn))} ${r.txn.parsed.source.bank}${r.txn.parsed.source.last4} ${(r.rawBody ?: r.txn.parsed.narration).orEmpty().take(50)}") }
        val ids = System.getProperty("ids").orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
        snap.rows.filter { it.smsId in ids }.forEach { r ->
            val t = r.txn
            println("REPORT sms=${r.smsId} ${t.day} ${t.kind} '${t.category}' '${t.parsed.counterparty}' ${rs(t.amountPaise)} month=${rs(Ledger.monthAmount(t))}" +
                (if (t.splitWith.isNotEmpty()) " split=${t.splitWith.map { "${it.name}:${rs(it.sharePaise)}" }}" else ""))
        }
        // -Dstmtfrom=<id>: statement rows from that row id on (one import) that count as their own payment.
        System.getProperty("stmtfrom")?.toLongOrNull()?.let { from ->
            snap.rows.filter { (it.stmtId ?: 0) >= from }.forEach { r ->
                val t = r.txn
                println("REPORT stmt=${r.stmtId} ${t.day} ${t.kind} '${t.category}' ${rs(t.amountPaise)} month=${rs(Ledger.monthAmount(t))} ${t.parsed.narration.orEmpty().take(60)}")
            }
        }
        // -Ddump=<rupees>: every row from that amount up (one line each), to plan bulk filing.
        System.getProperty("dump")?.toLongOrNull()?.let { min ->
            snap.rows.filter { it.txn.amountPaise >= min * 100 }.sortedBy { it.txn.day }.forEach { r ->
                val t = r.txn
                val id = r.smsId?.toString() ?: r.stmtId?.let { "-$it" } ?: "m${r.manualId}"
                println("DUMP $id|${t.day}|${t.parsed.direction}|${t.kind}|${t.payeeType}|${t.category}|${t.parsed.counterparty}|${rs(t.amountPaise)}|own=${rs(Ledger.ownAmount(t))}|${t.parsed.source.bank}${t.parsed.source.last4}|${r.channel}|${(t.parsed.narration ?: r.rawBody).orEmpty().replace('\n', ' ').take(70)}")
            }
        }
        snap.otpMissing.forEach { println("REPORT otp ${it.at} ${it.bank} ${it.last4} ${rs(it.amountPaise)} ${it.merchant}") }
        snap.unusual.forEach { println("REPORT look ${it.day} ${it.key.substringBefore('|')} ${it.title}") }
        snap.debts.forEach { println("REPORT owed ${it.name} ${rs(it.leftPaise)}") }
    }
}
