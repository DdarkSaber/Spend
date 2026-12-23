@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.girish.expensetracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.core.Direction
import com.girish.expensetracker.core.Kind
import com.girish.expensetracker.core.People
import com.girish.expensetracker.core.SettleUp
import com.girish.expensetracker.core.SplitShare
import com.girish.expensetracker.data.Row
import com.girish.expensetracker.data.Snapshot
import java.time.LocalDate

/** What the owner chose in [SettleUpSheet], ready for Repo.settleUp. */
internal class SettleUpChoice(
    val parts: List<SettleUp.Part>, val day: LocalDate, val category: String, val tag: String, val closedBy: Row?, val reopen: (SplitShare) -> Boolean,
)

private val MOSTLY_FOR = listOf("Travel", "Food", "Transport", "Entertainment", "Groceries", "Household", "Shopping", "Rent", "Bills")

private fun Person.isSame(name: String, label: String?) = (label != null && label in labels) || People.same(name, this.name)

/** Shares with [p] in the last 90 days that were ticked "paid" by hand, so nothing says what covered them. */
private fun markedPaid(snap: Snapshot, p: Person): Long = snap.rows.filter { it.txn.day >= snap.today.minusDays(90) }
    .sumOf { r -> r.txn.splitWith.filter { it.settled && p.isSame(it.name, it.label) }.sumOf { it.sharePaise } }

private fun netWith(snap: Snapshot, p: Person): Long =
    snap.debts.filter { p.isSame(it.name, it.label) }.sumOf { it.leftPaise } - snap.iOwe.filter { p.isSame(it.name, it.label) }.sumOf { it.leftPaise }

/**
 * "Settled in GPay or Splitwise": everyone added their own payments there, but Spend only saw the owner's. Pick who
 * shared, say how it ended, and what they paid for the owner is worked out and added, so both apps agree.
 */
