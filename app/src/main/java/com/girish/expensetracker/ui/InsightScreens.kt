@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.girish.expensetracker.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.core.Emi
import com.girish.expensetracker.core.Holding
import com.girish.expensetracker.core.Kind
import com.girish.expensetracker.core.LearnedLayout
import com.girish.expensetracker.core.Ledger
import com.girish.expensetracker.core.SavingsMonth
import com.girish.expensetracker.core.SmsReader
import com.girish.expensetracker.core.Tags
import com.girish.expensetracker.core.Teach
import com.girish.expensetracker.core.Trip
import com.girish.expensetracker.core.Unusual
import com.girish.expensetracker.data.Row
import com.girish.expensetracker.data.Snapshot
import com.girish.expensetracker.data.UnparsedSms
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dm = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

// ---------------------------------------------------------------- app lock

/** Shown instead of the app until the owner unlocks with fingerprint, face or the phone's PIN. */
@Composable
internal fun LockScreen(onUnlock: () -> Unit) {
    val t = LocalTones.current
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(t.raised), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Lock, contentDescription = null, tint = t.accent, modifier = Modifier.size(32.dp))
        }
        Gap(20.dp)
        Text("Spend is locked", style = MaterialTheme.typography.headlineSmall, color = t.ink)
        Text("Unlock with your fingerprint, face or phone PIN.", style = MaterialTheme.typography.bodyMedium, color = t.ink2, textAlign = TextAlign.Center)
        Gap(24.dp)
        PrimaryButton("Unlock", onUnlock)
    }
}

// ---------------------------------------------------------------- worth a look

@Composable
internal fun WorthALookPanel(items: List<Unusual>, onForeign: (Unusual) -> Unit = {}, onDismiss: (Unusual) -> Unit = {}) {
    if (items.isEmpty()) return
    val t = LocalTones.current
    Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp)) {
        PanelHeader("Worth a look", "${items.size}")
        items.take(5).forEachIndexed { k, u ->
            if (k > 0) Hairline()
            ListRow(
                lines = 2,
                title = u.title,
                subtitle = when {
                    u.key.startsWith("fx|") -> "${u.text} Tap to enter it in ₹."
                    u.key.startsWith("otp|") -> "${u.text} Tap to add it, or say it didn't go through."
                    u.key.startsWith("nis|") -> "${u.text} Tap to check it."
                    u.key.startsWith("who|") -> "${u.text} Tap to say who."
                    else -> u.text
                },
                onClick = if (listOf("fx|", "otp|", "nis|", "who|", "rfx|").any { u.key.startsWith(it) }) ({ onForeign(u) }) else null,
                leading = {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(t.warn.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = t.warn, modifier = Modifier.size(20.dp))
                    }
                },
                trailing = {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(u.day.format(dm).uppercase(), style = DataLabel, color = t.ink3)
                        // Seen it and it's fine: gone for good (kept in settings, so a restored backup doesn't bring it back).
                        Text(
                            "Dismiss", style = MaterialTheme.typography.labelLarge, color = t.accent,
                            modifier = Modifier.clickable { onDismiss(u) }.padding(start = 10.dp, top = 12.dp, bottom = 14.dp),
                        )
                    }
                },
            )
        }
    }
}

// ---------------------------------------------------------------- savings

