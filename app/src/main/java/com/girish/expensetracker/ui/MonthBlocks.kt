package com.girish.expensetracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.core.Ledger
import com.girish.expensetracker.core.MonthReport
import com.girish.expensetracker.core.StatementText
import com.girish.expensetracker.data.Row as TxRow
import com.girish.expensetracker.data.Snapshot
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Month pages opened from a block. */
internal object MonthPage {
    const val BLOCKS = -1
    const val SPEND = 0
    const val TRENDS = 1
    const val REGULAR = 2
    const val FAMILY = 3
    const val WEALTH = 4
}

private val dayMon = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** How a family purpose reads. */
internal fun purposeLabel(c: String): String = when (c) {
    Ledger.FAMILY -> "Not sorted yet"
    "Family · Home" -> "Home support"
    Ledger.SAVED_FOR_ME -> "Saved for me (FD, chit)"
    "Add-on card" -> "Their spend (add-on cards)"
    else -> c.removePrefix("Family · ")
}

/** Who a family payment went to: an add-on card's holder, else the payee. */
internal fun familyPerson(r: TxRow): String =
    r.txn.parsed.narration?.substringAfter(StatementText.ADDON_MARK, "")?.takeIf { it.isNotBlank() }?.trim()
        ?: r.rawBody?.substringAfter(StatementText.ADDON_MARK, "")?.takeIf { it.isNotBlank() }?.trim()
        ?: r.txn.parsed.counterparty?.takeIf { it.isNotBlank() } ?: "Someone"

/** One tappable block: a small label, one big number, one line under it. */
@Composable
private fun Block(label: String, value: String, line: String?, modifier: Modifier = Modifier, big: Boolean = false, onClick: () -> Unit, extra: (@Composable () -> Unit)? = null) {
    val t = LocalTones.current
    Panel(modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelLarge, color = t.ink2, modifier = Modifier.weight(1f))
            Text("›", style = MaterialTheme.typography.titleLarge, color = t.ink2)
        }
        Text(
            value,
            style = (if (big) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium).copy(fontWeight = FontWeight(700), fontFeatureSettings = "tnum"),
            color = t.ink, modifier = Modifier.padding(top = 4.dp),
        )
        if (line != null) Text(line, style = MaterialTheme.typography.bodyLarge, color = t.ink2, modifier = Modifier.padding(top = 4.dp))
        extra?.invoke()
    }
}

/** A bar of coloured parts with small gaps and round ends (a picture of a split, read at a glance). */
@Composable
internal fun SegmentBar(parts: List<Pair<Long, androidx.compose.ui.graphics.Color>>, height: androidx.compose.ui.unit.Dp = 12.dp, modifier: Modifier = Modifier) {
    val t = LocalTones.current
    val shown = parts.filter { it.first > 0 }
    val whole = shown.sumOf { it.first }.coerceAtLeast(1)
    androidx.compose.foundation.Canvas(modifier.fillMaxWidth().height(height)) {
        val gap = 3.dp.toPx()
        val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(t.hairline, cornerRadius = r)
        val usable = size.width - gap * (shown.size - 1).coerceAtLeast(0)
        var x = 0f
        shown.forEach { (v, c) ->
            val w = (usable * v / whole).coerceAtLeast(size.height)
            drawRoundRect(c, topLeft = androidx.compose.ui.geometry.Offset(x, 0f), size = androidx.compose.ui.geometry.Size(minOf(w, size.width - x), size.height), cornerRadius = r)
            x += w + gap
        }
    }
}

@Composable
private fun MiniBar(parts: List<Pair<Long, androidx.compose.ui.graphics.Color>>) = SegmentBar(parts, 10.dp, Modifier.padding(top = 12.dp))

