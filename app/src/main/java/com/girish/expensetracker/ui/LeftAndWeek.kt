package com.girish.expensetracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.core.Heat
import com.girish.expensetracker.core.Left
import com.girish.expensetracker.core.Outlook
import com.girish.expensetracker.core.SpendView
import com.girish.expensetracker.core.Upcoming
import com.girish.expensetracker.core.WeekRecap
import com.girish.expensetracker.core.WeekRecaps
import com.girish.expensetracker.data.Row
import com.girish.expensetracker.data.Snapshot
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val dayAndMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val fullDay = DateTimeFormatter.ofPattern("EEEE, d MMM", Locale.ENGLISH)

/** "₹6,500 left · about ₹1,300 a day", or how far past: the same words on the notification and in the app. */
internal fun leftLine(l: Left, money: (Long) -> String): String =
    if (l.paise < 0) "${money(-l.paise)} over your ${if (l.isBudget) "budget" else "usual month"}"
    else "${money(l.paise)} left" + if (l.daysLeft > 1) " · about ${money(l.perDay)} a day" else " for today"

@Composable
private fun Page(onBack: () -> Unit, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Row(Modifier.padding(top = 16.dp)) { RoundIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack, size = 48.dp) } }
        content()
    }
}

/** A name, a quiet second line, and an amount. */
@Composable
private fun Line(name: String, sub: String?, amount: String, quiet: Boolean = false) {
    val t = LocalTones.current
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, color = if (quiet) t.ink2 else t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodyMedium, color = t.ink2)
        }
        Text(amount, style = AmountStyle, color = if (quiet) t.ink2 else t.ink)
    }
}

// ---------------------------------------------------------------- left this month + coming up

