package com.girish.expensetracker.core

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import kotlin.math.abs

/**
 * Reads a bank or credit card statement from the text of its PDF (one string per line, all pages in order).
 *
 * Bank layouts differ, so the reader relies on what every statement has rather than on one bank's columns:
 *  - a transaction line starts with a date and ends with amounts that have two decimals;
 *  - an account statement prints the running balance as the last amount, so each row's direction is the one that
 *    takes the previous balance to this one, and the whole statement must chain from opening to closing balance;
 *  - a card statement marks credits (Cr, C, a minus sign) and prints a previous balance and a total due, so
 *    previous + debits - credits must equal the total due.
 * [Check] says whether the numbers add up. A statement that doesn't add up is not imported: a wrong row there would
 * silently change totals.
 */
object StatementText {

    sealed interface Check {
        val note: String
        /** Every row and the totals agree. */
        data class Balanced(override val note: String) : Check
        /** The numbers don't add up: something was misread. */
        data class Off(val diffPaise: Long, override val note: String) : Check
        /** No totals to check against (they weren't found in the text). */
        data class Unchecked(override val note: String) : Check
    }

    data class Parsed(
        val bank: String?,
        val last4: String?,
        val type: SourceType,
        val from: LocalDate?,
        val to: LocalDate?,
        val rows: List<CsvRow>,
        val check: Check,
        /** Lines that started with a date but had no amount to read. */
        val unread: Int,
        /** A card statement's total due (only when found) and payment due date. */
        val totalDuePaise: Long? = null,
        val dueDate: LocalDate? = null,
    )

    private val I = RegexOption.IGNORE_CASE
    private const val MON = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*"
    private val dateToken = Regex(
        "(\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}|\\d{1,2}[ -]$MON[ ,-]*\\d{2,4}|\\d{4}-\\d{2}-\\d{2}|\\d{1,2}$MON\\d{2,4})", I,
    )
    /** A row's date at the start of a line, after an optional serial number ("1 01/11/2026 ..."). */
    private val dateAtStart = Regex("^\\s*(?:\\d{1,4}\\s+(?=\\d))?${dateToken.pattern}(?=\\s|$)", I)
    /** The same without the serial: for value-date columns after the first date. */
    private val dateNext = Regex("^\\s*${dateToken.pattern}(?=\\s|$)", I)
    /** An amount always has two decimals in a statement (reference numbers and reward points have none). */
    private val amountToken = Regex("(?<![\\w.,/])(-)?((?:\\d{1,3}(?:,\\d{2,3})+|\\d+)\\.\\d{2})(?![\\d])(?:\\s?(Cr|Dr|C|D)\\b)?", I)
    private val stopLine = Regex(
        "^(?:opening|closing|previous|b/?f|c/?f|brought forward|carried forward)\\b|statement summary|account summary|\\btotal\\b|" +
            "page \\d+ (?:of|/) ?\\d+|^page no\\.?\\s*:?\\s*\\d+|end of statement|minimum amount due|payment due date|statement date|reward points|" +
            "credit limit|available (?:credit )?limit|important (?:information|messages)|this is a (?:computer|system)",
        I,
    )
    private val openingBal = Regex("\\b(?:(?:opening|previous)\\s*(?:balance|bal\\.?|dues)|b/f|brought forward)\\b[^0-9\\n\\-]{0,40}(-?[\\d,]+\\.\\d{2})\\s?(Cr|Dr)?", I)
    private val closingBal = Regex("\\b(?:closing|available|c/?f|carried forward)\\s*(?:balance|bal\\.?)[^0-9\\n\\-]{0,40}(-?[\\d,]+\\.\\d{2})\\s?(Cr|Dr)?", I)
    private val totalDue = Regex("(?:total amount due|total dues|total outstanding|total amount payable|closing balance)[^0-9\\n\\-]{0,40}(-?[\\d,]+\\.\\d{2})\\s?(Cr|Dr)?", I)
    private val openLabel = Regex("opening (?:balance|bal)", I)
    private val closeLabel = Regex("closing (?:balance|bal)", I)
    private val prevLabel = Regex("previous (?:balance|statement)|opening (?:balance|bal)|last statement balance", I)
    private val totalLabel = Regex("total amount due|total dues|total outstanding|total amount payable|closing balance", I)
    private val period = Regex("(?:from|period|statement period|for the period)\\s*:?\\s*${dateToken.pattern}\\s*(?:to|-|–|till)\\s*:?\\s*${dateToken.pattern}", I)
    private val cardWords = Regex("credit card|card statement|total amount due|minimum amount due|total dues", I)
    private val cardNumber = Regex("\\b(\\d{4,6})[\\sX*-]*[X*]{2,}[\\sX*-]*(\\d{4})\\b|(?:card (?:no|number)\\.?\\s*:?\\s*)[X*\\s-]*(\\d{4})\\b", I)
    private val accountNumber = Regex("(?:account|a/c|acct)\\s*(?:no|number|num)?\\.?\\s*:?\\s*([X*\\d][X*\\d\\s-]{4,22}\\d)", I)
    private val creditWords = Regex(
        "payment received|thank you|payment - thank|reversal|refund|cashback|cash back|\\bby transfer\\b|\\bby clg\\b|" +
            "upi/cr|neft cr|imps cr|credit interest|int\\.? ?pd|deposit|\\bdep tfr\\b|\\bcr\\b",
        I,
    )
    /** A description that says its own direction (SBI "WDL TFR" / "DEP TFR", UPI "/DR/" or "/CR/"). */
    private val explicitDirection = Regex("^(?:wdl|dep) tfr\\b|^(?:to|by) transfer\\b|upi/(?:dr|cr)/", I)

