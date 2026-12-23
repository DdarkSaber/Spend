package com.girish.expensetracker.ui

import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.core.Kind
import com.girish.expensetracker.core.Source
import com.girish.expensetracker.data.AutoBackup
import com.girish.expensetracker.data.PhoneBackup
import com.girish.expensetracker.data.Row
import com.girish.expensetracker.data.Snapshot
import com.girish.expensetracker.data.UnparsedSms

/** Everything the More screen can trigger. Kept together so the screen only lays out rows. */
internal class MoreActions(
    val reviewSetup: () -> Unit,
    val addCash: () -> Unit,
    val importSms: () -> Unit,
    val importStatement: () -> Unit,
    val importHistory: () -> Unit,
    val sources: () -> Unit,
    val exportCsv: () -> Unit,
    val budgets: () -> Unit,
    val trips: () -> Unit,
    val restore: () -> Unit,
    val autoBackup: () -> Unit,
    val track: (Source) -> Unit,
    val teach: (UnparsedSms) -> Unit,
    val battery: () -> Unit,
    val streak: () -> Unit,
    val year: () -> Unit,
    val editCardGroup: (com.girish.expensetracker.core.CardHealth) -> Unit = {},
    val askCardGroupsAgain: (String) -> Unit = {},
    val alertApps: () -> Unit = {},
    val imports: () -> Unit = {},
    val debugBundle: () -> Unit = {},
    val matchContacts: () -> Unit = {},
    val hidden: () -> Unit = {},
    val hiddenCount: Int = 0,
    val transfers: () -> Unit = {},
    val transferCount: Int = 0,
)

/** Switches and their current values. */
internal class MoreSettings(
    val theme: String,
    val onTheme: (String) -> Unit,
    val lockOn: Boolean,
    val onLock: (Boolean) -> Unit,
    val digestOn: Boolean,
    val onDigest: (Boolean) -> Unit,
    val autoBackup: AutoBackup.State,
    val weekOn: Boolean = true,
    val onWeek: (Boolean) -> Unit = {},
    val alerts: String = "",
    val auditOn: Boolean = false,
    val onAudit: (Boolean) -> Unit = {},
    val screenshotsOn: Boolean = false,
    val onScreenshots: (Boolean) -> Unit = {},
)