@Composable
internal fun LeftScreen(snap: Snapshot, onBack: () -> Unit) {
    val t = LocalTones.current
    val salary = snap.nextSalary
    val before = snap.upcoming.filter { it.day < snap.keepUntil }
    val after = snap.upcoming.filter { it.day >= snap.keepUntil }
    val unseen = remember(snap) { Outlook.unseenBills(snap.cards, snap.today) }
    Page(onBack) {
        val l = snap.left
        if (l != null) item {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp)) {
                Text(if (l.paise < 0) "Over your ${if (l.isBudget) "budget" else "usual month"}" else "Left this month", style = MaterialTheme.typography.titleLarge, color = t.ink)
                Text(rupees(kotlin.math.abs(l.paise)), style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"), color = if (l.paise < 0) t.overInk else t.ink, maxLines = 1, autoSize = fitting(MaterialTheme.typography.displayMedium))
                if (l.paise >= 0) Text(if (l.daysLeft > 1) "About ${rupees(l.perDay)} a day for ${l.daysLeft} days" else "Today is the last day", style = MaterialTheme.typography.bodyLarge, color = t.ink)
            }
        }
        if (l != null) item {
            Panel(padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
                Line(if (l.isBudget) "Your budget" else "Your usual month", if (l.isBudget) null else "The middle of your last months", rupees(l.targetPaise))
                Hairline()
                Line("Spent so far", "${rupees(l.spentPaise / snap.today.dayOfMonth)} a day on average", "− ${rupees(l.spentPaise)}")
                if (l.toComePaise > 0) { Hairline(); Line("Bills still to come", "This month", "− ${rupees(l.toComePaise)}") }
            }
        }
        item {
            Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 10.dp)) {
                PanelHeader(if (salary != null) "Before salary, ${salary.format(dayAndMonth)}" else "Before the month ends")
                if (before.isEmpty()) Text("Nothing expected.", style = MaterialTheme.typography.bodyLarge, color = t.ink2, modifier = Modifier.padding(bottom = 10.dp))
                else {
                    UpcomingLines(before, snap.today)
                    Hairline()
                    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (unseen.isEmpty()) "Keep in the bank" else "Keep at least", style = MaterialTheme.typography.titleMedium, color = t.ink, modifier = Modifier.weight(1f))
                        Text(rupees(Outlook.keep(before)), style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), color = t.accent)
                    }
                }
            }
        }
        if (unseen.isNotEmpty()) item {
            Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 10.dp)) {
                PanelHeader("Bills not seen")
                Text("Used, but no bill came by SMS. Keep money for them too.", style = MaterialTheme.typography.bodyLarge, color = t.ink2, modifier = Modifier.padding(bottom = 6.dp))
                unseen.forEachIndexed { k, c ->
                    if (k > 0) Hairline()
                    val last = c.statement?.statementDate
                    Line(c.title ?: sourceLabel(c.card), if (last == null) "No statement yet" else if (Outlook.oldBill(c, snap.today)) "Last statement ${last.format(dayAndMonth)}" else "Statement of ${last.format(dayAndMonth)} had no amount", "~${rupees(c.outstandingPaise)}")
                }
            }
        }
        if (after.isNotEmpty()) item {
            Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 10.dp)) {
                PanelHeader("After that")
                UpcomingLines(after, snap.today)
            }
        }
        item {
            Text("A card bill shows up once its statement arrives.",
                style = MaterialTheme.typography.bodyMedium, color = t.ink2, modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

@Composable
private fun UpcomingLines(items: List<Upcoming>, today: LocalDate) = items.forEachIndexed { k, u ->
    if (k > 0) Hairline()
    val day = when (u.day) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> u.day.format(dayAndMonth)
    }
    val when_ = if (u.day < today) (if (u.type == Upcoming.Type.CARD_BILL) "Was due $day" else "Usually by $day, not seen yet") else day
    Line(
        u.name,
        when_ + if (u.onCard) " · on a card, paid with its bill" else if (u.type == Upcoming.Type.INVESTMENT) " · investment" else "",
        (if (u.estimated) "~" else "") + rupees(u.paise), quiet = u.onCard,
    )
}

// ---------------------------------------------------------------- weekly recap

@Composable
internal fun WeekScreen(snap: Snapshot, isNew: (Row) -> Boolean, onBack: () -> Unit, onRow: (Row) -> Unit) {
    val t = LocalTones.current
    val thisWeek = WeekRecaps.monday(snap.today)
    val first = remember(snap) { WeekRecaps.monday(snap.txns.minOfOrNull { it.day } ?: snap.today) }
    var start by remember { mutableStateOf(thisWeek) }
    var picked by remember(start) { mutableStateOf<Int?>(null) }
    val w = remember(snap, start) { WeekRecaps.of(snap.txns, start, snap.today, snap.fixedCosts) }
    val rows = remember(snap, w, picked) {
        snap.rows.filter { r -> picked?.let { r.txn.day == w.start.plusDays(it.toLong()) } ?: (r.txn.day in w.start..w.end) }
            .filter { if (picked == null) WeekRecaps.everyday(it.txn, snap.fixedCosts) > 0 else SpendView.mine(it.txn) != 0L || SpendView.family(it.txn) != 0L }
            .let { l -> if (picked == null) l.sortedByDescending { WeekRecaps.everyday(it.txn, snap.fixedCosts) }.take(3) else l.sortedByDescending { it.txn.receivedAt } }
    }
    Page(onBack) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(when (start) { thisWeek -> "This week"; thisWeek.minusWeeks(1) -> "Last week"; else -> "Week" }, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight(700)), color = t.ink)
                    Text("${w.start.format(dayAndMonth)} – ${w.end.format(dayAndMonth)}", style = MaterialTheme.typography.bodyLarge, color = t.ink2)
                }
                if (start > first) RoundIcon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Week before", { start = start.minusWeeks(1) }, size = 48.dp)
                Box(Modifier.width(10.dp))
                if (start < thisWeek) RoundIcon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next week", { start = start.plusWeeks(1) }, size = 48.dp)
                // Kept in place, faded: the other arrow must not jump under the finger.
                else Box(Modifier.alpha(0.35f).clearAndSetSemantics { }) { RoundIcon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "", {}, size = 48.dp) }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(rupees(w.total), style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"), color = t.ink, maxLines = 1, autoSize = fitting(MaterialTheme.typography.displayMedium))
                Text("Everyday spending on yourself", style = MaterialTheme.typography.bodyLarge, color = t.ink2)
                comparison(w)?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = t.ink, modifier = Modifier.padding(top = 6.dp)) }
            }
        }
        item {
            Panel {
                WeekBars(w, snap.today, picked) { picked = if (picked == it) null else it }
            }
        }
        item {
            Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 6.dp)) {
                val day = picked?.let { w.start.plusDays(it.toLong()) }
                PanelHeader(day?.format(fullDay) ?: "Biggest payments")
                if (rows.isEmpty()) Text(if (day == null) "Nothing spent this week." else "Nothing spent on this day.", style = MaterialTheme.typography.bodyLarge, color = t.ink2, modifier = Modifier.padding(bottom = 14.dp))
                rows.forEachIndexed { k, r -> 
                    if (k > 0) Hairline()
                    if (day == null) Text(r.txn.day.format(fullDay), style = MaterialTheme.typography.bodyMedium, color = t.ink2, modifier = Modifier.padding(top = 10.dp))
                    TxnRow(r, isNew(r), onRow)
                }
            }
        }
        if (w.byCategory.isNotEmpty()) item {
            Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 10.dp)) {
                PanelHeader("What it went on")
                // At most four lines, and they add up to everything spent.
                val shown = if (w.byCategory.size > 4) w.byCategory.take(3) + ("Others" to w.byCategory.drop(3).sumOf { it.second }) else w.byCategory
                shown.forEachIndexed { k, (c, v) -> if (k > 0) Hairline(); Line(c, null, rupees(v)) }
            }
        }
        val apart = listOf("Rent, bills and subscriptions" to w.bills, "Family" to w.family, "Invested" to w.invested).filter { it.second > 0 }
        if (apart.isNotEmpty()) item {
            Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 10.dp)) {
                PanelHeader("Not in the total above")
                apart.forEachIndexed { k, (n, v) -> if (k > 0) Hairline(); Line(n, null, rupees(v)) }
            }
        }
    }
}

