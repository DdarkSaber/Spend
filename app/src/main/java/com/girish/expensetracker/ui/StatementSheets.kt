@file:OptIn(ExperimentalMaterial3Api::class)

package com.girish.expensetracker.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.core.OtpAttempt
import com.girish.expensetracker.core.Source
import com.girish.expensetracker.core.SourceType
import com.girish.expensetracker.core.StatementCsv
import com.girish.expensetracker.core.StatementText
import com.girish.expensetracker.data.PdfText
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Opens a picked or shared statement: a PDF (asking for its password when it has one) or a CSV. The password goes
 * straight to Android's PDF reader and is wiped after; nothing of it is saved.
 */
internal fun openStatementFile(ctl: AppController, uri: Uri, password: CharArray? = null) {
    val resolver = ctl.context.contentResolver
    // Looked up on the loading thread; the result handler reuses it (the password sheet shows which PDF it is for).
    val name by lazy {
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull().orEmpty()
    }
    ctl.load({
        val type = runCatching { resolver.getType(uri) }.getOrNull().orEmpty()
        if (type == "application/pdf" || name.endsWith(".pdf", true)) PdfText.read(ctl.context, uri, password).also { r ->
            // The text Android read, for the next debug bundle: a statement layout that isn't read right can be fixed.
            if (r is PdfText.Result.Text) com.girish.expensetracker.data.DebugBundle.keepStatementText(ctl.context, name, r.lines)
        }
        else runCatching { resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() } }.getOrNull()
    }) { r ->
        when (r) {
            is PdfText.Result.Text -> {
                val parsed = StatementText.parse(r.lines, name)
                if (parsed.rows.isEmpty()) ctl.say("No transactions found in that PDF. Is it a scanned copy? Only bank e-statements can be read.")
                else ctl.sheet = Sheet.ImportPdf(parsed, name)
            }
            PdfText.Result.NeedsPassword -> ctl.sheet = Sheet.StatementPassword(uri, wrong = false, name = name)
            PdfText.Result.WrongPassword -> ctl.sheet = Sheet.StatementPassword(uri, wrong = true, name = name)
            PdfText.Result.TooOld -> ctl.say("Reading PDFs needs Android 15 or newer. Download the statement as CSV instead.")
            is PdfText.Result.Failed -> ctl.say("Couldn't read that PDF: ${r.message}")
            is String -> {
                if (com.girish.expensetracker.core.SpendExport.isExport(r)) { ctl.act { restoreExport(r) }; return@load }
                if (ctl.repo.isFiling(r)) { ctl.act { applyFiling(r) }; return@load }
                val csv = runCatching { StatementCsv.parse(r) }.getOrNull()
                when {
                    csv == null -> ctl.say("Couldn't read that file")
                    csv.problem != null -> ctl.say(csv.problem)
                    // Saved bank messages (a Truecaller or SMS export) are not a statement: their payments are already in.
                    csv.rows.count { smsLike.containsMatchIn(it.description) } * 2 > csv.rows.size ->
                        ctl.say("$name holds bank messages, not a statement. Use More → Import history file for message exports.")
                    else -> ctl.sheet = Sheet.ImportCsv(csv)
                }
            }
            else -> ctl.say("Couldn't read that file")
        }
        // A file that opened no sheet (unreadable, nothing in it): on to the next one picked.
        if (ctl.sheet !is Sheet.ImportPdf && ctl.sheet !is Sheet.ImportCsv && ctl.sheet !is Sheet.StatementPassword) nextStatement(ctl)
    }
}

private val smsLike = Regex("^dear |\\b(?:a/c|acct|card)\\b.*\\b(?:debited|credited|spent)\\b|\\bavl bal\\b", RegexOption.IGNORE_CASE)

/** Opens the next statement picked together with this one, if any. */
internal fun nextStatement(ctl: AppController) {
    ctl.statementQueue.removeFirstOrNull()?.let { openStatementFile(ctl, it) }
}

