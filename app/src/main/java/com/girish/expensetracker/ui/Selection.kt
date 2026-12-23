@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.girish.expensetracker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.core.Classifier
import com.girish.expensetracker.core.Direction
import com.girish.expensetracker.core.Kind
import com.girish.expensetracker.core.PayeeType
import com.girish.expensetracker.core.SpendView
import com.girish.expensetracker.core.Tags
import com.girish.expensetracker.data.Row as TxRow

/** Payments ticked in any list: a long press starts it, a tap adds or removes, the bar at the bottom acts on them. */
internal class Selection {
    var rows by mutableStateOf<Map<String, TxRow>>(emptyMap())
        private set
    val active: Boolean get() = rows.isNotEmpty()
    operator fun contains(r: TxRow): Boolean = r.key in rows
    fun toggle(r: TxRow) { r.key?.let { k -> rows = if (k in rows) rows - k else rows + (k to r) } }
    fun clear() { rows = emptyMap() }
}

/** Null where ticking makes no sense (previews). */
internal val LocalSelection = compositionLocalOf<Selection?> { null }

/** A payment's tag, for the small label on its row. */
internal val LocalTagOf = compositionLocalOf<(TxRow) -> String?> { { null } }

/** Shown on a ticked row in place of its category dot. */
@Composable
internal fun Ticked() {
    val t = LocalTones.current
    Box(Modifier.size(36.dp).clip(CircleShape).background(t.accent).semantics { contentDescription = "Selected" }, contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Check, contentDescription = null, tint = t.ground, modifier = Modifier.size(20.dp))
    }
}

/** Takes the tab bar's place while payments are ticked. */
@Composable
internal fun SelectionBar(selection: Selection, onTag: () -> Unit, onFile: () -> Unit) {
    val t = LocalTones.current
    Row(
        Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).fillMaxWidth()
            .clip(CircleShape).background(t.panel).border(1.dp, t.accent, CircleShape).padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundIcon(Icons.Filled.Close, "Clear selection", { selection.clear() })
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text("${selection.rows.size} selected", style = MaterialTheme.typography.titleSmall, color = t.ink, maxLines = 1)
            Text(rupees(selection.rows.values.sumOf { it.txn.amountPaise }), style = MaterialTheme.typography.bodySmall, color = t.ink2, maxLines = 1)
        }
        TextButton(onClick = onFile) { Text("File as", style = MaterialTheme.typography.labelLarge, color = t.accent) }
        TextButton(onClick = onTag) { Text("Tag", style = MaterialTheme.typography.labelLarge, color = t.accent) }
    }
}

/** Pick one tag: the best guesses as chips, or type a new one (typing also finds an old tag). */
@Composable
internal fun TagPicker(ranked: List<String>, picked: String, label: String = "Tag (optional), e.g. Goa trip", onPick: (String) -> Unit) {
    val t = LocalTones.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            picked, onPick, label = { Text(label) }, singleLine = true, colors = fieldColors(),
            shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth(),
        )
        // A picked chip stays among the others instead of filtering them away.
        val typed = if (ranked.any { Tags.same(it, picked) }) "" else picked
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tags.chips(ranked, typed, null).forEach { k ->
                val on = Tags.same(k, picked)
                FilterChip(on, { onPick(if (on) "" else k) }, { Text(k) }, colors = chipColors(), border = chipBorder(on))
            }
        }
        if (ranked.isEmpty()) Text("Tags you use show up here, last used first.", style = MaterialTheme.typography.bodySmall, color = t.ink2)
    }
}

@Composable
internal fun BulkTagSheet(rows: List<TxRow>, ranked: List<String>, anyTagged: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val t = LocalTones.current
    var tag by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Tag ${count(rows.size, "payment")}", style = MaterialTheme.typography.headlineSmall, color = t.ink)
                Text("${rupees(rows.sumOf { it.txn.amountPaise })} in all", style = MaterialTheme.typography.bodyMedium, color = t.ink2)
            }
            item { TagPicker(ranked, tag, "Tag, e.g. Goa trip") { tag = it } }
            item { PrimaryButton(if (tag.isBlank()) "Pick a tag" else "Tag as “${tag.trim()}”", { onSave(tag) }, enabled = tag.isNotBlank()) }
            if (anyTagged) item { SecondaryButton("Remove their tags", { onSave("") }, Modifier.fillMaxWidth()) }
        }
    }
}