/** Plain words, no arrows: how the week compares with the one before and with the usual. */
private fun comparison(w: WeekRecap): String? {
    val b = w.before
    val vs = if (w.running) "the same days last week" else "the week before"
    val parts = listOfNotNull(
        if (b == null) null else if (w.total == b) "Same as $vs" else "${rupees(kotlin.math.abs(w.total - b))} ${if (w.total < b) "less" else "more"} than $vs",
        w.usual?.let { "A usual week is ${rupees(it)}" },
    )
    return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
}

/** Seven bars with their amounts; tapping one shows that day's payments below. */
@Composable
private fun WeekBars(w: WeekRecap, today: LocalDate, picked: Int?, onPick: (Int) -> Unit) {
    val t = LocalTones.current
    val max = w.perDay.max().coerceAtLeast(1)
    val tight = tightWidth()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        w.perDay.forEachIndexed { i, v ->
            val day = w.start.plusDays(i.toLong())
            val future = day > today
            val bright = picked == null || picked == i
            val name = day.dayOfWeek.getDisplayName(if (tight) TextStyle.NARROW else TextStyle.SHORT, Locale.ENGLISH)
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(enabled = !future, role = Role.Button) { onPick(i) }
                    .clearAndSetSemantics {
                        contentDescription = "${day.format(fullDay)}, ${if (future) "not yet" else rupees(v)}"
                        if (!future) { role = Role.Button; selected = picked == i; onClick("Show payments") { onPick(i); true } }
                    }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(if (v > 0) compact(v) else "", style = MaterialTheme.typography.bodyMedium, color = if (bright) t.ink else t.ink2, maxLines = 1, autoSize = fitting(MaterialTheme.typography.bodyMedium))
                Box(Modifier.padding(top = 4.dp).fillMaxWidth(0.62f).height(if (v > 0) (96 * v / max).toInt().coerceAtLeast(6).dp else 3.dp)
                    .background(if (v <= 0) t.hairline else t.mood(Heat.day(v, w.usual?.div(7))).copy(alpha = if (bright) 1f else 0.4f), RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)))
                Text(name, style = MaterialTheme.typography.bodyMedium, color = if (day == today || picked == i) t.ink else t.ink2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp).heightIn(min = 22.dp))
            }
        }
    }
}
