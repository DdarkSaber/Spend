@file:OptIn(ExperimentalMaterial3Api::class)

package com.girish.expensetracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.core.Ledger
import com.girish.expensetracker.data.AutoBackup
import com.girish.expensetracker.data.Snapshot
import com.girish.expensetracker.data.StatementRow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Draws whichever [Sheet] is open and turns its result into one controller action. */
@Composable
internal fun SheetHost(ctl: AppController, snap: Snapshot, pickers: Pickers) {
    val close = { ctl.sheet = null }
    // After "Who was it to?", the payment opens again as it now reads, ready to be filed.
    androidx.compose.runtime.LaunchedEffect(snap) {
        val id = ctl.reopenId ?: return@LaunchedEffect
        snap.rows.firstOrNull { (it.smsId ?: it.stmtId?.let { s -> -s }) == id }?.let { r ->
            ctl.reopenId = null; ctl.sheet = Sheet.Payment(r)
        }
    }
    when (val sheet = ctl.sheet) {
        null -> Unit

        is Sheet.Payment -> {
            val row = sheet.row
            RowSheet(
                row = row, onDismiss = close,
                onRetag = { type, category, onlyThis ->
                    val payee = row.txn.parsed.counterparty.orEmpty()
                    ctl.act {
                        if (onlyThis) overrideRow(row, category, type) else retag(payee, type, category)
                        if (onlyThis) "This payment is now ${categoryLabel(category)}" else "Every payment to “$payee” is now ${categoryLabel(category)}"
                    }
                },
                onDeleteCash = { id -> ctl.act { store.deleteManual(id); "Cash entry deleted" } },
                onSplit = { ctl.sheet = Sheet.Split(row) },
                onNotSpend = if (row.smsId != null || row.stmtId != null) ({ ctl.sheet = null; ctl.act { markNotSpendRow(row); "Hidden. Undo in More → Hidden payments" } }) else null,
                onPaidForFriend = { ctl.sheet = Sheet.Split(row, payAll = true) },
                onNameDebit = if ((row.smsId != null || row.stmtId != null) && row.txn.parsed.direction == com.girish.expensetracker.core.Direction.DEBIT &&
                    row.txn.parsed.source.type == com.girish.expensetracker.core.SourceType.ACCOUNT && row.txn.category != "Card bill" &&
                    (com.girish.expensetracker.core.Unnamed.isUnnamed(row.txn) || row.txn.parsed.template == com.girish.expensetracker.core.Template.HDFC_IMPS_SENT ||
                        (row.smsId ?: row.stmtId?.let { -it }) in ctl.repo.debitPersons())) ({ ctl.sheet = Sheet.NameDebit(row) }) else null,
                onAssignCredit = if ((row.smsId != null || row.stmtId != null) && row.txn.parsed.direction == com.girish.expensetracker.core.Direction.CREDIT &&
                    row.txn.kind in setOf(com.girish.expensetracker.core.Kind.PERSON_CREDIT, com.girish.expensetracker.core.Kind.REPAID, com.girish.expensetracker.core.Kind.INCOME)) ({ ctl.sheet = Sheet.AssignCredit(row) }) else null,
                onShop = if (com.girish.expensetracker.core.Shops.isShopPayment(row.txn)) ({ ctl.sheet = null; ctl.page = Page.Shop(com.girish.expensetracker.core.Shops.keyOf(snap.txns, row.txn.parsed.counterparty!!)) }) else null,
                tag = snap.tagOf(row), knownTags = (snap.tags.values + snap.trips.map { it.name }).distinct().sorted(),
                onTag = { tag -> ctl.act(closeSheet = false) { setTag(row, tag); if (tag.isBlank()) "Tag removed" else "Tagged “${tag.trim()}”" } },
                onReport = { reason ->
                    ctl.act {
                        if (com.girish.expensetracker.data.Issues.report(ctl.context, row, reason)) "Reported: $reason. It goes with the next debug bundle"
                        else "Couldn't save the report"
                    }
                },
            )
        }

        is Sheet.TheyPaid -> {
            val all = people(snap)
            TheyPaidSheet(all, all.firstOrNull { it.key == sheet.personKey }, onDismiss = close) { day, paise, name, label, category, note ->
                ctl.act { addTheyPaid(day, paise, name, label, category, note); "Added ${rupees(paise)} · you owe $name" }
            }
        }

        is Sheet.AssignCredit -> AssignCreditSheet(sheet.row, people(snap), assigned = (sheet.row.smsId ?: sheet.row.stmtId?.let { -it })?.let { it in ctl.repo.creditPersons() } == true, onDismiss = close) { p ->
            // A statement credit is kept under minus its row id.
            val id = sheet.row.smsId ?: sheet.row.stmtId?.let { -it } ?: return@AssignCreditSheet
            ctl.act { assignCredit(id, p?.labels?.firstOrNull()); if (p == null) "Back to the bank's payer name" else "Put under ${p.name}" }
        }

        is Sheet.NameDebit -> {
            val id = sheet.row.smsId ?: sheet.row.stmtId?.let { -it }
            NameDebitSheet(sheet.row, people(snap), named = id != null && id in ctl.repo.debitPersons(), onDismiss = close) { name ->
                // Back on the payment once it reads under the new name, so it can be filed (Family, Lent, Transfer...).
                ctl.reopenId = id
                ctl.act { nameDebit(sheet.row, name); if (name == null) "Back to what the bank printed" else "Sent to $name" }
            }
        }

        Sheet.Transfers -> TransfersSheet(snap.transferPairs, onDismiss = close) { p -> ctl.act { notTransfer(p); "Undone: both count as they read again" } }

        Sheet.Hidden -> HiddenSheet(snap.hidden, onDismiss = close) { id -> ctl.act { restoreNotSpend(id); "Restored" } }

        Sheet.PayeeReview -> PayeeReviewSheet(snap.payeeReview, onDismiss = close) { shops, persons ->
            ctl.act { answerPayees(shops, persons); "Saved: ${count(shops.size, "shop")}, ${count(persons.size, "person")}" }
        }

        is Sheet.Split -> SplitSheet(
            row = sheet.row, people = people(snap), groups = snap.plan.groups, payAll = sheet.payAll,
            pickedContact = pickers.contactName(), onPickContact = pickers.pickContact, onContactUsed = pickers.contactUsed,
            onDismiss = close,
            onSave = { shares ->
                ctl.act {
                    setSplit(sheet.row, shares)
                    if (shares.isEmpty()) "Split removed" else "Split with ${shares.joinToString { it.name }} · your share ${rupees(sheet.row.txn.amountPaise - shares.sumOf { it.sharePaise })}"
                }
            },
        )

        is Sheet.CardSettings -> {
            val h = sheet.card
            val bank = h.card.bank
            // This group's id (null for a single card, or a new group); cards in the bank's other groups aren't offered.
            val group = snap.cardGroups.firstOrNull { h.isGroup && it.anchor == h.card }
            val elsewhere = snap.cardGroups.filter { it.bank == bank && it != group }.flatMap { it.cards }.toSet()
            val sameBank = snap.trackedCards.filter { it.bank == bank && it !in elsewhere }
            val ownLimits = sameBank.mapNotNull { c -> snap.plan.cardLimits[com.girish.expensetracker.data.sourceKey(c)]?.let { c to it } }.toMap()
            CardSettingsSheet(h, sameBank, ownLimits, groupName = group?.name, preselect = sheet.preselect, onDismiss = close) { s ->
                // Undo puts an ungrouped group back as it was.
                ctl.act(undo = if (group != null && s.cards.size < 2) ({ restoreCardGroup(group) }) else null) {
                    if (s.cards.size >= 2) {
                        val id = saveCardGroup(group?.id, bank, s.cards, s.sharedLimit, s.name)!!
                        val anchor = com.girish.expensetracker.core.Source(bank, id, com.girish.expensetracker.core.SourceType.CARD)
                        if (s.sharedLimit) setCardLimit(anchor, s.limitPaise) else s.cardLimits.forEach { (c, v) -> setCardLimit(c, v) }
                        setStatementDay(anchor, s.statementDay)
                        "Grouped ${s.cards.size} $bank cards"
                    } else if (group != null) {
                        // The group's shared limit isn't this one card's limit: each card keeps its own settings.
                        saveCardGroup(group.id, bank, emptyList(), true)
                        "Ungrouped $bank cards"
                    } else {
                        val card = s.cards.single()
                        setCardLimit(card, s.limitPaise); setStatementDay(card, s.statementDay)
                        "Saved ${sourceLabel(card)}"
                    }
                }
            }
        }

        Sheet.Budgets -> BudgetSheet(snap.plan, used = Ledger.byCategory(snap.txns, snap.today).filterValues { it > 0 }.keys.sorted(), onDismiss = close) { total, perCat ->
            ctl.act { setBudget(null, total); perCat.forEach { (c, v) -> setBudget(c, v) }; "Budgets saved" }
        }

        is Sheet.Password -> PasswordSheet(restoring = sheet.purpose == Sheet.Password.Purpose.RESTORE, onDismiss = close) { pw ->
            ctl.sheet = null
            when (sheet.purpose) {
                Sheet.Password.Purpose.SAVE -> pickers.saveBackup(pw)
                Sheet.Password.Purpose.RESTORE -> pickers.restoreBackup(pw)
                Sheet.Password.Purpose.AUTO -> pickers.startAutoBackup(pw)
            }
        }

        Sheet.Imports -> ImportsSheet(ctl, snap, onDismiss = close)
        Sheet.AlertApps -> AlertAppsSheet(
            ctl.repo.alertApps(), com.girish.expensetracker.notify.AlertListener.accessGranted(ctl.context), onDismiss = close,
        ) { apps -> ctl.act { setAlertApps(apps); null } }

        is Sheet.SourceSettings -> SourceSheet(snap, sheet.source, onDismiss = close) { meta ->
            ctl.act { saveSourceMeta(meta); "Saved ${sourceLabel(meta.source)}" }
        }

        is Sheet.OlderSources -> OlderSourcesSheet(snap, sheet.result, onDismiss = close) { keep, drop, oneAccount, separate ->
            ctl.act {
                keepOlderSources(keep, drop)
                oneAccount.forEach { g -> saveCardGroup(null, g.bank, g.cards, true) }
                separate.forEach { declineCardGroup(it) }
                listOfNotNull(
                    if (keep.isNotEmpty()) "Kept ${count(keep.size, "older card")}" else null,
                    if (drop.isNotEmpty()) "ignored ${drop.size}" else null,
                    if (oneAccount.isNotEmpty()) "grouped ${oneAccount.joinToString { it.bank }} cards" else null,
                ).joinToString(", ").ifEmpty { "Done" }
            }
        }

        is Sheet.ImportCsv -> {
            val sources = snap.owner?.tracked?.filter { it.last4 != "*" }?.sortedBy { sourceLabel(it) }.orEmpty()
            ImportSheet(sheet.result.rows.size, sheet.result.skipped, sources, onDismiss = { close(); nextStatement(ctl) }) { src ->
                ctl.act(then = { nextStatement(ctl) }) {
                    val rows = sheet.result.rows
                    val added = importStatement(src, rows, rows.minOfOrNull { it.day }, rows.maxOfOrNull { it.day })
                    "Imported ${count(added, "new row")} into ${sourceLabel(src)}"
                }
            }
        }

        is Sheet.StatementPassword -> StatementPasswordSheet(sheet.wrong, sheet.name, onDismiss = { close(); nextStatement(ctl) }) { pw ->
            ctl.sheet = null
            openStatementFile(ctl, sheet.uri, pw)
        }

        is Sheet.ImportPdf -> {
            val p = sheet.parsed
            val sources = snap.owner?.tracked?.filter { it.last4 != "*" && it.last4 != com.girish.expensetracker.core.UNASSIGNED }?.sortedBy { sourceLabel(it) }.orEmpty()
            ImportStatementSheet(p, sources, ctl.statementQueue.size, sheet.name, onDismiss = { close(); nextStatement(ctl) }) { src ->
                ctl.act(then = { nextStatement(ctl) }) {
                    // The bill's total is kept only when the rows proved it (balanced): it then sets the card's dues.
                    val balanced = p.check is com.girish.expensetracker.core.StatementText.Check.Balanced
                    val added = importStatement(src, p.rows, p.from, p.to, p.totalDuePaise.takeIf { balanced }, p.dueDate)
                    "Imported ${count(added, "new row")} into ${sourceLabel(src)}. Payments your alerts already had were matched."
                }
            }
        }

        is Sheet.OtpMissed -> OtpMissedSheet(sheet.attempt, onDismiss = close) { yes ->
            ctl.act { answerOtp(sheet.attempt, yes); if (yes) "Added ${rupees(sheet.attempt.amountPaise)} at ${sheet.attempt.merchant}" else "OK, left out" }
        }

        Sheet.Owner -> snap.owner?.let { owner ->
            OwnerSheet(owner = owner, loadSources = { ctl.repo.detectedSources() }, onDismiss = close) { keep, offered, name, day ->
                ctl.act { saveOwner(keep, offered, name, day); "Saved. Totals now use ${keep.size} accounts and cards." }
            }
        }

        Sheet.Cash -> AddCashSheet(onDismiss = close) { day, paise, note, category ->
            ctl.act { store.addManual(day, paise, note, category); "Added ${rupees(paise)} cash · $category" }
        }

        is Sheet.Foreign -> AddCashSheet(onDismiss = close, foreign = sheet.charge) { day, paise, note, category ->
            ctl.act { store.addManual(day, paise, note, category); foreignEntered(sheet.charge.key); "Added ${rupees(paise)} · $category" }
        }

        Sheet.NewTrip -> NewTripSheet(onDismiss = close) { name, start, end ->
            ctl.act { store.addTrip(name, start, end); "Added $name" }
        }

        Sheet.Streak -> StreakSheet(snap.streak, custom = snap.plan.streakLimit != null, onDismiss = close) { limit ->
            ctl.act { setStreakLimit(limit); if (limit == null) "Back to the suggested limit" else "Daily limit set to ${plainRupees(limit)}" }
        }

        is Sheet.Group -> GroupSheet(
            sheet.group, people(snap), onDismiss = close,
            onSave = { g -> ctl.act { saveGroup(g, replacing = sheet.group?.name); "Saved ${g.name}" } },
            onDelete = { sheet.group?.let { g -> ctl.act { deleteGroup(g.name); "Deleted ${g.name}" } } },
        )

        is Sheet.Teach -> TeachSheet(sheet.sms, onDismiss = close) { layout ->
            ctl.act { teach(layout); "Learned. SMS like this are read from now on." }
        }

        Sheet.AutoBackup -> AutoBackupSheet(
            state = AutoBackup.state(ctl.context), onDismiss = close,
            onNow = { ctl.act { AutoBackup.runNow(ctl.context, store); AutoBackup.state(ctl.context).lastError?.let { "Backup failed: $it" } ?: "Backed up" } },
            onOff = { AutoBackup.disable(ctl.context); ctl.sheet = null; ctl.say("Automatic backup off"); ctl.reload() },
        )
    }
}

private val whenFormat = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH)

/** Status of the weekly backup, with "back up now" and "turn off". */
@Composable
private fun AutoBackupSheet(state: AutoBackup.State, onDismiss: () -> Unit, onNow: () -> Unit, onOff: () -> Unit) {
    val t = LocalTones.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Automatic backup", style = MaterialTheme.typography.headlineSmall, color = t.ink)
            Text(
                "Every week an encrypted copy is saved to the file you picked (Google Drive uploads it). " +
                    "Last backup: " + (if (state.lastMillis > 0) Instant.ofEpochMilli(state.lastMillis).atZone(ZoneId.systemDefault()).format(whenFormat) else "never") + ".",
                style = MaterialTheme.typography.bodyMedium, color = t.ink2,
            )
            state.lastError?.let { Text("Last attempt failed: $it", style = MaterialTheme.typography.bodySmall, color = t.warn) }
            PrimaryButton("Back up now", onNow)
            TextButton(onClick = onOff, modifier = Modifier.fillMaxWidth()) { Text("Turn off", color = t.warn) }
        }
    }
}