    /** Marks a row of a family member's add-on card ("… · add-on card ALICESMITH M P"). */
    const val ADDON_MARK = " · add-on card "

    private val fullBanks = listOf(
        Regex("sbi ?card|state bank of india|sbi\\.co\\.in", I) to "SBI",
        Regex("hdfc bank", I) to "HDFC",
        Regex("icici bank", I) to "ICICI",
        Regex("dcb bank", I) to "DCB",
        Regex("axis bank", I) to "AXIS",
        Regex("kotak mahindra", I) to "KOTAK",
        Regex("yes bank", I) to "YES",
        Regex("idfc first", I) to "IDFC",
        Regex("indusind bank", I) to "INDUSIND",
    )
    private val accountWords = Regex("statement of account|account statement|withdrawal amt|deposit amt", I)
    private val accountLabel = Regex("^(?:account|a/c|acct)\\s*(?:no|number|num)\\.?\\s*:?$", I)

    /**
     * A value printed away from its label (SBI: a column of labels "Account Number :", then a column of values):
     * the n-th label line pairs with the n-th value line that fits [value] after the label block.
     */
    private fun labelValue(lines: List<String>, label: Regex, value: Regex): String? {
        val i = lines.indexOfFirst { label.matches(it) }
        if (i < 0) return null
        // The label block: the run of "Label :" lines around it; the values follow it in the same order.
        val isLabel = { l: String -> l.endsWith(":") && l.any(Char::isLetter) }
        var start = i; while (start > 0 && isLabel(lines[start - 1])) start--
        var end = i; while (end + 1 < lines.size && isLabel(lines[end + 1])) end++
        val v = lines.getOrNull(end + 1 + (i - start)) ?: return null
        return v.takeIf { value.matches(it) }?.filter(Char::isDigit)?.takeIf { it.length >= 6 }
    }

    private val banks = listOf(
        Regex("sbi ?card|sbi credit card|state bank of india|\\bsbi\\b", I) to "SBI",
        Regex("hdfc bank|\\bhdfc\\b", I) to "HDFC",
        Regex("icici bank|\\bicici\\b", I) to "ICICI",
        Regex("dcb bank|\\bdcb\\b", I) to "DCB",
        Regex("axis bank", I) to "AXIS",
        Regex("kotak", I) to "KOTAK",
        Regex("yes bank", I) to "YES",
        Regex("idfc first", I) to "IDFC",
        Regex("indusind", I) to "INDUSIND",
    )

    /** "17/10/2026| 18:25" (HDFC card): the time after the date's bar is not part of the row. */
    private val dateBarTime = Regex("(\\d{1,2}/\\d{1,2}/\\d{2,4})\\s*\\|\\s*(?:\\d{1,2}:\\d{2}(?::\\d{2})?)?")
    /** "+ C 21,421.83": a credit marked with a plus (HDFC card), the rupee sign read as "C", "`" or "₹". */
    private val plusAmount = Regex("(?<=^|\\s)\\+\\s*(?:₹|`|C|Rs\\.?|INR)?\\s?(\\d[\\d,]*\\.\\d{2})(?!\\d)", I)
    /** The rupee sign before an amount, as the PDF's font gives it ("₹", "`" or a plain "C"). */
    private val rupeeSign = Regex("(?<=^|\\s|[(=])(?:₹|`|C|Rs\\.?|INR)\\s?(?=\\d[\\d,]*\\.\\d{2}(?!\\d))", I)
    /** A line that is only a period: "13 Oct, 2026 - 12 Nov, 2026" (its label is on another line). */
    private val bareRange = Regex("^${dateToken.pattern}\\s*(?:to|-|–)\\s*${dateToken.pattern}$", I)

