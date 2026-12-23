@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.girish.expensetracker.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.core.Direction
import com.girish.expensetracker.core.SpendView
import com.girish.expensetracker.core.Kind
import com.girish.expensetracker.core.Ledger
import com.girish.expensetracker.core.PayeeType
import com.girish.expensetracker.core.Template
import com.girish.expensetracker.data.Row
import java.time.LocalDate

// ---------------------------------------------------------------- rows & sheets

@Composable
internal fun TxnRow(row: Row, isNew: Boolean, onClick: (Row) -> Unit, showDate: Boolean = false) {
    val t = LocalTones.current
    val x = row.txn
    val month = Ledger.monthAmount(x)
    val counted = month != 0L
    val name = x.parsed.counterparty?.takeIf { it.isNotBlank() }
        ?: if (x.category == "Card bill") "${sourceLabel(x.parsed.source)} bill" else x.category
    val note = when {
        x.kind == Kind.INVESTMENT_LUMPSUM -> " · month only"
        !counted -> " · not counted"
        else -> ""
    }
    val selection = LocalSelection.current?.takeIf { row.key != null }
    val ticked = selection != null && row in selection
    val tag = LocalTagOf.current(row)
    ListRow(
        title = name,
        subtitle = "${x.category} · ${sourceLabel(x.parsed.source)} · ${if (showDate) x.day.format(dayMonth) else x.receivedAt.toLocalTime().withSecond(0).withNano(0).toString()}$note",
        leading = {
            if (ticked) Ticked() else Box(Modifier.size(36.dp).clip(CircleShape).background(t.section), contentAlignment = Alignment.Center) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (counted) paintFor(x.category) else t.edge))
            }
        },
        trailing = {
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    (if (x.parsed.direction == Direction.CREDIT) "+" else "") + rupeesExact(x.amountPaise),
                    style = AmountStyle,
                    color = when {
                        !counted -> t.ink3
                        month < 0 -> t.good
                        else -> t.ink
                    },
                )
                if (isNew) { Gap(4.dp); Tag("new") }
                else if (tag != null) { Gap(4.dp); Tag(if (tag.length > 14) tag.take(13) + "…" else tag) }
            }
        },
        onClick = { if (selection?.active == true) selection.toggle(row) else onClick(row) },
        onLongClick = selection?.let { s -> { s.toggle(row) } },
    )
}

@Composable
internal fun chipColors() = LocalTones.current.let { t ->
    FilterChipDefaults.filterChipColors(
        containerColor = t.section, labelColor = t.ink2,
        selectedContainerColor = t.accentSoft, selectedLabelColor = t.ink,
    )
}

@Composable
internal fun chipBorder(selected: Boolean) = LocalTones.current.let { t ->
    FilterChipDefaults.filterChipBorder(enabled = true, selected = selected, borderColor = t.hairline, selectedBorderColor = t.accent)
}

