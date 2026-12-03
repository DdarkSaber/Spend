package com.girish.expensetracker.core

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Runs StatementText over the text of real statement PDFs (-Dpdftext=a.txt;b.txt, one file per PDF, extracted on the
 * owner's PC) and prints what it reads. Report only, skipped without the files; the output stays on that machine.
 */
class StatementPdfReport {
    @Test fun report() {
        val files = System.getProperty("pdftext").orEmpty().split(';').filter { it.isNotBlank() }.map(::File).filter { it.exists() }
        assumeTrue(files.isNotEmpty())
        for (f in files) {
            val p = StatementText.parse(f.readLines(), f.name.substringAfter('-'))
            println("PDF ${f.name}: bank=${p.bank} last4=${p.last4} type=${p.type} ${p.from}..${p.to} rows=${p.rows.size} unread=${p.unread} check=${p.check} due=${p.totalDuePaise} by=${p.dueDate}")
            p.rows.forEach { r -> println("PDF   ${r.day} ${if (r.debit) "DR" else "CR"} ${"%,.2f".format(r.amountPaise / 100.0)} ${r.description.take(70)}") }
        }
    }
}