    /** One line as the readers below expect it: bar-and-time after dates, plus-marked credits and rupee signs undone. */
    private fun clean(line: String): String {
        var l = line.replace(Regex("\\s+"), " ").trim()
        l = dateBarTime.replace(l) { it.groupValues[1] + " " }
        l = plusAmount.replace(l) { "${it.groupValues[1]} Cr" }
        l = rupeeSign.replace(l, "")
        // HDFC's "PI" column prints a bullet glyph ("l") after each amount.
        l = Regex("(?<=\\d\\.\\d{2}(?: Cr)?)(?:\\s+l)+$").replace(l, "")
        return l.replace(Regex("\\s+"), " ").trim()
    }

    fun parse(rawLines: List<String>, fileName: String = ""): Parsed {
        val lines = rawLines.flatMap { it.split('\n', '\r') }.map(::clean).map { it.replace(' ', ' ').replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }
        val all = lines.joinToString("\n")
        val head = lines.take(80).joinToString("\n")
        // An account statement can name a credit card in its relationship summary; its own columns say what it is.
        val isCard = cardWords.containsMatchIn(head) && !accountWords.containsMatchIn(lines.take(400).joinToString("\n"))
        val type = if (isCard) SourceType.CARD else SourceType.ACCOUNT
        // The card number can sit below the first page's tables (HDFC), so the whole text is the fallback.
        // SBI Card prints only "XX21"; its file name ("SBI_Card_Statement_4321_01-12-2026.pdf") has all four digits.
        val nameDigits = Regex("(?<![\\d-])(\\d{4})(?![\\d-])").find(fileName)?.groupValues?.get(1)
        val last4 = if (isCard) (cardNumber.find(head) ?: cardNumber.find(all))?.let { m -> (m.groupValues[2].ifEmpty { m.groupValues[3] }).takeLast(4) }
            ?: nameDigits?.takeIf { d -> Regex("X{2,}\\s?(\\d{2})\\b").findAll(all).any { d.endsWith(it.groupValues[1]) } }
            else (accountNumber.find(head)?.groupValues?.get(1)?.filter(Char::isDigit)?.takeIf { it.length >= 4 }
                ?: labelValue(lines.take(400), accountLabel, Regex("^[X*\\d][X*\\d\\s-]{6,22}\\d$")))?.takeLast(4)

        // Rows: a line that starts with a date opens one; the next lines without a date belong to it (wrapped
        // descriptions), until a summary or footer line.
        data class Block(val day: LocalDate, val text: StringBuilder, var lines: Int = 1, val holder: String? = null)
        // SBI Card lists each card holder's rows under "TRANSACTIONS FOR <NAME>". The primary holder's name is printed
        // again elsewhere (address, cashback summary); an add-on holder's is not.
        val holderLine = Regex("^transactions for (.+)$", I)
        var holder: String? = null
        val blocks = mutableListOf<Block>()
        var open: Block? = null
        val inRow = BooleanArray(lines.size)
        for ((li, l) in lines.withIndex()) {
            val d = dateAtStart.find(l)
            val day = d?.let { parseDate(it.groupValues[1]) }
            holderLine.matchEntire(l)?.let { holder = it.groupValues[1].trim(); open = null; continue }
            if (day != null) {
                open = Block(day, StringBuilder(l.substring(d.range.last + 1).trim()), holder = holder).also { blocks += it }; inRow[li] = true
            } else if (stopLine.containsMatchIn(l)) {
                open = null
            } else if (open != null && open.lines < 10) {
                open.text.append(' ').append(l); open.lines++; inRow[li] = true
            }
        }

        // The statement's own bank prints its full name in its header, footer and address; a bank named in a
        // narration ("WDL TFR INB ICICI Bank Credit") sits inside a row. Most full names outside the rows wins, then
        // most anywhere, then the earliest bare name.
        val outside = lines.filterIndexed { i, _ -> !inRow[i] }.joinToString("\n")
        fun mostNamed(text: String) = fullBanks.map { (re, b) -> b to re.findAll(text).count() }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
        val bank = mostNamed(outside) ?: mostNamed(all)
            ?: banks.mapNotNull { (re, b) -> re.find(head)?.let { it.range.first to b } }.minByOrNull { it.first }?.second

        val holders = blocks.mapNotNull { it.holder }.toSet()
        val unnamedElsewhere = holders.filter { h -> lines.none { h in it && !holderLine.matches(it) } }.toSet()
        // Only when the primary holder is told apart: a statement with one holder, or none found, tags nothing.
        val addOn = if (holders.size >= 2 && unnamedElsewhere.size < holders.size) unnamedElsewhere else emptySet()

        data class Raw(val day: LocalDate, val desc: String, val amounts: List<Long>, val marks: List<String>)
        var unread = 0
        val raws = blocks.mapNotNull { b ->
            // Leading value-date columns are dates, not part of the description.
            var text = b.text.toString()
            while (true) { val m = dateNext.find(text) ?: break; text = text.substring(m.range.last + 1).trim() }
            val found = amountToken.findAll(text).toList()
            if (found.isEmpty()) { unread++; return@mapNotNull null }
            val desc = amountToken.replace(text, " ").replace(Regex("\\s+"), " ").trim().trim('-', '|')
            // A row of summary values under a header (dates and amounts only) is not a transaction. On an account
            // statement a row with an amount and a balance is one even without words (a cheque by its number).
            val bare = desc.none(Char::isLetter)
            if (bare && (isCard || found.size < 2)) { unread++; return@mapNotNull null }
            Raw(b.day, (if (bare) "Cheque / ref ${desc.ifEmpty { "-" }}" else desc) + (if (b.holder in addOn) "$ADDON_MARK${b.holder}" else ""), found.map { m -> toPaise(m.groupValues[2]) * (if (m.groupValues[1] == "-") -1 else 1) },
                found.map { m -> (m.groupValues[3].ifEmpty { if (m.groupValues[1] == "-") "-" else "" }).uppercase() })
        }

        val periodMatch = period.find(head) ?: lines.take(120).firstNotNullOfOrNull { bareRange.matchEntire(it) }
        var from = periodMatch?.let { parseDate(it.groupValues[1]) }
        var to = periodMatch?.let { parseDate(it.groupValues[2]) }

        var cardTotal: Long? = null
        val result = if (isCard) card(raws.map { Triple(it.day, it.desc, it.amounts.last() to it.marks.last()) }, lines) { cardTotal = it }
            else account(raws.map { Triple(it.day, it.desc, it.amounts to it.marks) }, all, lines, unread)
        if (from == null) from = result.first.minOfOrNull { it.day }
        if (to == null) to = result.first.maxOfOrNull { it.day }
        // Due date: "Payment Due Date : 21 Dec 2026" on one line, or (SBI) the first bare date after the period's end.
        val dueDate = if (!isCard) null else dueLabel.find(all)?.let { parseDate(it.groupValues[1]) }
            ?: to?.let { end -> lines.mapNotNull { l -> dateNext.matchEntire(l)?.let { parseDate(it.groupValues[1]) } }.firstOrNull { it.isAfter(end) && it <= end.plusDays(30) } }
        return Parsed(bank, last4, type, from, to, result.first, result.second, unread + result.third, cardTotal, dueDate)
    }