@Composable
internal fun MoreScreen(snap: Snapshot, setup: Setup, isNew: (Row) -> Boolean, onRow: (Row) -> Unit, actions: MoreActions, settings: MoreSettings) {
    val t = LocalTones.current
    val unsorted = androidx.compose.runtime.remember(snap) { snap.rows.filter { it.txn.kind == Kind.SPEND && it.txn.category == "Uncategorised" }.sortedByDescending { it.txn.receivedAt } }
    val moneyIn = androidx.compose.runtime.remember(snap) { snap.rows.filter { it.txn.kind == Kind.INCOME }.sortedByDescending { it.txn.receivedAt } }
    val groups = snap.cards.filter { it.isGroup }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ScreenTitle("More") }

        item {
            Section("Your money") {
                Action(Icons.Outlined.CreditCard, "Accounts, name & salary day", "Found in your SMS", actions.reviewSetup)
                Hairline()
                Action(Icons.Outlined.AccountBalance, "Cards and accounts", "Active, past and ignored", actions.sources)
                Hairline()
                Action(Icons.Outlined.Contacts, "Match with contacts", "Use the names you saved", actions.matchContacts)
                Hairline()
                Action(Icons.Outlined.Savings, "Budgets", "Monthly and per category", actions.budgets)
                Hairline()
                Action(Icons.Outlined.Flight, "Trips", (snap.trips.size + snap.tagTrips.size).let { if (it == 0) "Spend for a trip, apart from normal months" else count(it, "trip") }, actions.trips)
                Hairline()
                Action(Icons.Outlined.Payments, "Add a cash spend", "For a payment that sends no SMS", actions.addCash)
            }
        }

        item {
            Section("Safety") {
                Toggle(Icons.Outlined.Lock, "App lock", "Fingerprint, face or PIN", settings.lockOn, settings.onLock)
                if (settings.lockOn) {
                    Hairline()
                    Toggle(Icons.Outlined.Screenshot, "Allow screenshots", "And screen recording", settings.screenshotsOn, settings.onScreenshots)
                }
                Hairline()
                val auto = settings.autoBackup
                val phone = PhoneBackup.state(androidx.compose.ui.platform.LocalContext.current)
                Action(
                    Icons.Outlined.CloudUpload, "Automatic backup",
                    when {
                        phone.stuck -> "Not saving: tap to see why"
                        auto.on && auto.lastError != null -> "File copy failed: tap to check"
                        phone.on -> "In your phone's Google backup"
                        auto.on -> "Every night, to a file"
                        else -> "Off"
                    },
                    actions.autoBackup,
                    trailing = if (phone.on || auto.on) ({ Tag(if (phone.stuck || auto.lastError != null) "check" else "on") }) else null,
                )
                Hairline()
                Action(Icons.Outlined.Restore, "Restore a backup", "Replaces what's in the app now", actions.restore)
            }
        }

        item {
            Section("Insights") {
                Action(
                    Icons.Outlined.LocalFireDepartment, "Low-spend streak",
                    "${count(snap.streak.current, "day")} under ${rupees(snap.streak.limitPaise)} a day · best ${snap.streak.best}",
                    actions.streak,
                )
                Hairline()
                Action(Icons.Outlined.EmojiEvents, "Your year", "Every year in one page", actions.year)
            }
        }

        item {
            Section("Alerts from other apps") {
                Action(Icons.Outlined.NotificationsActive, "Alert apps", settings.alerts, actions.alertApps)
                Hairline()
                Toggle(Icons.AutoMirrored.Outlined.ReceiptLong, "Audit log", "For bug reports", settings.auditOn, settings.onAudit)
                Hairline()
                Action(Icons.Outlined.BugReport, "Export debug bundle", "For bug reports · not encrypted", actions.debugBundle)
                if (actions.transferCount > 0) {
                    Hairline()
                    Action(Icons.Outlined.AccountBalance, "Transfers found", "${actions.transferCount} between your accounts", actions.transfers)
                }
                if (actions.hiddenCount > 0) {
                    Hairline()
                    Action(Icons.Outlined.BugReport, "Hidden payments", "${actions.hiddenCount} marked not a spend", actions.hidden)
                }
            }
        }

        item {
            Section("Notifications") {
                Toggle(Icons.Outlined.NotificationsNone, "Evening summary", "Quiet, at 9 pm", settings.digestOn, settings.onDigest)
                Hairline()
                Toggle(Icons.Outlined.NotificationsNone, "Weekly recap", "Quiet, on Sunday at 9 pm", settings.weekOn, settings.onWeek)
                if (!setup.batteryUnrestricted) {
                    Hairline()
                    Action(Icons.Outlined.Bolt, "Allow running in background", "Keeps the notification on", actions.battery)
                }
            }
        }

        item {
            Section("Data") {
                Action(Icons.Outlined.Sms, "Import SMS history", "Re-reads your whole SMS inbox", actions.importSms)
                Hairline()
                Action(Icons.Outlined.History, "Import history file", "One-time history export (.jsonl)", actions.importHistory)
                Hairline()
                Action(Icons.Outlined.UploadFile, "Import bank statement", "PDF or CSV", actions.importStatement)
                Hairline()
                Action(Icons.Outlined.History, "Imported statements", "Check or remove one", actions.imports)
                Hairline()
                Action(Icons.Outlined.FileDownload, "Export CSV", "To Downloads · not encrypted", actions.exportCsv)
            }
        }

        item {
            Panel {
                PanelHeader("Appearance")
                ThemePicker(settings.theme, settings.onTheme)
            }
        }

        // Card groups: change or split a group, or turn a "no" to grouping back on.
        if (groups.isNotEmpty() || snap.cardGroupsOff.isNotEmpty()) item(key = "card-groups") {
            Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp)) {
                PanelHeader("Card groups", "${groups.size}")
                groups.forEachIndexed { k, h ->
                    if (k > 0) Hairline()
                    ListRow(
                        h.title ?: sourceLabel(h.card),
                        h.members.joinToString(" · ") { it.card.last4 } + if (h.sharedLimit) " · one shared limit" else " · own limits",
                        leading = { BankMark(h.card, 36.dp) },
                        trailing = { Text("Edit", color = t.accent) },
                        onClick = { actions.editCardGroup(h) },
                    )
                }
                snap.cardGroupsOff.forEachIndexed { k, bank ->
                    if (k > 0 || groups.isNotEmpty()) Hairline()
                    ListRow(
                        "$bank cards", "You said they're not on one statement",
                        trailing = { TextButton(onClick = { actions.askCardGroupsAgain(bank) }) { Text("Ask again", color = t.accent) } },
                    )
                }
            }
        }

        // Things that need a look: shown only when there is something in them.
        if (snap.newSources.isNotEmpty()) item {
            Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp)) {
                PanelHeader("New cards or accounts", "${snap.newSources.size}")
                snap.newSources.forEachIndexed { k, ns ->
                    if (k > 0) Hairline()
                    ListRow(sourceLabel(ns.source), ns.example, leading = { BankMark(ns.source, 36.dp) },
                        trailing = { TextButton(onClick = { actions.track(ns.source) }) { Text("Track", color = t.accent) } })
                }
            }
        }
        if (unsorted.isNotEmpty()) item { RowList("Needs a category", unsorted, isNew, onRow) }
        if (snap.unparsed.isNotEmpty()) item {
            Panel {
                PanelHeader("SMS I couldn't read", "${snap.unparsed.size}")
                Text("Never counted. Tap one to teach it: point at the amount and the payee.", style = MaterialTheme.typography.bodySmall, color = t.ink3)
                snap.unparsed.take(20).forEach { u ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { actions.teach(u) }.padding(vertical = 10.dp)) {
                        Text("${u.sender} · ${u.receivedAt.toLocalDate().format(dayMonth)}".uppercase(), style = DataLabel, color = t.ink3)
                        Text(u.body, style = MaterialTheme.typography.bodySmall, color = t.ink2, maxLines = 3)
                        Text("Teach this SMS ›", style = MaterialTheme.typography.labelMedium, color = t.accent, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
        if (moneyIn.isNotEmpty()) item { RowList("Money in · not counted", moneyIn, isNew, onRow) }
    }
}

/** A titled group of rows, so the screen reads as a few short lists instead of one long one. */
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    val t = LocalTones.current
    Column {
        Text(title.uppercase(), style = DataLabel, color = t.ink3, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
        Panel(padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) { content() }
    }
}

@Composable
private fun IconTile(icon: ImageVector) {
    val t = LocalTones.current
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(t.raised), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = t.ink, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun Action(icon: ImageVector, title: String, sub: String, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    ListRow(title, sub, leading = { IconTile(icon) }, trailing = trailing?.let { content -> { content() } }, onClick = onClick)
}

/** Named after its row, so a screen reader says what it switches. */
@Composable
internal fun SpendSwitch(on: Boolean, name: String, onChange: (Boolean) -> Unit) {
    val t = LocalTones.current
    Switch(on, onChange, Modifier.semantics { contentDescription = name },
        colors = SwitchDefaults.colors(checkedTrackColor = t.accent, checkedThumbColor = Color.White, uncheckedTrackColor = t.section, uncheckedBorderColor = t.edge))
}

@Composable
private fun Toggle(icon: ImageVector, title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val t = LocalTones.current
    ListRow(
        title, sub, leading = { IconTile(icon) },
        trailing = {
            SpendSwitch(on, title, onChange)
        },
        onClick = { onChange(!on) },
    )
}

/** Up to five payments, with the rest one tap away. */
@Composable
private fun RowList(title: String, rows: List<Row>, isNew: (Row) -> Boolean, onRow: (Row) -> Unit) {
    val t = LocalTones.current
    var all by remember { mutableStateOf(false) }
    Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp)) {
        PanelHeader(title, "${rows.size}")
        (if (all) rows.take(60) else rows.take(5)).forEachIndexed { k, r -> if (k > 0) Hairline(); TxnRow(r, isNew(r), onRow) }
        if (rows.size > 5) TextButton(onClick = { all = !all }) { Text(if (all) "Show less" else "Show all ${rows.size}", color = t.accent) }
    }
}