@Composable
internal fun SavingsPanel(months: List<SavingsMonth>) {
    if (months.isEmpty()) return
    val t = LocalTones.current
    val now = months.last()
    Panel {
        PanelHeader("Savings rate", "salary − spend")
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${(now.rate * 100).toInt()}%", style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight(700)), color = if (now.rate < 0) t.warn else t.ink)
            Spacer(Modifier.width(8.dp))
            Text("saved so far this month · ${rupees(now.savedPaise)}", style = MaterialTheme.typography.bodySmall, color = t.ink2, modifier = Modifier.padding(bottom = 6.dp))
        }
        if (months.size > 1) {
            Gap(14.dp)
            Canvas(Modifier.fillMaxWidth().height(90.dp).semantics { contentDescription = "Savings rate per month: " + months.joinToString { "${(it.rate * 100).toInt()}%" } }) {
                val slot = size.width / months.size
                val barW = minOf(slot * 0.45f, 28.dp.toPx())
                months.forEachIndexed { i, m ->
                    val h = (size.height * m.rate.coerceIn(0.0, 1.0)).toFloat()
                    drawRoundRect(if (i == months.lastIndex) t.accent else t.ink3.copy(alpha = 0.55f), Offset(slot * i + (slot - barW) / 2, size.height - h), Size(barW, h), CornerRadius(4.dp.toPx()))
                }
            }
            Gap(6.dp)
            Row(Modifier.fillMaxWidth()) {
                months.forEach { m ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${(m.rate * 100).toInt()}%", style = DataLabel, color = t.ink2)
                        Text(cycleMonth(m.start).uppercase(), style = DataLabel, color = t.ink3)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- investments

@Composable
internal fun InvestmentsPanel(holdings: List<Holding>) {
    if (holdings.isEmpty()) return
    val t = LocalTones.current
    Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp)) {
        PanelHeader("Investments", "${rupees(holdings.sumOf { it.thisMonthPaise })} this month")
        Text(rupees(holdings.sumOf { it.totalPaise }), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight(700)), color = t.ink)
        Text("put in since the first SMS", style = MaterialTheme.typography.labelMedium, color = t.ink2, modifier = Modifier.padding(bottom = 6.dp))
        holdings.forEachIndexed { k, h ->
            if (k > 0) Hairline()
            ListRow(
                title = h.platform,
                subtitle = listOfNotNull(h.sipPaise.takeIf { it > 0 }?.let { "SIP ${rupees(it)}" }, h.lumpPaise.takeIf { it > 0 }?.let { "lump sum ${rupees(it)}" }, "last ${h.last.format(dm)}").joinToString(" · "),
                leading = { Swatch(paintFor("Investment"), 12.dp) },
                trailing = { Text(rupees(h.totalPaise), style = AmountStyle, color = t.ink) },
            )
        }
    }
}

// ---------------------------------------------------------------- EMIs

@Composable
internal fun EmiPanel(emis: List<Emi>) {
    if (emis.isEmpty()) return
    val t = LocalTones.current
    Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp)) {
        PanelHeader("EMIs", "${rupees(emis.sumOf { it.monthlyPaise })} / month")
        emis.forEachIndexed { k, e ->
            if (k > 0) Hairline()
            ListRow(
                title = e.name,
                subtitle = "${count(e.paid, "instalment")} paid since ${e.first.format(dm)} · next ${e.next.format(dm)}",
                trailing = { Text(rupees(e.monthlyPaise), style = AmountStyle, color = t.ink) },
            )
        }
    }
}

// ---------------------------------------------------------------- trips

private val NOT_TRIP = setOf("Rent", "Bills", "Bills & EMI", "Subscriptions")

private fun countsForTrip(r: Row): Boolean =
    Ledger.monthAmount(r.txn) != 0L && r.txn.kind != Kind.INVESTMENT_SIP && r.txn.kind != Kind.INVESTMENT_LUMPSUM

/** Day-to-day spending inside the trip's dates, plus anything tagged with the trip's name (a flight booked weeks before). */
internal fun tripRows(snap: Snapshot, trip: Trip): List<Row> = snap.rows.filter { r ->
    val x = r.txn
    val inDates = x.day in trip.start..trip.end && x.category !in NOT_TRIP
    countsForTrip(r) && (inDates || snap.tagOf(r)?.let { Tags.same(it, trip.name) } == true)
}

/** A trip as shown: one entered with dates ([trip]), or one worked out from a tag (null), which counts tagged payments only. */
internal class TripView(val name: String, val start: LocalDate, val end: LocalDate, val trip: Trip?, val rows: List<Row>)

internal fun tripViews(snap: Snapshot): List<TripView> {
    val dated = snap.trips.map { TripView(it.name, it.start, it.end, it, tripRows(snap, it)) }
    val fromTags = snap.tagTrips.map { g ->
        TripView(g.name, g.start, g.end, null, snap.rows.filter { r -> countsForTrip(r) && snap.tagOf(r)?.let { Tags.same(it, g.name) } == true })
    }
    return (dated + fromTags).sortedByDescending { it.start }
}