    private val dueLabel = Regex("payment due date\\s*:?\\s*${dateToken.pattern}", I)

    /** Account rows: direction from the running balance. Returns rows, check, rows that couldn't be placed. */
    private fun account(raws: List<Triple<LocalDate, String, Pair<List<Long>, List<String>>>>, all: String, lines: List<String>, unreadLines: Int): Triple<List<CsvRow>, Check, Int> {
        val usable = raws.filter { it.third.first.size >= 2 }
        val skipped = raws.size - usable.size
        if (usable.isEmpty()) return Triple(emptyList(), Check.Unchecked("No rows with a balance column were found."), skipped)
        // "Opening Balance 50,000.00" on one line, or (HDFC) a summary table: labels in a row, amounts under them.
        val summary = columns(lines, openLabel, closeLabel)
        val opening = openingBal.find(all)?.let { signed(it.groupValues[1], it.groupValues[2]) } ?: summary.first
        val closing = closingBal.findAll(all).lastOrNull()?.let { signed(it.groupValues[1], it.groupValues[2]) } ?: summary.second

        fun chain(rows: List<Triple<LocalDate, String, Pair<List<Long>, List<String>>>>): Pair<List<CsvRow>, Int> {
            var prev = opening
            var misses = 0
            val out = rows.map { (day, desc, am) ->
                val (amounts, marks) = am
                val bal = amounts.last() * if (marks.last() == "DR") -1 else 1
                // The transaction amount: the last non-zero amount before the balance (a blank debit or credit
                // column is sometimes printed as 0.00).
                val amt = amounts.dropLast(1).lastOrNull { it != 0L }?.let(::abs) ?: amounts.dropLast(1).last().let(::abs)
                val debit = when {
                    prev != null && abs(prev!! - amt - bal) <= 1 -> true
                    prev != null && abs(prev!! + amt - bal) <= 1 -> false
                    else -> { if (prev != null) misses++; !creditWords.containsMatchIn(desc) && "CR" !in marks.dropLast(1) }
                }
                prev = bal
                CsvRow(day, amt, debit, desc)
            }
            return out to misses
        }
        // Most statements run oldest first; some list newest first.
        val (fwd, fwdMiss) = chain(usable)
        val (rev, revMiss) = chain(usable.reversed())
        val (rows, misses) = if (revMiss < fwdMiss) rev.reversed() to revMiss else fwd to fwdMiss
        val lastBal = (if (revMiss < fwdMiss) usable.first() else usable.last()).third.let { (a, m) -> a.last() * if (m.last() == "DR") -1 else 1 }
        val check = when {
            misses > 0 -> Check.Off(0, "$misses row(s) don't follow from the balance before them.")
            // SBI prints no opening balance. When the first row says its own direction ("WDL TFR", "UPI/DR/") the
            // opening follows from it, and the last balance printed again in the account summary shows the end.
            opening == null && misses == 0 && explicitDirection.containsMatchIn((if (revMiss < fwdMiss) rows.last() else rows.first()).description) &&
                amountToken.findAll(all).count { toPaise(it.groupValues[2]) == abs(lastBal) } >= 2 ->
                Check.Balanced("Every row follows from the balance before it, and the last balance matches the account summary.")
            opening == null -> Check.Unchecked("No opening balance found, so the first row couldn't be checked; every later row follows from its balance.")
            // Without a closing balance a dropped last row can't be seen, so skipped lines leave it unproven.
            closing == null && (skipped > 0 || unreadLines > 0) ->
                Check.Unchecked("Some dated lines couldn't be read and there is no closing balance to show nothing is missing.")
            closing != null && abs(closing - lastBal) > 1 -> Check.Off(closing - lastBal, "The closing balance doesn't match the last row.")
            else -> Check.Balanced("Every row follows from the balance before it" + (if (closing != null) ", and the closing balance matches." else "."))
        }
        return Triple(rows, check, skipped)
    }