/** Where the month's money went, as one coloured bar: your spend, family, invested, and what's left. */
@Composable
private fun MoneyBar(r: MonthReport, familyTotal: Long) {
    val t = LocalTones.current
    val parts = listOf(
        Triple("Your spend", r.own.coerceAtLeast(0), t.accent),
        Triple("Family", familyTotal.coerceAtLeast(0), t.warn),
        Triple("Invested", r.invested.coerceAtLeast(0), t.good),
        Triple("Left", (r.moneyIn - r.own - r.family - r.invested).coerceAtLeast(0), t.hairline),
    ).filter { it.second > 0 }
    val whole = parts.sumOf { it.second }.coerceAtLeast(1)
    Panel {
        PanelHeader("Where the money went")
        SegmentBar(parts.map { it.second to it.third }, 18.dp)
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            parts.forEach { (k, v, c) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(c, androidx.compose.foundation.shape.CircleShape))
                    Text(k, style = MaterialTheme.typography.bodyLarge, color = t.ink, modifier = Modifier.padding(start = 10.dp).weight(1f))
                    Text("${v * 100 / whole}%", style = MaterialTheme.typography.bodyMedium, color = t.ink2, modifier = Modifier.padding(end = 12.dp))
                    Text(rupees(v), style = AmountStyle, color = t.ink)
                }
            }
        }
    }
}