/** Untagged payments out that may belong to a trip: [during] its days (when only its tag counts), and [around] them. */
internal class TripNear(val during: List<Row>, val around: List<Row>)

private const val BEFORE_TRIP_DAYS = 21L
private const val AFTER_TRIP_DAYS = 7L

internal fun tripNear(snap: Snapshot, v: TripView): TripNear {
    val days = v.start.minusDays(BEFORE_TRIP_DAYS)..v.end.plusDays(AFTER_TRIP_DAYS)
    val free = snap.rows.filter { r ->
        r.key != null && r.txn.day in days && r.txn.parsed.direction == com.girish.expensetracker.core.Direction.DEBIT &&
            countsForTrip(r) && r.txn.category !in NOT_TRIP && snap.tagOf(r) == null
    }.sortedByDescending { it.txn.receivedAt }
    val (inside, outside) = free.partition { it.txn.day in v.start..v.end }
    // Inside a trip entered with dates, payments already count without a tag.
    return TripNear(if (v.trip == null) inside else emptyList(), outside)
}

private val cashOut = Regex("\\b(withdrawn|withdrawal|atm|atw|nwd|cash wdl)\\b", RegexOption.IGNORE_CASE)

/** Cash taken out during the trip that is not in its total: what it was spent on is unknown until it's added by hand. */
internal fun tripCash(snap: Snapshot, v: TripView): Long = snap.rows.filter { r ->
    r.txn.day in v.start..v.end && r.manualId == null && r.txn.parsed.direction == com.girish.expensetracker.core.Direction.DEBIT &&
        Ledger.monthAmount(r.txn) == 0L && cashOut.containsMatchIn(r.rawBody ?: r.txn.parsed.narration.orEmpty())
}.sumOf { it.txn.amountPaise }

@Composable
internal fun TripsScreen(
    snap: Snapshot, isNew: (Row) -> Boolean, onBack: () -> Unit, onNew: () -> Unit, onDelete: (Trip) -> Unit, onRow: (Row) -> Unit,
    onAdd: (TripView) -> Unit = {},
) {
    val t = LocalTones.current
    var open by remember { mutableStateOf<String?>(null) }
    val views = remember(snap) { tripViews(snap) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Row(Modifier.padding(top = 16.dp)) { RoundIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack) } }
        item { ScreenTitle("Trips", "Spend for a trip or event, apart from normal months") }
        if (views.isEmpty()) item {
            Panel {
                Text(
                    "Tag two payments with the trip's name, or enter a trip with its dates.",
                    style = MaterialTheme.typography.bodyMedium, color = t.ink2,
                )
            }
        }
        views.forEach { v ->
            val id = v.trip?.let { "t${it.id}" } ?: "g${v.name.lowercase()}"
            item(key = id) {
                val rows = remember(v) { v.rows.sortedByDescending { it.txn.receivedAt } }
                val near = remember(v) { tripNear(snap, v) }
                val cash = remember(v) { tripCash(snap, v) }
                val total = rows.sumOf { Ledger.monthAmount(it.txn) }
                val days = (java.time.temporal.ChronoUnit.DAYS.between(v.start, v.end) + 1).coerceAtLeast(1)
                Panel {
                    Row(Modifier.fillMaxWidth().clickable { open = if (open == id) null else id }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(v.name, style = MaterialTheme.typography.titleMedium, color = t.ink)
                            Text("${v.start.format(dm)} – ${v.end.format(dm)} · ${count(rows.size, "payment")} · ${rupees(total / days)}/day", style = MaterialTheme.typography.bodySmall, color = t.ink2)
                            if (v.trip == null) Text("Days worked out from your tag", style = MaterialTheme.typography.bodySmall, color = t.ink2)
                        }
                        Text(rupees(total), style = AmountStyle, color = t.ink)
                    }
                    if (near.during.isNotEmpty()) {
                        Gap(12.dp)
                        SecondaryButton("Review ${count(near.during.size, "untagged payment")}", { onAdd(v) }, Modifier.fillMaxWidth())
                    }
                    if (open == id) {
                        Gap(10.dp)
                        rows.groupBy { it.txn.category }.mapValues { (_, r) -> r.sumOf { Ledger.monthAmount(it.txn) } }.toList().sortedByDescending { it.second }.forEach { (cat, amt) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Swatch(paintFor(cat)); Spacer(Modifier.width(8.dp))
                                Text(cat, style = MaterialTheme.typography.bodyMedium, color = t.ink, modifier = Modifier.weight(1f))
                                Text(rupees(amt), style = AmountStyle, color = t.ink)
                            }
                        }
                        if (cash > 0) Text(
                            "${rupees(cash)} taken out as cash isn't in this total. Add what you spent it on as a cash spend with this tag.",
                            style = MaterialTheme.typography.bodySmall, color = t.ink2, modifier = Modifier.padding(vertical = 6.dp),
                        )
                        Gap(6.dp)
                        Hairline()
                        // The trip's own tag on every row would say nothing.
                        androidx.compose.runtime.CompositionLocalProvider(LocalTagOf provides { null }) { rows.forEach { TxnRow(it, isNew(it), onRow, showDate = true) } }
                        if (near.during.isEmpty() && near.around.isNotEmpty()) {
                            Gap(8.dp)
                            SecondaryButton("Add payments from before or after", { onAdd(v) }, Modifier.fillMaxWidth())
                        }
                        v.trip?.let { trip ->
                            TextButton(onClick = { onDelete(trip) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = null, tint = t.warn, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Delete trip", color = t.warn)
                            }
                        }
                    }
                }
            }
        }
        item { SecondaryButton("New trip with dates", onNew, Modifier.fillMaxWidth()) }
    }
}