    /** Card rows: credits are marked; previous balance + debits - credits must equal the total due. */
    private fun card(raws: List<Triple<LocalDate, String, Pair<Long, String>>>, lines: List<String>, onTotal: (Long?) -> Unit): Triple<List<CsvRow>, Check, Int> {
        val rows = raws.map { (day, desc, am) ->
            val (amt, mark) = am
            val credit = mark == "C" || mark == "CR" || mark == "-" || amt < 0 || (mark != "D" && mark != "DR" && creditWords.containsMatchIn(desc))
            CsvRow(day, abs(amt), !credit, desc)
        }
        val debits = rows.filter { it.debit }.sumOf { it.amountPaise }
        val credits = rows.filter { !it.debit }.sumOf { it.amountPaise }
        val printed = cardTotals(lines)
        val (prev, total) = if (printed.first != null && printed.second != null) printed else run {
            // SBI Card prints its summary labels in one block and the values far below, as bare lines of amounts
            // ("28,225.47 40,838.00" = previous balance, total outstanding). A pair that the rows carry from one to
            // the other is that pair.
            lines.asSequence().filter { amountToken.replace(it, "").none(Char::isLetterOrDigit) }
                .map { l -> amountToken.findAll(l).map { signed(it.groupValues[2], it.groupValues[3]) }.toList() }
                .filter { it.size == 2 }
                .firstOrNull { (p, t) -> abs(p + debits - credits - t) <= 100 }
                ?.let { it[0] as Long? to it[1] as Long? } ?: printed
        }
        val check = if (prev == null || total == null) Check.Unchecked("The previous balance or total due wasn't found, so the rows couldn't be checked against them.")
        else {
            val diff = prev + debits - credits - total
            if (abs(diff) <= 100) Check.Balanced("Previous balance + spends - payments = total due.")
            else Check.Off(diff, "Previous balance + spends - payments is off from the total due.")
        }
        onTotal(total)
        return Triple(rows, check, 0)
    }

