package com.girish.expensetracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.core.Brands
import com.girish.expensetracker.core.Kind
import com.girish.expensetracker.core.SpendView
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import com.girish.expensetracker.data.Row as TxRow
import com.girish.expensetracker.data.Snapshot

/** One part of a year: everything set narrows it further. Each opens as a page of its own; back goes up one step. */
internal data class Look(
    val year: Int,
    val month: Int? = null,
    val family: Boolean = false,
    val category: String? = null,
    val tag: String? = null,
    /** Family: the block (Home) and the line inside it (Jewellery). */
    val group: String? = null,
    val line: String? = null,
    val shop: String? = null,
    /** "Others": everything except these. */
    val except: List<String>? = null,
    val moneyIn: Boolean = false,
    val source: String? = null,
    val years: Boolean = false,
)

private fun monthName(m: Int, full: Boolean = false) = Month.of(m).getDisplayName(if (full) TextStyle.FULL else TextStyle.SHORT, Locale.ENGLISH)

private fun shopOf(r: TxRow): String = r.txn.parsed.counterparty?.takeIf { it.isNotBlank() }?.let(Brands::canonical) ?: "No name"

/** Money in by where it came from. Money only moved (investments sold, card refunds, own accounts) is left out. */
private val movedTags = setOf("investments-sold", "credit-card-bill", "my-own-accounts", "money-back-from-friends", "refund")
private fun sourceOf(snap: Snapshot, r: TxRow): String = when (val tag = snap.tagOf(r)) {
    "relocation-money" -> "Bonus"
    "us-stock-money" -> "US stock"
    "interest-dividend" -> "Interest"
    "other-money-in" -> "Other"
    else -> if (r.txn.isSalary) "Salary" else SpendView.tagLabel(tag ?: r.txn.category)
}
/** Tags that say a credit is income even where the bank's text read like a person paying back. */
private val incomeTags = setOf("salary", "bonus", "us-stock-money", "relocation-money")
private fun cameIn(snap: Snapshot, r: TxRow): Boolean {
    val tag = snap.tagOf(r)
    return r.txn.parsed.direction == com.girish.expensetracker.core.Direction.CREDIT &&
        (tag in incomeTags || r.txn.kind == Kind.INCOME && tag !in movedTags)
}

private fun amountIn(l: Look, r: TxRow): Long = when {
    l.moneyIn -> r.txn.amountPaise
    l.family -> SpendView.family(r.txn)
    else -> SpendView.mine(r.txn)
}

/** The payments behind a page; [anyYear] leaves the dates out (to compare with other years). */
private fun rowsOf(snap: Snapshot, l: Look, anyYear: Boolean = false): List<TxRow> = snap.rows.filter { r ->
    val d = r.txn.day
    (anyYear || d.year == l.year && (l.month == null || d.monthValue == l.month)) &&
        (if (l.moneyIn) cameIn(snap, r) else amountIn(l, r) != 0L) &&
        (l.category == null || r.txn.category == l.category) &&
        (l.tag == null || SpendView.tagLabel(snap.tagOf(r)) == l.tag) &&
        (l.group == null || SpendView.place(r.txn, snap.tagOf(r)).group == l.group) &&
        (l.line == null || SpendView.place(r.txn, snap.tagOf(r)).line == l.line) &&
        (l.shop == null || shopOf(r) == l.shop) && (l.source == null || sourceOf(snap, r) == l.source) &&
        (l.except == null || partOf(snap, l, r) !in l.except)
}

private val NO_TAG = SpendView.tagLabel(null)

/** What a page's own list is made of: categories, then tags, then shops; for family blocks, then lines, then shops. */
private fun partOf(snap: Snapshot, l: Look, r: TxRow): String = when {
    l.moneyIn -> sourceOf(snap, r)
    l.family -> if (l.group == null) SpendView.place(r.txn, snap.tagOf(r)).group else if (l.line == null) SpendView.place(r.txn, snap.tagOf(r)).line else shopOf(r)
    l.category == null -> r.txn.category
    l.tag == null -> SpendView.tagLabel(snap.tagOf(r))
    else -> shopOf(r)
}

private fun inside(l: Look, part: String): Look = when {
    l.moneyIn -> l.copy(source = part, except = null)
    l.family -> if (l.group == null) l.copy(group = part) else if (l.line == null) l.copy(line = part) else l.copy(shop = part, except = null)
    l.category == null -> l.copy(category = part, except = null)
    l.tag == null -> l.copy(tag = part, except = null)
    else -> l.copy(shop = part, except = null)
}