@Composable
internal fun NewTripSheet(onDismiss: () -> Unit, onSave: (String, LocalDate, LocalDate) -> Unit) {
    val t = LocalTones.current
    var name by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var range by remember { mutableStateOf<Pair<LocalDate, LocalDate>?>(null) }
    val state = rememberDateRangePickerState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("New trip", style = MaterialTheme.typography.headlineSmall, color = t.ink)
            OutlinedTextField(name, { name = it }, label = { Text("Name, e.g. Goa trip") }, singleLine = true, colors = fieldColors(), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth())
            SecondaryButton(range?.let { "${it.first.format(dm)} – ${it.second.format(dm)}" } ?: "Pick dates", { picking = true }, Modifier.fillMaxWidth())
            PrimaryButton("Save trip", { range?.let { onSave(name.trim(), it.first, it.second) } }, enabled = name.isNotBlank() && range != null)
        }
    }
    if (picking) {
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    val s = state.selectedStartDateMillis
                    val e = state.selectedEndDateMillis ?: s
                    if (s != null && e != null) range = day(s) to day(e)
                    picking = false
                }) { Text("OK", color = t.accent) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel", color = t.ink2) } },
        ) { DateRangePicker(state = state, modifier = Modifier.weight(1f)) }
    }
}

private fun day(utcMillis: Long): LocalDate = Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate()

// ---------------------------------------------------------------- tags

