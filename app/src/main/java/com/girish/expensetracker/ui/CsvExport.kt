package com.girish.expensetracker.ui

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.girish.expensetracker.core.Ledger
import com.girish.expensetracker.data.Snapshot
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Writes the ledger to Download/Spend/spend-<timestamp>.csv. No storage permission is needed for app-created downloads. */
object CsvExport {

    fun export(context: Context, snap: Snapshot): String {
        val name = "spend-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".csv"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/csv")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Spend")
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create $name")
        context.contentResolver.openOutputStream(uri)!!.bufferedWriter().use { write(snap, it) }
        return "Download/Spend/$name"
    }

    internal fun write(snap: Snapshot, w: java.io.Writer) {
        w.write("date,time,kind,category,payee,source,amount_rupees,counts_today,counts_month,layout,own_spend,tag,trip,shared_with,others_share,shared_settled,direction,payee_type\n")
        val trips = tripViews(snap).map { it.name to it.rows.toHashSet() }
        for (row in snap.rows) {
            val t = row.txn
            val cells = listOf(
                t.day.toString(),
                t.receivedAt.toLocalTime().withNano(0).toString(),
                t.kind.name,
                t.category,
                t.parsed.counterparty.orEmpty(),
                sourceLabel(t.parsed.source),
                rupeesPlain(t.amountPaise),
                rupeesPlain(Ledger.todayAmount(t)),
                rupeesPlain(Ledger.monthAmount(t)),
                t.parsed.template.name,
                // Added in 2.2, after the columns the import reads back. own_spend is the column to add up: the
                // owner's own spending, without investments or money to family.
                rupeesPlain(Ledger.ownAmount(t)),
                snap.tagOf(row).orEmpty(),
                trips.firstOrNull { row in it.second }?.first.orEmpty(),
                t.splitWith.map { it.name }.distinct().joinToString("; "),
                if (t.splitWith.isEmpty()) "" else rupeesPlain(t.splitWith.sumOf { it.sharePaise }),
                when { t.splitWith.isEmpty() -> ""; t.splitWith.all { settled(snap, t, it) } -> "yes"; t.splitWith.any { settled(snap, t, it) } -> "part"; else -> "no" },
                if (t.parsed.direction == com.girish.expensetracker.core.Direction.DEBIT) "out" else "in",
                t.payeeType?.name?.lowercase().orEmpty(),
            )
            w.write(cells.joinToString(",") { csv(it) })
            w.write("\n")
        }
    }

    /** Ticked paid, or cleared by a payback: debts clear oldest first, so nothing from that day or before is still owed. */
    private fun settled(snap: Snapshot, t: com.girish.expensetracker.core.Txn, s: com.girish.expensetracker.core.SplitShare): Boolean =
        s.settled || snap.debts.none { d -> d.since <= t.day && ((s.label != null && s.label == d.label) || com.girish.expensetracker.core.People.same(s.name, d.name)) }

    private fun rupeesPlain(paise: Long) = "%.2f".format(java.util.Locale.ENGLISH, paise / 100.0)

    private fun csv(raw: String): String {
        // Text from SMS must never run as a formula when the file is opened in Excel or Sheets.
        val s = if (raw.isNotEmpty() && raw[0] in "=+-@\t\r" && raw.toDoubleOrNull() == null) "'$raw" else raw
        return if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }
}