/** The last step: only payments are left to show. */
private fun Look.isLeaf() = shop != null || source != null

private fun title(l: Look): String = when {
    l.years -> "Year by year"
    l.except != null -> "Others"
    else -> l.source ?: l.shop ?: l.line ?: l.group ?: l.tag?.takeIf { it != NO_TAG } ?: l.category ?: if (l.moneyIn) "Money in" else if (l.family) "Family" else l.month?.let { monthName(it, true) } ?: "Your year"
}

/** "Your year" and every page under it: a big number, the months as bars, and what it was. Tap anything to open it. */
@Composable
internal fun YearPages(
    snap: Snapshot, start: Look?, isNew: (TxRow) -> Boolean, onRow: (TxRow) -> Unit, onLeave: () -> Unit,
    onShare: (Int) -> Unit,
) {
    var path by remember(start) { mutableStateOf(listOf(start ?: Look(snap.today.year))) }
    val l = path.last()
    val back = { if (path.size > 1) path = path.dropLast(1) else onLeave() }
    BackHandler(onBack = back)
    val open = { to: Look -> path = path + to }
    val list = rememberLazyListState()
    LaunchedEffect(l) { list.scrollToItem(0) }
    val first = remember(snap) { snap.txns.minOfOrNull { it.day }?.year ?: snap.today.year }
    val home = l == Look(l.year)
    fun turn(by: Int) { val y = l.year + by; if (y in first..snap.today.year) path = listOf(Look(y)) }

    val swipe = if (!home) Modifier else Modifier.pointerInput(l.year, first) {
        var dx = 0f
        detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = { if (abs(dx) > 80.dp.toPx()) turn(if (dx > 0) -1 else 1) }) { _, d -> dx += d }
    }
    LazyColumn(Modifier.fillMaxSize().then(swipe), state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Top(l, home, canBack = l.year > first, canNext = l.year < snap.today.year, onBack = back, onTurn = ::turn) }
        when {
            l.years -> yearsPage(snap, first, open)
            home -> yearPage(snap, l, open, onShare)
            else -> partPage(snap, l, isNew, onRow, open)
        }
    }
}

@Composable
private fun Top(l: Look, home: Boolean, canBack: Boolean, canNext: Boolean, onBack: () -> Unit, onTurn: (Int) -> Unit) {
    val t = LocalTones.current
    val big = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight(700))
    Column {
        Text("‹  Back", style = MaterialTheme.typography.titleMedium, color = t.accent, modifier = Modifier.clickable(onClick = onBack).padding(vertical = 12.dp))
        if (home) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Step("‹ ${l.year - 1}", canBack, TextAlign.Start) { onTurn(-1) }
            Text("${l.year}", style = big, color = t.ink, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            Step("${l.year + 1} ›", canNext, TextAlign.End) { onTurn(1) }
        } else {
            Text(title(l), style = big, color = t.ink)
            if (!l.years && !(l.month != null && title(l) == monthName(l.month, true))) Text(
                listOfNotNull(l.month?.let { monthName(it, true) }, "${l.year}").joinToString(" "), style = MaterialTheme.typography.bodyLarge, color = t.ink2)
            else if (l.month != null) Text("${l.year}", style = MaterialTheme.typography.bodyLarge, color = t.ink2)
        }
    }
}

@Composable
private fun Step(text: String, on: Boolean, align: TextAlign, onClick: () -> Unit) {
    val t = LocalTones.current
    Text(if (on) text else "", style = MaterialTheme.typography.titleMedium, color = t.ink2, textAlign = align,
        modifier = Modifier.widthIn(min = 88.dp).then(if (on) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 12.dp))
}

@Composable
private fun BigNumber(paise: Long, modifier: Modifier = Modifier) =
    Text(rupees(paise), style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight(700), fontFeatureSettings = "tnum"), color = LocalTones.current.ink, maxLines = 1, autoSize = fitting(MaterialTheme.typography.displaySmall), modifier = modifier)

/** A plain line: what, how much, and that it opens. */
@Composable
internal fun LookLine(name: String, paise: Long, color: Color? = null, onClick: () -> Unit) {
    val t = LocalTones.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        if (color != null) { Swatch(color, 12.dp); Box(Modifier.width(12.dp)) }
        Text(name, style = MaterialTheme.typography.bodyLarge, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(rupees(paise), style = AmountStyle, color = if (paise < 0) t.good else t.ink, modifier = Modifier.padding(start = 12.dp))
        Text("›", style = MaterialTheme.typography.titleLarge, color = t.ink3, modifier = Modifier.padding(start = 10.dp))
    }
}