/** The tag field inside a payment's sheet. The chips ([ranked], best first) save with one tap; typing finds older tags. */
@Composable
internal fun TagEditor(current: String?, ranked: List<String>, onSave: (String) -> Unit) {
    val t = LocalTones.current
    var tag by remember(current) { mutableStateOf(current.orEmpty()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Tag", style = MaterialTheme.typography.titleSmall, color = t.ink)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(tag, { tag = it }, label = { Text("Trip, office, gift…") }, singleLine = true, colors = fieldColors(), shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            // Untouched or cleared, a tagged payment offers "Remove"; anything typed offers "Save".
            val removing = current != null && (tag.isBlank() || tag == current)
            TextButton(onClick = { onSave(if (removing) "" else tag) }, enabled = removing || tag.isNotBlank()) { Text(if (removing) "Remove" else "Save", color = t.accent) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Tags.chips(ranked, tag, current).forEach { k ->
                val on = current != null && Tags.same(k, current)
                FilterChip(on, { if (!on) onSave(k) }, { Text(k) }, colors = chipColors(), border = chipBorder(on))
            }
        }
    }
}

// ---------------------------------------------------------------- teach an SMS

private class Word(val text: String, val range: IntRange)

/**
 * Teach Spend an SMS it couldn't read: tap the amount, optionally the payee words, say money out or in and card or
 * account. A preview shows what will be read before saving. Everything happens on the phone.
 */
@Composable
internal fun TeachSheet(sms: UnparsedSms, onDismiss: () -> Unit, onSave: (LearnedLayout) -> Unit) {
    val t = LocalTones.current
    val text = remember(sms) { Teach.normalize(sms.body) }
    val words = remember(text) { Regex("\\S+").findAll(text).map { Word(it.value, it.range) }.toList() }
    val bank = remember(sms) { SmsReader.bankOf(sms.sender) ?: "BANK" }
    var amountAt by remember { mutableStateOf<Int?>(null) }
    var payee by remember { mutableStateOf<IntRange?>(null) } // word indexes
    var debit by remember { mutableStateOf(true) }
    var card by remember { mutableStateOf(Regex("card", RegexOption.IGNORE_CASE).containsMatchIn(text) && !Regex("debit card", RegexOption.IGNORE_CASE).containsMatchIn(text)) }
    var step by remember { mutableStateOf(0) } // 0 amount, 1 payee

    val amountRange = amountAt?.let { i ->
        val w = words[i]
        Regex("\\d[\\d,]*(?:\\.\\d{1,2})?").find(w.text)?.let { m -> (w.range.first + m.range.first)..(w.range.first + m.range.last) }
    }
    val payeeRange = payee?.let { words[it.first].range.first..words[it.last].range.last.let { end -> if (words[it.last].text.endsWith('.')) end - 1 else end } }
    val layout = amountRange?.let { Teach.learn(bank, text, it, payeeRange, debit, card) }
    val preview = layout?.let { Teach.parse(it, text) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Teach this SMS", style = MaterialTheme.typography.headlineSmall, color = t.ink)
                Text("${sms.sender} · learned on this phone, nothing is sent anywhere", style = MaterialTheme.typography.bodySmall, color = t.ink2)
            }
            item { Segmented(listOf("1 · Tap the amount", "2 · Tap the payee"), step, { step = it }) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    words.forEachIndexed { i, w ->
                        val isAmount = i == amountAt
                        val isPayee = payee?.contains(i) == true
                        Text(
                            w.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isAmount || isPayee) t.ink else t.ink2,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp))
                                .background(if (isAmount) t.accentSoft else if (isPayee) t.raised else t.section)
                                .border(1.dp, if (isAmount) t.accent else if (isPayee) t.ink3 else t.hairline, RoundedCornerShape(6.dp))
                                .clickable {
                                    if (step == 0) { amountAt = i; step = 1 } else {
                                        // Tapping extends the payee to a run of words; tapping its first word again clears it.
                                        payee = when {
                                            payee == null -> i..i
                                            i == payee!!.first && payee!!.first == payee!!.last -> null
                                            i < payee!!.first -> i..payee!!.last
                                            else -> payee!!.first..i
                                        }
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
            }
            item { Segmented(listOf("Money out", "Money in"), if (debit) 0 else 1, { debit = it == 0 }) }
            item { Segmented(listOf("Bank account", "Credit card"), if (card) 1 else 0, { card = it == 1 }) }
            item {
                Panel(padding = PaddingValues(14.dp)) {
                    Text("Will read", style = MaterialTheme.typography.labelMedium, color = t.ink2)
                    Text(
                        preview?.let { p ->
                            "${if (debit) "−" else "+"}${rupeesExact(p.amountPaise)}" + (p.counterparty?.let { " · $it" } ?: "") +
                                " · ${sourceLabel(p.source)}" + (p.date?.let { " · ${it.format(dm)}" } ?: "")
                        } ?: "Tap the amount first",
                        style = AmountStyle, color = if (preview == null) t.ink3 else t.ink,
                    )
                }
            }
            item { PrimaryButton("Save and read SMS like this", { layout?.let(onSave) }, enabled = preview != null) }
        }
    }
}