/** The statement's password, typed for this one import. */
@Composable
internal fun StatementPasswordSheet(wrong: Boolean, fileName: String, onDismiss: () -> Unit, onDone: (CharArray) -> Unit) {
    val t = LocalTones.current
    var pw by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Statement password", style = MaterialTheme.typography.headlineSmall, color = t.ink)
            if (fileName.isNotBlank()) Text(fileName, style = MaterialTheme.typography.titleMedium, color = t.ink)
            Text(
                "Used once to open this PDF, then forgotten. Spend never saves it, and keeps only the transactions it reads.",
                style = MaterialTheme.typography.bodyMedium, color = t.ink2,
            )
            if (wrong) Text("That password didn't open it. Try again.", style = MaterialTheme.typography.bodyMedium, color = t.warn)
            OutlinedTextField(
                pw, { pw = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), colors = fieldColors(), shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(), isError = wrong,
            )
            PrimaryButton("Open statement", { onDone(pw.toCharArray()); pw = "" }, enabled = pw.isNotEmpty())
        }
    }
}

private val dmy = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** What was read from a statement PDF, whether it adds up, and which account or card it goes under. */
@Composable
internal fun ImportStatementSheet(p: StatementText.Parsed, sources: List<Source>, waiting: Int, fileName: String = "", onDismiss: () -> Unit, onImport: (Source) -> Unit) {
    val t = LocalTones.current
    // The account or card the statement names, when the owner tracks it; else the first of that bank and type.
    val guess = sources.firstOrNull { it.bank == p.bank && it.type == p.type && it.last4 == p.last4 }
        ?: sources.firstOrNull { p.last4 != null && it.type == p.type && it.last4 == p.last4 }
        ?: sources.firstOrNull { it.bank == p.bank && it.type == p.type }
    var chosen by remember { mutableStateOf(guess) }
    var anyway by remember { mutableStateOf(false) }
    val debits = p.rows.filter { it.debit }
    val credits = p.rows.filter { !it.debit }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Import statement", style = MaterialTheme.typography.headlineSmall, color = t.ink)
            Text(
                listOfNotNull(
                    p.bank?.let { "$it ${if (p.type == SourceType.CARD) "card" else "account"}" + (p.last4?.let { d -> " ··$d" } ?: "") },
                    if (p.from != null && p.to != null) "${p.from.format(dmy)} – ${p.to.format(dmy)}" else null,
                ).joinToString(" · ").ifEmpty { "Bank not recognised" },
                style = MaterialTheme.typography.bodyMedium, color = t.ink2,
            )
            Panel(padding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
                Text("${count(debits.size, "payment")} out · ${rupees(debits.sumOf { it.amountPaise })}", style = MaterialTheme.typography.bodyMedium, color = t.ink)
                Text("${count(credits.size, "payment")} in · ${rupees(credits.sumOf { it.amountPaise })}", style = MaterialTheme.typography.bodyMedium, color = t.ink)
                if (p.unread > 0) Text("${count(p.unread, "dated line")} not read (no amount, or not a transaction).", style = MaterialTheme.typography.bodySmall, color = t.ink2)
            }
            when (val c = p.check) {
                is StatementText.Check.Balanced -> Text("Adds up. ${c.note}", style = MaterialTheme.typography.bodyMedium, color = t.accent)
                is StatementText.Check.Off -> Text(
                    "Doesn't add up, so it isn't imported: ${c.note}" + (if (c.diffPaise != 0L) " Off by ${rupeesExact(kotlin.math.abs(c.diffPaise))}." else "") +
                        " This bank's layout needs a fix in the app; nothing was changed.",
                    style = MaterialTheme.typography.bodyMedium, color = t.warn,
                )
                is StatementText.Check.Unchecked -> {
                    Text("Couldn't be checked: ${c.note}", style = MaterialTheme.typography.bodyMedium, color = t.warn)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(anyway, { anyway = it })
                        Text("The totals above match my statement", style = MaterialTheme.typography.bodyMedium, color = t.ink)
                    }
                }
            }
            // Several files picked together: say which one this is.
            if (fileName.isNotBlank()) Text(fileName, style = MaterialTheme.typography.titleMedium, color = t.ink)
            if (waiting > 0) Text("${count(waiting, "more statement")} after this one. Close to skip this one.", style = MaterialTheme.typography.bodyMedium, color = t.ink2)
            Text("Which account or card is it?", style = MaterialTheme.typography.titleSmall, color = t.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sources.forEach { s -> FilterChip(chosen == s, { chosen = s }, { Text(sourceLabel(s)) }, colors = chipColors(), border = chipBorder(chosen == s)) }
            }
            Text("Payments your alerts already have are matched, not counted twice.", style = MaterialTheme.typography.bodySmall, color = t.ink2)
            val ok = chosen != null && p.rows.isNotEmpty() && when (p.check) {
                is StatementText.Check.Balanced -> true
                is StatementText.Check.Unchecked -> anyway
                is StatementText.Check.Off -> false
            }
            PrimaryButton("Import ${count(p.rows.size, "transaction")}", { chosen?.let(onImport) }, enabled = ok)
        }
    }
}