/** A name, a bar and its amount: months, years and what a thing was are all drawn this way. */
@Composable
private fun BarLine(name: String, paise: Long, max: Long, color: Color, nameWidth: Int, bright: Boolean = true, onClick: () -> Unit) {
    val t = LocalTones.current
    // Columns widen with the system text size; the bar between them gives way.
    val grow = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyLarge, color = if (bright) t.ink else t.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width((nameWidth * grow).dp))
        Box(Modifier.weight(1f).height(16.dp)) {
            if (paise > 0) Box(Modifier.fillMaxWidth((paise.toFloat() / max.coerceAtLeast(1)).coerceIn(0.02f, 1f)).fillMaxHeight().clip(CircleShape).background(if (bright) color else color.copy(alpha = 0.5f)))
        }
        Text(compact(paise), style = AmountStyle, color = if (bright) t.ink else t.ink2, textAlign = TextAlign.End, maxLines = 1, autoSize = fitting(AmountStyle), modifier = Modifier.width((76 * grow).dp))
    }
}

private fun LazyListScope.months(snap: Snapshot, l: Look, color: @Composable () -> Color, open: (Look) -> Unit) {
    val whole = l.copy(month = null)
    val by = rowsOf(snap, whole).groupBy { it.txn.day.monthValue }.mapValues { (_, r) -> r.sumOf { amountIn(l, it) } }
    if (by.size < 2) return
    val last = if (l.year == snap.today.year) snap.today.monthValue else 12
    val from = by.keys.min()
    item {
        Panel {
            PanelHeader("Month by month")
            val max = by.values.max()
            (from..last).forEach { m -> BarLine(monthName(m), by[m] ?: 0, max, color(), 52, bright = l.month == null || l.month == m) { if (by[m] != null) open(whole.copy(month = m)) } }
        }
    }
}

private fun LazyListScope.yearPage(snap: Snapshot, l: Look, open: (Look) -> Unit, onShare: (Int) -> Unit) {
    val rows = rowsOf(snap, l)
    val fam = l.copy(family = true)
    val family = rowsOf(snap, fam).sumOf { SpendView.family(it.txn) }
    val me = rows.sumOf { SpendView.mine(it.txn) }
    item {
        val t = LocalTones.current
        Panel {
            BigNumber(me + family, Modifier.clickable { open(l.copy(years = true)) })
            SegmentBar(listOf(me.coerceAtLeast(0) to t.accent, family to t.warn), 18.dp, Modifier.padding(top = 14.dp, bottom = 8.dp))
            LookLine("Me", me, t.accent) { open(l.copy(years = true)) }
            if (family != 0L) { Hairline(); LookLine("Family", family, t.warn) { open(fam) } }
        }
    }
    months(snap, l, { LocalTones.current.accent }, open)
    val parts = SpendView.top(rows.groupBy { it.txn.category }.mapValues { (_, r) -> r.sumOf { SpendView.mine(it.txn) } }, me)
    if (parts.isNotEmpty()) item {
        val ring = parts.filter { it.second > 0 }.map { (if (it.first == SpendView.OTHERS) "Other" else it.first) to it.second }
        fun go(c: String) = open(if (c == SpendView.OTHERS) l.copy(except = parts.map { it.first } - SpendView.OTHERS) else l.copy(category = c))
        Panel {
            PanelHeader("Where it went")
            DonutChart(ring, me, null) { c -> if (c != null) go(if (c == "Other") SpendView.OTHERS else c) }
            val paints = remember(parts) { chartPaints(parts.map { it.first }) }
            parts.forEachIndexed { i, (c, v) -> if (i > 0) Hairline(); LookLine(c, v, paints[c]) { go(c) } }
        }
    }
    val came = rowsOf(snap, l.copy(moneyIn = true)).sumOf { it.txn.amountPaise }
    if (came > 0) item { Panel(padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) { LookLine("Money in", came) { open(l.copy(moneyIn = true)) } } }
    item { PrimaryButton("Share as image", { onShare(l.year) }) }
}

private fun LazyListScope.yearsPage(snap: Snapshot, first: Int, open: (Look) -> Unit) {
    val by = (first..snap.today.year).associateWith { y -> rowsOf(snap, Look(y)).sumOf { SpendView.mine(it.txn) } }
    item {
        Panel {
            PanelHeader("My own spend")
            by.forEach { (y, v) -> BarLine("$y", v, by.values.max(), LocalTones.current.accent, 60) { open(Look(y)) } }
        }
    }
}