@Composable
internal fun SettleUpSheet(snap: Snapshot, people: List<Person>, preset: Person?, onDismiss: () -> Unit, onSave: (SettleUpChoice) -> Unit) {
    val t = LocalTones.current
    // Whoever has a balance comes first, then the people dealt with last.
    val offered = remember(snap) { people.sortedByDescending { netWith(snap, it) != 0L || markedPaid(snap, it) > 0 }.take(12) }
    var picked by remember { mutableStateOf(listOfNotNull(preset ?: offered.firstOrNull { netWith(snap, it) > 0 })) }
    var closing by remember { mutableStateOf(picked.firstOrNull()) }
    var again by remember { mutableStateOf(true) }
    // 0 a transfer already in Spend, 1 nothing to pay, 2 the owner still pays, 3 they still pay; null: not chosen yet.
    var how by remember { mutableStateOf<Int?>(null) }
    var transfer by remember { mutableStateOf<Row?>(null) }
    var amount by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<String?>(null) }

    val closer = closing?.takeIf { it in picked } ?: picked.firstOrNull()
    val marked = picked.sumOf { markedPaid(snap, it) }
    val friends = picked.map { p -> SettleUp.Friend(p.name, p.labels.firstOrNull(), netWith(snap, p) + if (again) markedPaid(snap, p) else 0) }
    val transfers = closer?.rows.orEmpty().filter {
        it.txn.day >= snap.today.minusDays(60) && it.manualId == null && it.txn.splitWith.isEmpty() &&
            it.txn.kind in setOf(Kind.SPEND, Kind.REPAID, Kind.PERSON_CREDIT, Kind.LENT)
    }.take(6)
    // The days they shared: the entry goes on the last split's day, before the transfer that closed it.
    val shared = snap.rows.filter { r -> r.txn.day >= snap.today.minusDays(90) && r.txn.splitWith.any { s -> picked.any { it.isSame(s.name, s.label) } } }
    // Until one is picked: what most of the shared money went on.
    val category = chosen ?: shared.groupBy { it.txn.category }.filterKeys { it in MOSTLY_FOR }
        .maxByOrNull { (_, l) -> l.sumOf { it.txn.amountPaise } }?.key ?: "Travel"
    val closeDay = transfer?.takeIf { how == 0 }?.txn?.day
    val lastShared = shared.map { it.txn.day }.filter { closeDay == null || it <= closeDay }.maxOrNull()
    val day = lastShared ?: closeDay ?: snap.today
    var tag by remember { mutableStateOf(shared.sortedByDescending { it.txn.day }.firstNotNullOfOrNull { snap.tagOf(it) }.orEmpty()) }

    val typed = amount.toBigDecimalOrNull()?.movePointRight(2)?.toLong()?.takeIf { it > 0 }
    val end: SettleUp.End? = when (how) {
        0 -> transfer?.txn?.let { x ->
            when {
                x.parsed.direction == Direction.CREDIT -> SettleUp.End.GotPaid
                // A loan is already in their balance; a payment that settled something already did its part.
                x.kind == Kind.LENT -> SettleUp.End.Paid(0)
                else -> SettleUp.End.Paid((x.amountPaise - x.settlesPaise).coerceAtLeast(0))
            }
        }
        1 -> SettleUp.End.Square
        2 -> typed?.let { SettleUp.End.ToPay(it) }
        3 -> typed?.let { SettleUp.End.ToGet(it) }
        else -> null
    }
    val result = if (picked.isEmpty() || end == null) null else SettleUp.work(friends, picked.indexOf(closer), end)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Settled in another app", style = MaterialTheme.typography.headlineSmall, color = t.ink)
                Text("How did GPay or Splitwise end?", style = MaterialTheme.typography.bodyMedium, color = t.ink2)
            }
            item {
                Text("Who shared", style = MaterialTheme.typography.titleSmall, color = t.ink)
                Gap(8.dp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (picked.filter { it !in offered } + offered).forEach { p ->
                        val on = p in picked
                        FilterChip(on, {
                            picked = if (on) picked - p else picked + p
                            how = null; transfer = null
                        }, { Text(p.name) }, colors = chipColors(), border = chipBorder(on))
                    }
                }
            }
            if (picked.isNotEmpty()) item {
                Panel(padding = PaddingValues(14.dp)) {
                    friends.forEach { f ->
                        Text(
                            when {
                                f.netPaise > 0 -> "Spend thinks ${f.name} owes you ${rupees(f.netPaise)}"
                                f.netPaise < 0 -> "Spend thinks you owe ${f.name} ${rupees(-f.netPaise)}"
                                else -> "Spend has you square with ${f.name}"
                            },
                            style = MaterialTheme.typography.bodyMedium, color = t.ink,
                        )
                    }
                }
            }
            if (marked > 0) item {
                Text("${rupees(marked)} of your splits was marked paid by hand", style = MaterialTheme.typography.titleSmall, color = t.ink)
                Gap(8.dp)
                Segmented(listOf("Part of this", "Leave it out"), if (again) 0 else 1, { again = it == 0 })
            }
            if (picked.size > 1) item {
                Text("Who was the last transfer with?", style = MaterialTheme.typography.titleSmall, color = t.ink)
                Gap(8.dp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    picked.forEach { p ->
                        FilterChip(p == closer, { closing = p; how = null; transfer = null }, { Text(p.name) }, colors = chipColors(), border = chipBorder(p == closer))
                    }
                }
            }
            if (picked.isNotEmpty()) item {
                Text("How did it end there?", style = MaterialTheme.typography.titleSmall, color = t.ink)
                Gap(8.dp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    transfers.forEach { r ->
                        val on = how == 0 && transfer == r
                        val out = r.txn.parsed.direction == Direction.DEBIT
                        FilterChip(on, { how = 0; transfer = r }, { Text("${if (out) "I paid" else "They paid me"} ${rupeesExact(r.txn.amountPaise)} · ${r.txn.day.format(dayMonth)}") },
                            colors = chipColors(), border = chipBorder(on))
                    }
                    listOf(1 to "Nothing left to pay", 2 to "I still have to pay", 3 to "They still have to pay").forEach { (i, label) ->
                        FilterChip(how == i, { how = i; transfer = null }, { Text(label) }, colors = chipColors(), border = chipBorder(how == i))
                    }
                }
            }
            if (how == 2 || how == 3) item {
                OutlinedTextField(
                    amount, { amount = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Amount left, in ₹") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), colors = fieldColors(), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth(),
                )
            }
            when (result) {
                null -> Unit
                SettleUp.Result.Agrees -> item { Text("Spend already agrees with that. Nothing to add.", style = MaterialTheme.typography.bodyMedium, color = t.ink) }
                is SettleUp.Result.MissingSplits -> item {
                    Text(
                        "That means ${result.name} owed you ${rupeesExact(result.paise)} more than Spend knows. Split the payments you made for them first.",
                        style = MaterialTheme.typography.bodyMedium, color = t.warn,
                    )
                }
                is SettleUp.Result.Add -> {
                    item {
                        Panel(padding = PaddingValues(14.dp)) {
                            result.parts.forEach { Text("${it.name} paid ${rupeesExact(it.paise)} for you", style = MaterialTheme.typography.titleMedium, color = t.ink) }
                            Text(
                                "Added to your spend on ${day.format(dayMonth)}" + when (how) {
                                    2 -> ". You'll owe ${closer?.name} ${rupeesExact(typed ?: 0)}."
                                    3 -> ". ${closer?.name} will owe you ${rupeesExact(typed ?: 0)}."
                                    else -> ", and the balance is square."
                                },
                                style = MaterialTheme.typography.bodyMedium, color = t.ink2,
                            )
                        }
                    }
                    item {
                        Text("Mostly for", style = MaterialTheme.typography.titleSmall, color = t.ink)
                        Gap(8.dp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MOSTLY_FOR.forEach { c ->
                                FilterChip(category == c, { chosen = c }, { Text(c) }, colors = chipColors(), border = chipBorder(category == c))
                            }
                        }
                    }
                    item { TagPicker(snap.tagsFor(day), tag) { tag = it } }
                    item {
                        PrimaryButton("Add ${rupeesExact(result.totalPaise)} to my spend", {
                            val who = picked
                            onSave(SettleUpChoice(result.parts, day, category, tag, transfer.takeIf { how == 0 }) { s -> again && who.any { it.isSame(s.name, s.label) } })
                        })
                    }
                }
            }
        }
    }
}