    /** (previous balance, total due): "Label ... amount" on one line, or a row of labels with the amounts under them. */
    private fun cardTotals(lines: List<String>): Pair<Long?, Long?> {
        val all = lines.joinToString("\n")
        val prev = openingBal.find(all)?.let { signed(it.groupValues[1], it.groupValues[2]) }
        val total = totalDue.find(all)?.let { signed(it.groupValues[1], it.groupValues[2]) }
        if (prev != null && total != null) return prev to total
        val cols = columns(lines, prevLabel, totalLabel)
        return (prev ?: cols.first ?: under(lines, prevLabel)) to (total ?: cols.second ?: under(lines, totalLabel))
    }

    /**
     * A label on a line of its own with its amount on a later one (HDFC card: "TOTAL AMOUNT DUE" then "649.00", or the
     * "PREVIOUS STATEMENT DUES / PAYMENTS / PURCHASES / FINANCE CHARGES" headers then one line of four amounts): the
     * first line within the next 8 that holds only amounts gives its first amount.
     */
    private fun under(lines: List<String>, label: Regex): Long? {
        for ((i, l) in lines.withIndex()) {
            if (!label.containsMatchIn(l) || amountToken.containsMatchIn(l)) continue
            for (v in lines.subList(i + 1, minOf(lines.size, i + 9))) {
                val found = amountToken.findAll(v).toList()
                if (found.isEmpty()) continue
                if (amountToken.replace(v, "").any(Char::isLetterOrDigit)) break
                return found.first().let { signed(it.groupValues[2], it.groupValues[3]) }
            }
        }
        return null
    }

    /**
     * A summary table: a line holding both labels, and within the next 3 lines a row of amounts under them. The
     * label that comes first takes the first amount, the other the last.
     */
    private fun columns(lines: List<String>, first: Regex, last: Regex): Pair<Long?, Long?> {
        for ((i, l) in lines.withIndex()) {
            val f = first.find(l) ?: continue
            val g = last.find(l) ?: continue
            val values = lines.subList(i + 1, minOf(lines.size, i + 4)).map { v -> amountToken.findAll(v).toList() }.firstOrNull { it.size >= 2 } ?: continue
            val a = values.first().let { signed(it.groupValues[2], it.groupValues[3]) }
            val b = values.last().let { signed(it.groupValues[2], it.groupValues[3]) }
            return if (f.range.first < g.range.first) a to b else b to a
        }
        return null to null
    }

    private fun signed(raw: String, mark: String): Long {
        val v = toPaise(raw.removePrefix("-"))
        return if (raw.startsWith("-") || mark.equals("Cr", true)) -v else v
    }

    private fun toPaise(raw: String): Long {
        val clean = raw.replace(",", "")
        val parts = clean.split('.')
        return (parts[0].toLongOrNull() ?: 0L) * 100 + (parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLongOrNull() ?: 0L)
    }

    private fun f(p: String): DateTimeFormatter = DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(p).toFormatter(Locale.ENGLISH)
    private val wordDates = listOf(f("d MMM yyyy"), f("d MMM yy"), f("d MMMM yyyy"), f("d MMMM yy"))

    /** "21/11/26", "21-11-2026", "21 Nov 2026", "21-Nov-26", "21 Nov, 2026", "21Nov26", "2026-11-21". */
    fun parseDate(raw: String): LocalDate? {
        val s = raw.trim()
        Dates.parse(s)?.let { return it }
        val spaced = s.replace(Regex("[,\\-]"), " ").replace(Regex("(\\d)([A-Za-z])"), "$1 $2").replace(Regex("([A-Za-z])(\\d)"), "$1 $2")
            .replace(Regex("\\s+"), " ").trim().replace(Regex("(?i)\\bsept\\b"), "Sep")
        for (fmt in wordDates) runCatching { return LocalDate.parse(spaced, fmt) }
        return null
    }
}