private fun LazyListScope.partPage(snap: Snapshot, at: Look, isNew: (TxRow) -> Boolean, onRow: (TxRow) -> Unit, open: (Look) -> Unit) {
    // Nothing tagged in this category (most people never tag food): its shops say more than one "No tag" line.
    val untagged = at.category != null && at.tag == null && at.except == null && at.shop == null && rowsOf(snap, at).all { snap.tagOf(it) == null }
    val l = if (untagged) at.copy(tag = NO_TAG) else at
    val rows = rowsOf(snap, l)
    val total = rows.sumOf { amountIn(l, it) }
    val tint: @Composable () -> Color = { val t = LocalTones.current; if (l.moneyIn) t.good else if (l.family) t.warn else l.category?.let { paintFor(it) } ?: t.accent }
    item {
        val t = LocalTones.current
        Panel {
            BigNumber(total)
            // Against the year before; not for family (nobody is being measured) and not for "Others", which differ each year.
            if (!l.family && l.except == null && l.month == null) {
                // A year still running is measured against the same days of the year before.
                val running = l.year == snap.today.year
                val upTo = if (running) snap.today.minusYears(1) else java.time.LocalDate.of(l.year - 1, 12, 31)
                val before = rowsOf(snap, l.copy(year = l.year - 1)).filter { it.txn.day <= upTo }.sumOf { amountIn(l, it) }
                val diff = total - before
                if (before > 0 && diff != 0L) Text((if (diff > 0) "▲ " else "▼ ") + "${rupees(abs(diff))} ${if (diff > 0) "more" else "less"} than ${if (running) "this time in " else ""}${l.year - 1}",
                    style = MaterialTheme.typography.bodyLarge, color = t.ink2, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
    if (rows.isEmpty()) { item { Text("Nothing here.", style = MaterialTheme.typography.bodyLarge, color = LocalTones.current.ink2) }; return }
    // A month opened from the bars shows what it was; family stays without bars until one line is open.
    val bars = l.except == null && !(l.month != null && l.category == null) && !(l.family && l.line == null)
    // Opened for one month, what it was comes first and the other months after it.
    if (bars && l.month == null) months(snap, l, tint, open)
    val sums = rows.groupBy { partOf(snap, l, it) }.mapValues { (_, r) -> r.sumOf { amountIn(l, it) } }
    // "Others" opens into the next biggest parts; when only paybacks are left in it, straight into the payments.
    val leaf = l.isLeaf() || l.except != null && sums.values.none { it > 0 }
    if (!leaf && (sums.size > 1 || l.family && l.line == null)) {
        val parts = if (l.family && l.line == null) sums.filterValues { it != 0L }.toList().sortedWith(compareBy(if (l.group == null) SpendView.groups else SpendView.lines) { it.first })
        else SpendView.top(sums, total)
        fun go(p: String) = open(if (p == SpendView.OTHERS) l.copy(except = l.except.orEmpty() + parts.map { it.first } - SpendView.OTHERS) else inside(l, p))
        item {
            Panel {
                if (!l.family) PanelHeader(if (l.moneyIn) "Where it came from" else if (l.category == null) "Where it went" else "What it was")
                val max = parts.maxOf { it.second }
                parts.forEachIndexed { i, (p, v) ->
                    if (l.family || l.category == null && !l.moneyIn) {
                        if (i > 0) Hairline()
                        LookLine(p, v, if (l.family) null else if (p == SpendView.OTHERS) OtherPaint else paintFor(p)) { go(p) }
                    } else BarLine(p, v, max, if (p == SpendView.OTHERS) OtherPaint else tint(), 128) { go(p) }
                }
            }
        }
    }
    if (bars && l.month != null) months(snap, l, tint, open)
    if (leaf || l.tag != null || l.line != null || sums.size == 1 && !l.family) {
        item { Text(count(rows.size, "payment"), style = MaterialTheme.typography.titleMedium, color = LocalTones.current.ink2) }
        items(rows.sortedByDescending { it.txn.receivedAt }, key = { it.key ?: it.hashCode() }) { r ->
            val t = LocalTones.current
            Panel(padding = PaddingValues(horizontal = 18.dp, vertical = 4.dp)) {
                TxnRow(r, isNew(r), onRow, showDate = true)
            }
        }
    }
}