/** Payments out that can be filed by hand: not cash entries (they have their own category) and not card bills. */
internal fun canFile(r: TxRow): Boolean = r.filingId != null && r.txn.parsed.direction == Direction.DEBIT &&
    r.txn.kind != Kind.REPAID && r.txn.category != "Card bill"

@Composable
internal fun BulkFileSheet(rows: List<TxRow>, familyNames: List<String>, onDismiss: () -> Unit, onSave: (List<TxRow>, String, PayeeType?, String?) -> Unit) {
    val t = LocalTones.current
    val filable = remember(rows) { rows.filter(::canFile) }
    val persons = remember(rows) { filable.count { it.txn.payeeType == PayeeType.PERSON } }
    var category by remember { mutableStateOf<String?>(null) }
    var shops by remember { mutableStateOf(0) }
    var familyTag by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("File ${count(filable.size, "payment")} as", style = MaterialTheme.typography.headlineSmall, color = t.ink)
                if (filable.size < rows.size) Text(
                    "${count(rows.size - filable.size, "payment")} left out: money in, card bills and cash entries keep their category.",
                    style = MaterialTheme.typography.bodyMedium, color = t.ink2,
                )
            }
            if (persons > 0) item {
                Text("$persons of these ${if (persons == 1) "counts" else "count"} as paid to a person", style = MaterialTheme.typography.titleSmall, color = t.ink)
                Gap(8.dp)
                Segmented(listOf("Keep as people", "They're shops"), shops, { shops = it })
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf(Classifier.INVESTMENT, Classifier.TRANSFER) + CATEGORIES.filter { it != "Uncategorised" }).distinct().forEach { c ->
                        FilterChip(category == c, { category = c }, { Text(categoryLabel(c)) }, colors = chipColors(), border = chipBorder(category == c))
                    }
                }
            }
            if (category == SpendView.FOR_FAMILY) item { FamilyPicker(familyNames, null) { familyTag = it } }
            item {
                PrimaryButton(
                    category?.let { "File as ${categoryLabel(it)}" } ?: "Pick a category",
                    { onSave(filable, category!!, if (shops == 1) PayeeType.MERCHANT else null, familyTag.takeIf { category == SpendView.FOR_FAMILY }) }, enabled = category != null && filable.isNotEmpty(),
                )
            }
        }
    }
}

/** "Add payments" to a trip: untagged payments near it, the ones between its days already ticked. */
@Composable
internal fun TripAddSheet(name: String, near: TripNear, onDismiss: () -> Unit, onSave: (List<TxRow>) -> Unit) {
    val t = LocalTones.current
    var on by remember { mutableStateOf(near.during.mapNotNull { it.key }.toSet()) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        Column {
            LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
                item {
                    Text("Add to $name", style = MaterialTheme.typography.headlineSmall, color = t.ink)
                    Text("Tap to tick. Nothing is tagged until you save.", style = MaterialTheme.typography.bodyMedium, color = t.ink2)
                }
                tickRows("During the trip", near.during, on) { on = if (it in on) on - it else on + it }
                tickRows("Before and after", near.around, on) { on = if (it in on) on - it else on + it }
            }
            Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
                PrimaryButton(
                    if (on.isEmpty()) "Tick payments to add" else "Add ${count(on.size, "payment")}",
                    { onSave((near.during + near.around).filter { it.key in on }) }, enabled = on.isNotEmpty(),
                )
            }
        }
    }
}

private fun LazyListScope.tickRows(title: String, rows: List<TxRow>, on: Set<String>, onToggle: (String) -> Unit) {
    if (rows.isEmpty()) return
    item { Gap(16.dp); Text(title, style = MaterialTheme.typography.titleSmall, color = LocalTones.current.ink) }
    items(rows, key = { it.key!! }) { r ->
        val t = LocalTones.current
        ListRow(
            title = r.txn.parsed.counterparty?.takeIf { it.isNotBlank() } ?: r.txn.category,
            subtitle = "${r.txn.day.format(dayMonth)} · ${r.txn.category}",
            leading = {
                if (r.key!! in on) Ticked()
                else Box(Modifier.size(36.dp).clip(CircleShape).border(1.5.dp, t.edge, CircleShape).semantics { contentDescription = "Not selected" })
            },
            trailing = { Text(rupees(r.txn.amountPaise), style = AmountStyle, color = t.ink) },
            onClick = { onToggle(r.key!!) },
        )
    }
}