/** The month at a glance: a few blocks, each opening the page with everything behind it. */
internal fun LazyListScope.monthBlocks(snap: Snapshot, r: MonthReport, sixMonths: List<Pair<LocalDate, Long>>, onOpen: (Int) -> Unit, onCards: () -> Unit) {
    item {
        val top = r.byCategory.filter { (c, v) -> v > 0 && !Ledger.notMine(c) }.toList().sortedByDescending { it.second }.take(3)
        Block(
            "Your spend", rupees(r.own),
            listOfNotNull(
                if (r.ownBefore > 0) (if (r.own > r.ownBefore) "▲ " else "▼ ") + "vs ${rupees(r.ownBefore)} " + (if (r.range.endInclusive.dayOfMonth < r.range.endInclusive.lengthOfMonth()) "same days last month" else "last month") else null,
                "${rupees(r.perDay)} a day",
            ).joinToString(" · "),
            big = true, onClick = { onOpen(MonthPage.SPEND) },
        ) {
            val own = r.byCategory.filter { (c, v) -> v > 0 && !Ledger.notMine(c) }.toList().sortedByDescending { it.second }
            if (own.isNotEmpty()) DonutChart(topWithOther(own), r.own, null) { onOpen(MonthPage.SPEND) }
            if (top.isNotEmpty()) Text(top.joinToString(" · ") { "${it.first} ${rupees(it.second)}" }, style = MaterialTheme.typography.bodyLarge,
                color = LocalTones.current.ink, modifier = Modifier.padding(top = 8.dp))
            r.largestPurchase?.let { lp ->
                Text("Largest: ${rupees(Ledger.ownAmount(lp))}" + (lp.parsed.counterparty?.let { " at ${it.take(22)}" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium, color = LocalTones.current.ink2, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
    item { MoneyBar(r, r.family) }
    item {
        val familyRows = snap.rows.filter { it.txn.day in r.range && Ledger.isFamily(it.txn) }
        val familyTotal = familyRows.sumOf { it.txn.ownPaise }
        val byPurpose = familyRows.groupBy { it.txn.category }.mapValues { (_, l) -> l.sumOf { it.txn.ownPaise } }.toList().sortedByDescending { it.second }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Block("Family", if (familyTotal > 0) rupees(familyTotal) else "–",
                byPurpose.take(2).joinToString("\n") { "${purposeLabel(it.first)} ${rupees(it.second)}" }.ifEmpty { "Nothing sent this month" },
                Modifier.weight(1f).fillMaxHeight(), onClick = { onOpen(MonthPage.FAMILY) }) {
                val t = LocalTones.current
                val shades = listOf(t.warn, t.accent, t.good, t.ink3, t.edge)
                if (byPurpose.isNotEmpty()) MiniBar(byPurpose.mapIndexed { i, (_, v) -> v to shades[i % shades.size] })
            }
            Block(if (r.moneyIn > 0) "Saved" else "Invested", rupees(if (r.moneyIn > 0) r.saved else r.invested),
                if (r.moneyIn > 0) "Invested ${rupees(r.invested)}\nMoney in ${rupees(r.moneyIn)}" else "No money in yet",
                Modifier.weight(1f).fillMaxHeight(), onClick = { onOpen(MonthPage.WEALTH) }) {
                val t = LocalTones.current
                // Saved as a share of money in: the filled part is kept, the rest went out.
                if (r.moneyIn > 0) MiniBar(listOf(r.invested.coerceAtLeast(0) to t.good, (r.saved - r.invested).coerceAtLeast(0) to t.accent,
                    (r.moneyIn - r.saved.coerceAtLeast(0)).coerceAtLeast(0) to t.hairline))
            }
        }
    }
    item {
        val due = snap.cards.mapNotNull { h -> h.billLeftPaise?.takeIf { it > 0 }?.let { h to it } }
        val next = due.mapNotNull { it.first.statement?.dueDate }.filter { !it.isBefore(snap.today) }.minOrNull()
        val monthly = snap.subscriptions.sumOf { it.monthlyPaise }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Block("Cards", if (due.isEmpty()) "Clear" else rupees(due.sumOf { it.second }),
                if (due.isEmpty()) "No bills due" else count(due.size, "bill") + (next?.let { " · next ${it.format(dayMon)}" } ?: ""),
                Modifier.weight(1f).fillMaxHeight(), onClick = onCards) {
                val t = LocalTones.current
                val paid = snap.cards.sumOf { it.paidSinceStatementPaise }
                if (due.isNotEmpty()) MiniBar(listOf(paid to t.good, due.sumOf { it.second } to t.warn))
            }
            Block("Regular", if (monthly > 0) rupees(monthly) else "–",
                if (snap.subscriptions.isEmpty()) "Nothing repeating yet" else count(snap.subscriptions.size, "subscription") + " a month",
                Modifier.weight(1f).fillMaxHeight(), onClick = { onOpen(MonthPage.REGULAR) })
        }
    }
    if (sixMonths.size >= 2) item {
        val max = sixMonths.maxOf { it.second }.coerceAtLeast(1)
        Block("Trends", "Your spend", "Last 6 months, this month in bright", onClick = { onOpen(MonthPage.TRENDS) }) {
            val t = LocalTones.current
            Row(Modifier.fillMaxWidth().height(130.dp).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                sixMonths.forEach { (m, v) ->
                    val now = m == sixMonths.last().first
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(compact(v), style = MaterialTheme.typography.labelMedium, color = if (now) t.ink else t.ink2, maxLines = 1)
                        Box(Modifier.padding(top = 4.dp).fillMaxWidth(0.7f).height((70 * v / max).toInt().coerceAtLeast(3).dp)
                            .background(if (now) t.accent else t.accent.copy(alpha = 0.45f), RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)))
                        Text(m.format(DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)), style = MaterialTheme.typography.labelLarge, color = if (now) t.ink else t.ink2,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
}

/** "‹ Month" back line and the page's title. */
@Composable
internal fun PageBack(title: String, sub: String, onBack: () -> Unit) {
    val t = LocalTones.current
    Column {
        Text("‹  Month", style = MaterialTheme.typography.titleMedium, color = t.accent, modifier = Modifier.clickable(onClick = onBack).padding(vertical = 10.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight(700)), color = t.ink)
        Text(sub, style = MaterialTheme.typography.bodyLarge, color = t.ink2)
    }
}

@Composable
private fun Lines(title: String, items: List<Pair<String, Long>>) {
    val t = LocalTones.current
    Panel {
        PanelHeader(title)
        items.forEachIndexed { i, (k, v) ->
            if (i > 0) Hairline()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(k, style = MaterialTheme.typography.bodyLarge, color = t.ink, modifier = Modifier.weight(1f))
                Text(rupees(v), style = AmountStyle, color = t.ink)
            }
        }
    }
}

/** Family: what went home, by purpose and by person, and each payment (tap one to say what it was for). */
internal fun LazyListScope.familyPage(snap: Snapshot, range: ClosedRange<LocalDate>, isNew: (TxRow) -> Boolean, onRow: (TxRow) -> Unit) {
    val rows = snap.rows.filter { it.txn.day in range && Ledger.isFamily(it.txn) }.sortedByDescending { it.txn.receivedAt }
    if (rows.isEmpty()) {
        item { Panel { Text("Nothing filed under Family this month. Tap a payment anywhere and pick a Family purpose (Home, Saved for me, Gift, Medical).", style = MaterialTheme.typography.bodyLarge, color = LocalTones.current.ink2) } }
        return
    }
    item { Lines("By purpose", rows.groupBy { purposeLabel(it.txn.category) }.mapValues { (_, l) -> l.sumOf { it.txn.ownPaise } }.toList().sortedByDescending { it.second }) }
    item { Lines("By person", rows.groupBy { familyPerson(it) }.mapValues { (_, l) -> l.sumOf { it.txn.ownPaise } }.toList().sortedByDescending { it.second }) }
    item {
        Text("Tap a payment to say what it was for. “Saved for me” (an FD or chit your family keeps for you) counts as your savings, not as money gone.",
            style = MaterialTheme.typography.bodyMedium, color = LocalTones.current.ink2)
    }
    item { Panel { PanelHeader("Payments"); rows.forEach { TxnRow(it, isNew(it), onRow, showDate = true) } } }
}

/** Saved and invested: the month's savings, where the investments went, and money sent abroad. */
internal fun LazyListScope.wealthPage(snap: Snapshot, r: MonthReport, isNew: (TxRow) -> Boolean, onRow: (TxRow) -> Unit) {
    val inMonth = snap.rows.filter { it.txn.day in r.range }
    item {
        val t = LocalTones.current
        Panel {
            PanelHeader("This month")
            listOfNotNull(
                if (r.moneyIn > 0) "Money in" to r.moneyIn else null,
                "Your spend" to -r.own,
                "Given to family" to -r.family,
                if (r.moneyIn > 0) "Saved" to r.saved else null,
                "Of which invested" to r.invested,
            ).forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(k, style = MaterialTheme.typography.bodyLarge, color = t.ink, modifier = Modifier.weight(1f))
                    Text(rupees(v), style = AmountStyle, color = if (v < 0) t.ink2 else t.ink)
                }
            }
        }
    }
    val invested = inMonth.filter { Ledger.investedAmount(it.txn) > 0 }
    if (invested.isNotEmpty()) item {
        Lines("Invested in", invested.groupBy { if (it.txn.category == Ledger.SAVED_FOR_ME) "Saved with family" else it.txn.parsed.counterparty ?: "Investment" }
            .mapValues { (_, l) -> l.sumOf { Ledger.investedAmount(it.txn) } }.toList().sortedByDescending { it.second })
    }
    val abroad = inMonth.filter { com.girish.expensetracker.core.Remittance.isRemittanceTxn(it.txn) }
    if (abroad.isNotEmpty()) item {
        Panel {
            PanelHeader("Sent abroad", rupees(abroad.sumOf { it.txn.amountPaise }))
            Text("Tap one to say what it was: foreign stocks (an investment), family abroad, or spent abroad. The bank's GST on it shows under Bank charges.",
                style = MaterialTheme.typography.bodyMedium, color = LocalTones.current.ink2, modifier = Modifier.padding(bottom = 6.dp))
            abroad.forEach { TxnRow(it, isNew(it), onRow, showDate = true) }
        }
    }
    item { InvestmentsPanel(snap.holdings) }
}