/** A card OTP with no spend alert: did the payment go through? */
@Composable
internal fun OtpMissedSheet(a: OtpAttempt, onDismiss: () -> Unit, onAnswer: (Boolean) -> Unit) {
    val t = LocalTones.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${rupeesExact(a.amountPaise)} at ${a.merchant}", style = MaterialTheme.typography.headlineSmall, color = t.ink)
            Text(
                "${a.bank} card ··${a.last4} · ${a.at.format(DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH))}. " +
                    "The bank sent an OTP for this, but no spend alert came by SMS, Truecaller or email.",
                style = MaterialTheme.typography.bodyMedium, color = t.ink2,
            )
            PrimaryButton("It went through: add it", { onAnswer(true) })
            TextButton(onClick = { onAnswer(false) }, modifier = Modifier.fillMaxWidth()) { Text("It didn't go through", color = t.ink2) }
        }
    }
}


/** More → Imported statements: each import with its account, rows and dates, and Remove for a wrong one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImportsSheet(ctl: AppController, snap: com.girish.expensetracker.data.Snapshot, onDismiss: () -> Unit) {
    val t = LocalTones.current
    val list = remember(snap) { ctl.repo.imports() }
    var confirm by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Imported statements", style = MaterialTheme.typography.headlineSmall, color = t.ink)
                Text("Removing one takes its rows out; payments your alerts already had stay.", style = MaterialTheme.typography.bodyMedium, color = t.ink2)
            }
            if (list.isEmpty()) item { Text("No imports yet.", style = MaterialTheme.typography.bodyLarge, color = t.ink2) }
            list.forEach { b ->
                item(key = b.batch + b.source) {
                    Panel {
                        Text(sourceLabel(b.source), style = MaterialTheme.typography.titleMedium, color = t.ink)
                        Text("${count(b.rows, "row")} · ${b.from.format(dmy)} – ${b.to.format(dmy)}", style = MaterialTheme.typography.bodyLarge, color = t.ink2)
                        val stamp = b.batch.removePrefix("import:").toLongOrNull()?.let {
                            java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().format(DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH))
                        }
                        if (stamp != null) Text("Imported $stamp", style = MaterialTheme.typography.bodyMedium, color = t.ink2)
                        val key = b.batch + b.source
                        if (confirm == key) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton({ confirm = null }) { Text("Keep it") }
                            TextButton({ ctl.act(closeSheet = false) { "Removed ${count(removeImport(b), "row")} from ${sourceLabel(b.source)}" }; confirm = null }) { Text("Yes, remove", color = t.warn) }
                        } else TextButton({ confirm = key }) { Text("Remove", color = t.warn) }
                    }
                }
            }
        }
    }
}