@Composable
internal fun RowSheet(
    row: Row,
    onDismiss: () -> Unit,
    /** Payee type, category, this payment only, and the family tag when one was picked. */
    onRetag: (PayeeType, String, Boolean, String?) -> Unit,
    familyNames: List<String> = emptyList(),
    onDeleteCash: (Long) -> Unit,
    onSplit: () -> Unit,
    onShop: (() -> Unit)? = null,
    onAssignCredit: (() -> Unit)? = null,
    onNotSpend: (() -> Unit)? = null,
    tag: String? = null,
    /** Tags to offer, best first. */
    knownTags: List<String> = emptyList(),
    onTag: (String) -> Unit = {},
    onReport: ((String) -> Unit)? = null,
    /** "Paid for a friend": the whole payment is owed back by the people picked next. */
    onPaidForFriend: (() -> Unit)? = null,
    /** "Who was it to?": name a payment out the bank printed no name for (net banking NEFT, an account number). */
    onNameDebit: (() -> Unit)? = null,
) {
    val t = LocalTones.current
    val x = row.txn
    val hasId = row.smsId != null || row.stmtId != null
    val named = !x.parsed.counterparty.isNullOrBlank()
    // Any debit can be filed as something else (an investment, own money moved, a loan), including transfers that
    // print only an account number; card bill payments stay what they are.
    val canRetag = x.parsed.direction == Direction.DEBIT && x.parsed.template != Template.MANUAL && (hasId || named) && when (x.kind) {
        Kind.SPEND, Kind.LENT, Kind.INVESTMENT_LUMPSUM, Kind.INVESTMENT_SIP, Kind.SUBSCRIPTION -> true
        Kind.TRANSFER -> x.category != "Card bill"
        else -> false
    }
    val canSplit = (x.kind == Kind.SPEND || x.kind == Kind.SUBSCRIPTION) && x.parsed.direction == Direction.DEBIT && (hasId || row.manualId != null)
    var type by remember { mutableStateOf(x.payeeType ?: PayeeType.PERSON) }
    var category by remember { mutableStateOf(x.category) }
    // 0 = this payment only, 1 = every payment to this name (only when there is a name to remember).
    var onlyThis by remember { mutableStateOf(0) }
    var familyTag by remember { mutableStateOf<String?>(null) }
    var reporting by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(x.parsed.counterparty ?: x.category, style = MaterialTheme.typography.headlineSmall, color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                onShop?.let { open ->
                    Text(
                        "All payments at ${com.girish.expensetracker.core.Brands.canonical(x.parsed.counterparty.orEmpty())} ›", style = MaterialTheme.typography.labelLarge, color = t.accent,
                        modifier = Modifier.clickable(onClick = open).padding(vertical = 4.dp),
                    )
                }
                Text(rupeesExact(x.amountPaise), style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"), color = t.ink)
                Text(
                    "${x.kind.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }} · ${sourceLabel(x.parsed.source)} · ${x.day.format(dayMonth)}, ${x.receivedAt.toLocalTime().withSecond(0).withNano(0)}",
                    style = MaterialTheme.typography.bodyMedium, color = t.ink2,
                )
                onAssignCredit?.let { open ->
                    Text(
                        "Paid on behalf of someone? ›", style = MaterialTheme.typography.labelLarge, color = t.accent,
                        modifier = Modifier.clickable(onClick = open).padding(vertical = 4.dp),
                    )
                }
                onNameDebit?.let { open ->
                    Text(
                        if (com.girish.expensetracker.core.Unnamed.isUnnamed(x)) "Who was it to? ›" else "Sent to someone else? ›",
                        style = MaterialTheme.typography.labelLarge, color = t.accent,
                        modifier = Modifier.clickable(onClick = open).padding(vertical = 4.dp),
                    )
                }
                x.owedTo?.let { o ->
                    Text("Paid by ${o.name} · you owe them", style = MaterialTheme.typography.bodyMedium, color = t.warn, modifier = Modifier.padding(top = 4.dp))
                }
                if (x.settlesPaise > 0) {
                    Text("${rupeesExact(x.settlesPaise)} of this paid back what you owed", style = MaterialTheme.typography.bodyMedium, color = t.accent, modifier = Modifier.padding(top = 4.dp))
                }
                if (x.splitWith.isNotEmpty()) {
                    Text(
                        "Split with ${x.splitWith.joinToString { it.name }} · your share ${rupeesExact(x.ownPaise)}",
                        style = MaterialTheme.typography.bodyMedium, color = t.accent, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            if (canSplit) item {
                SecondaryButton(if (x.splitWith.isEmpty()) "Split this payment" else "Edit split", onSplit, Modifier.fillMaxWidth())
                if (x.splitWith.isEmpty()) onPaidForFriend?.let { open ->
                    Gap(8.dp)
                    SecondaryButton("Paid for a friend", open, Modifier.fillMaxWidth())
                }
            }
            if (canRetag) {
                if (named) {
                    item { Gap(4.dp); Text("This payee is a", style = MaterialTheme.typography.titleSmall, color = t.ink) }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(type == PayeeType.MERCHANT, { type = PayeeType.MERCHANT }, { Text("Shop or service") }, colors = chipColors(), border = chipBorder(type == PayeeType.MERCHANT))
                            FilterChip(type == PayeeType.PERSON, { type = PayeeType.PERSON }, { Text("Person") }, colors = chipColors(), border = chipBorder(type == PayeeType.PERSON))
                        }
                    }
                }
                item { Text("File it as", style = MaterialTheme.typography.titleSmall, color = t.ink) }
                item {
                    // First the choices that make it something other than spend, so they are never lost below 30 spend
                    // categories: an investment, the owner's own money moved, or "Lent" (to this person; for a shop use
                    // "Paid for a friend"). Then the spend categories.
                    val special = listOfNotNull(
                        com.girish.expensetracker.core.Classifier.INVESTMENT,
                        com.girish.expensetracker.core.Classifier.TRANSFER,
                        com.girish.expensetracker.core.Classifier.LENT.takeIf { named && type == PayeeType.PERSON },
                    )
                    Text("Not spend", style = MaterialTheme.typography.labelLarge, color = t.ink2)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        special.forEach { c ->
                            FilterChip(category == c, { category = c }, { Text(categoryLabel(c)) }, colors = chipColors(), border = chipBorder(category == c))
                        }
                    }
                    Gap(8.dp)
                    Text("Spend", style = MaterialTheme.typography.labelLarge, color = t.ink2)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // A payment filed under an older category still shows it.
                        (CATEGORIES + x.category.takeIf { it !in special && Ledger.isFamilyCategory(it) }).filterNotNull().distinct().forEach { c ->
                            FilterChip(category == c, { category = c }, { Text(categoryLabel(c)) }, colors = chipColors(), border = chipBorder(category == c))
                        }
                    }
                }
                if (category == SpendView.FOR_FAMILY) item {
                    FamilyPicker(familyNames, if (SpendView.isFamily(x)) SpendView.place(x, tag) else null) { familyTag = it }
                }
                if (hasId && named) item {
                    Gap(4.dp)
                    Text("Apply to", style = MaterialTheme.typography.titleSmall, color = t.ink)
                    Gap(8.dp)
                    Segmented(listOf("This payment", "All to this name"), onlyThis, { onlyThis = it })
                }
                val justThis = hasId && (onlyThis == 0 || !named)
                item { Gap(4.dp); PrimaryButton(if (justThis) "Save for this payment" else "Save for every payment to this name", { onRetag(type, category, justThis, familyTag.takeIf { category == SpendView.FOR_FAMILY }) }) }
            }
            if (hasId || row.manualId != null) item { Gap(4.dp); TagEditor(tag, knownTags, onTag) }
            row.rawBody?.let { body ->
                item { Gap(4.dp); Text("Original SMS", style = MaterialTheme.typography.titleSmall, color = t.ink) }
                item { Text(body, style = MaterialTheme.typography.bodySmall, color = t.ink2) }
            }
            onNotSpend?.let { hide ->
                item { TextButton(onClick = hide, modifier = Modifier.fillMaxWidth()) { Text("Not a spend (offer or spam)", color = t.warn) } }
            }
            onReport?.let { report ->
                if (!reporting) item { TextButton(onClick = { reporting = true }, modifier = Modifier.fillMaxWidth()) { Text("Report a mistake", color = t.ink2) } }
                else item {
                    Text("What's wrong? Your totals don't change.", style = MaterialTheme.typography.bodyLarge, color = t.ink2)
                    Gap(6.dp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.girish.expensetracker.data.Issues.REASONS.forEach { r ->
                            FilterChip(false, { report(r) }, { Text(r) }, colors = chipColors(), border = chipBorder(false))
                        }
                    }
                }
            }
            row.manualId?.let { id ->
                // Destructive action kept apart from everything else on the sheet.
                item { Gap(24.dp) }
                item {
                    OutlinedButton(
                        onClick = { onDeleteCash(id) }, shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(8.dp))
                        Text("Delete this cash entry", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AddCashSheet(
    onDismiss: () -> Unit,
    /** A foreign-currency card charge: entered in rupees on the day it was charged, no Today/Yesterday choice. */
    foreign: com.girish.expensetracker.core.Unusual? = null,
    tagsFor: (LocalDate) -> List<String> = { emptyList() },
    familyNames: List<String> = emptyList(),
    onSave: (LocalDate, Long, String, String, String) -> Unit,
) {
    val t = LocalTones.current
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf(foreign?.title?.removePrefix("Foreign charge: ")?.let { "Foreign charge $it" } ?: "") }
    var category by remember { mutableStateOf(if (foreign != null) "Shopping" else "Food") }
    var day by remember { mutableStateOf(foreign?.day ?: LocalDate.now()) }
    var tag by remember { mutableStateOf("") }
    val paise = amount.toBigDecimalOrNull()?.movePointRight(2)?.toLong()
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = t.accent, unfocusedBorderColor = t.edge, focusedLabelColor = t.accent, unfocusedLabelColor = t.ink2,
        focusedTextColor = t.ink, unfocusedTextColor = t.ink, cursorColor = t.accent,
    )

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(if (foreign != null) "Foreign charge in ₹" else "Cash spend", style = MaterialTheme.typography.headlineSmall, color = t.ink) }
            if (foreign != null) item {
                Text("Enter what it cost in rupees (from the bank app or statement). It counts as spend on ${foreign.day}.",
                    style = MaterialTheme.typography.bodySmall, color = t.ink2)
            }
            item {
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("Amount in ₹") }, singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors,
                    shape = RoundedCornerShape(10.dp),
                    isError = amount.isNotEmpty() && (paise == null || paise <= 0),
                    supportingText = { if (amount.isNotEmpty() && (paise == null || paise <= 0)) Text("Enter an amount like 120 or 45.50") },
                )
            }
            item {
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("What for (optional)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), colors = fieldColors, shape = RoundedCornerShape(10.dp))
            }
            if (foreign == null) item { DayField(day) { day = it } }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CATEGORIES.forEach { c -> FilterChip(category == c, { category = c }, { Text(c) }, colors = chipColors(), border = chipBorder(category == c)) }
                }
            }
            if (foreign == null) item { if (category == SpendView.FOR_FAMILY) FamilyPicker(familyNames, null) { tag = it.orEmpty() } else TagPicker(tagsFor(day), tag) { tag = it } }
            item {
                PrimaryButton(
                    if (foreign != null) "Add in ₹" else "Add cash spend",
                    { onSave(day, paise!!, note.ifBlank { "Cash" }, category, tag) },
                    enabled = paise != null && paise > 0,
                )
            }
        }
    }
}
