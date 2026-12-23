package com.girish.expensetracker.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.BuildConfig
import com.girish.expensetracker.SpendApp
import com.girish.expensetracker.core.Ledger
import com.girish.expensetracker.core.PayeeType
import com.girish.expensetracker.data.Row
import com.girish.expensetracker.data.Snapshot
import com.girish.expensetracker.notify.Notifier
import com.girish.expensetracker.notify.Digest
import com.girish.expensetracker.data.AutoBackup
import com.girish.expensetracker.sms.Importer
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Short dates used across screens ("3 Oct"). */
internal val dayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** Side gutters, and room at the bottom for the floating tab bar. */
internal val screenPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp)

/** Left out by "My spend only": money that went out but wasn't spent on the owner (investments, home, add-on cards). */
val NOT_MINE = setOf("Investment", "Family", "Add-on card", com.girish.expensetracker.core.SpendView.FOR_FAMILY) + com.girish.expensetracker.core.Ledger.FAMILY_PURPOSES

val CATEGORIES = listOf(
    "Food", "Groceries", "Fuel", "Transport", "Travel", "Abroad", "Medical", "Personal care", "Entertainment", "Shopping",
    "Bills", "Bills & EMI", "Rent", "Household", "Subscriptions", "Vehicle", "Education", "Gifts", com.girish.expensetracker.core.SpendView.FOR_FAMILY, "Family · Saved for me", "Bank charges", "Cash", "People", "Private", "Uncategorised",
)

/** How a filing choice reads on its chip: the ones that are not spend say so. */
internal fun categoryLabel(c: String): String = when (c) {
    com.girish.expensetracker.core.Classifier.LENT -> "Lent (they'll pay back)"
    com.girish.expensetracker.core.Classifier.INVESTMENT -> "Investment"
    com.girish.expensetracker.core.Classifier.TRANSFER -> "My own money moved (not spend)"
    else -> c
}

internal enum class Tab(val label: String, val icon: ImageVector, val inNav: Boolean = true) {
    DAYS("Home", Icons.Outlined.CalendarMonth),
    MONTH("Month", Icons.Outlined.PieChart),
    CARDS("Cards", Icons.Outlined.CreditCard),
    PEOPLE("People", Icons.Outlined.Group),
    MORE("More", Icons.Filled.MoreHoriz, inNav = false),
}


/** Rows that arrived after the user last opened the app are tagged NEW until the next visit. */
private object Seen {
    private fun prefs(c: Context) = c.getSharedPreferences("ui", Context.MODE_PRIVATE)
    fun get(c: Context): Long = prefs(c).getLong("lastSeen", Long.MAX_VALUE)
    fun markNow(c: Context) = prefs(c).edit().putLong("lastSeen", System.currentTimeMillis()).apply()
}

// ---------------------------------------------------------------- root

@Composable
fun AppRoot(
    tick: Int,
    setup: Setup,
    onRequestPermissions: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    theme: String = "system",
    onTheme: (String) -> Unit = {},
    lockOn: Boolean = false,
    onLock: (Boolean) -> Unit = {},
    screenshotsOn: Boolean = false,
    onScreenshots: (Boolean) -> Unit = {},
    openSms: Long? = null,
    onSmsOpened: () -> Unit = {},
    openWeek: Boolean = false,
    onWeekOpened: () -> Unit = {},
    sharedStatement: android.net.Uri? = null,
    onStatementOpened: () -> Unit = {},
) {
    val context = LocalContext.current
    val repo = (context.applicationContext as SpendApp).repo
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val ctl = remember { AppController(context, repo, scope, snackbar) }
    val pickers = rememberPickers(ctl)

    var snap by remember { mutableStateOf<Snapshot?>(null) }
    var tab by remember { mutableStateOf(Tab.DAYS) }
    // Keeps where each tab was scrolled to while a page is open over it.
    val places = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var seenBefore by remember { mutableLongStateOf(Long.MAX_VALUE) }
    var alertAccessOff by remember { mutableStateOf(false) }
    var sensitiveBlocked by remember { mutableStateOf(false) }

    // First run: once SMS permission is granted and nothing is stored yet, import recent history automatically.
    LaunchedEffect(setup.sms) {
        if (setup.sms && withContext(Dispatchers.IO) { repo.needsImport() }) {
            val r = withContext(Dispatchers.IO) { Importer.importInbox(context, ctl::importProgress) }
            ctl.importDone()
            if (r.stored > 0) ctl.say("Imported ${r.stored} bank SMS from your inbox")
            ctl.reload()
        }
    }
    // Every open: read any bank SMS the receiver missed while the app was stopped.
    LaunchedEffect(tick) {
        if (setup.sms && withContext(Dispatchers.IO) { !repo.needsImport() }) {
            val r = withContext(Dispatchers.IO) { Importer.catchUp(context) }
            if (r.stored > 0) ctl.reload()
        }
    }
    LaunchedEffect(tick) {
        seenBefore = Seen.get(context)
        Seen.markNow(context)
    }
    LaunchedEffect(tick, ctl.reloads) {
        snap = withContext(Dispatchers.IO) { repo.snapshot().also { com.girish.expensetracker.data.Audit.collapses(context, it.collapses) } }
        alertAccessOff = withContext(Dispatchers.IO) {
            repo.alertApps().any { it.enabled } && !com.girish.expensetracker.notify.AlertListener.accessGranted(context)
        }
        sensitiveBlocked = withContext(Dispatchers.IO) {
            sensitiveAlertsBlocked(context, repo.store.setting(com.girish.expensetracker.data.KEY_SENSITIVE_HIDDEN_AT)?.toLongOrNull())
        }
        if (setup.notifications) withContext(Dispatchers.IO) { Notifier.refresh(context) }
    }
    // The phone can skip the midnight backup (switched off, or the app was stopped): make up for it on the next open.
    LaunchedEffect(tick) {
        val before = AutoBackup.state(context).lastMillis
        withContext(Dispatchers.IO) { AutoBackup.runIfDue(context, repo.store) }
        if (AutoBackup.state(context).lastMillis != before) ctl.reload()
    }

    val isNew: (Row) -> Boolean = { row ->
        row.smsId != null && seenBefore != Long.MAX_VALUE &&
            row.txn.receivedAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() > seenBefore
    }
    val openRow: (Row) -> Unit = { ctl.sheet = Sheet.Payment(it) }
    // "More" on the quick-tag notification: open that payment's sheet once the ledger is loaded.
    LaunchedEffect(openSms, snap) {
        val id = openSms ?: return@LaunchedEffect
        val row = snap?.rows?.firstOrNull { it.smsId == id } ?: return@LaunchedEffect
        ctl.page = null
        ctl.sheet = Sheet.Payment(row)
        onSmsOpened()
    }

    // The Sunday notification opens the week it is about.
    LaunchedEffect(openWeek, snap) {
        if (!openWeek || snap == null) return@LaunchedEffect
        ctl.sheet = null
        ctl.page = Page.Week
        onWeekOpened()
    }

    // A statement PDF shared to Spend: read it once the app is set up.
    LaunchedEffect(sharedStatement, setup.ready) {
        val uri = sharedStatement ?: return@LaunchedEffect
        if (!setup.ready) return@LaunchedEffect
        openStatementFile(ctl, uri)
        onStatementOpened()
    }

    androidx.activity.compose.BackHandler(enabled = ctl.page != null) { ctl.page = null }
    androidx.activity.compose.BackHandler(enabled = ctl.page == null && tab != Tab.DAYS) { tab = Tab.DAYS }
    // Last, so back unticks before it leaves the page.
    androidx.activity.compose.BackHandler(enabled = ctl.selection.active) { ctl.selection.clear() }
    androidx.compose.runtime.CompositionLocalProvider(LocalSelection provides ctl.selection, LocalTagOf provides { r -> snap?.tagOf(r) }) {
    SpendShell(tab = tab, onTab = { tab = it; ctl.page = null }, showNav = setup.ready, snackbar = snackbar, fab = null, banner = ctl.importing?.let { { ImportBanner(it.first, it.second, it.third) } },
        bar = if (!ctl.selection.active) null else ({
            SelectionBar(ctl.selection, onTag = { ctl.sheet = Sheet.BulkTag(ctl.selection.rows.values.toList()) }, onFile = { ctl.sheet = Sheet.BulkFile(ctl.selection.rows.values.toList()) })
        })) {
        val s = snap
        when {
            !setup.ready -> SetupScreen(setup, onRequestPermissions, onOpenAppSettings, onOpenBatterySettings, onRestore = pickers.restoreBackup.takeIf { s?.rows?.isEmpty() == true })
            s == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Reading your bank SMS…", color = LocalTones.current.ink2)
            }
            ctl.page != null -> PageHost(ctl, s, isNew, openRow)
            else -> AnimatedContent(
                targetState = tab,
                transitionSpec = { (fadeIn(tween(220, delayMillis = 40)) + scaleIn(tween(260), initialScale = 0.985f)) togetherWith fadeOut(tween(120)) },
                label = "tab",
            ) { current -> places.SaveableStateProvider(current.name) {
                when (current) {
                    Tab.DAYS -> DaysScreen(
                        s, isNew, onRow = openRow,
                        onCash = { ctl.sheet = Sheet.Cash }, onMore = { tab = Tab.MORE }, onReview = { ctl.sheet = Sheet.Owner },
                        onSearch = { ctl.page = Page.Search },
                        onHabits = { ctl.page = Page.Habits },
                        onLeft = { ctl.page = Page.Left },
                        onWeek = { ctl.page = Page.Week },
                        alertAccessOff = alertAccessOff,
                        sensitiveBlocked = false, // Banner retired: Android 15 keeps bank e-mails hidden and the grant could not be made to stick; More → Alert apps still explains it.
                        onSensitive = { ctl.sheet = Sheet.AlertApps },
                        onFixAlerts = { openNotificationAccess(context) },
                        backupWarning = remember(s) { AutoBackup.warning(context) },
                        onBackup = { ctl.sheet = Sheet.AutoBackup },
                        onForeign = { u ->
                            when {
                                u.key.startsWith("otp|") -> s.otpMissing.firstOrNull { it.key == u.key }?.let { ctl.sheet = Sheet.OtpMissed(it) }
                                // "Not on the statement": open the payment (Not a spend is there); it isn't flagged again.
                                u.key.startsWith("nis|") -> s.rows.firstOrNull { r -> r.smsId != null && u.key == "nis|${r.smsId}" }?.let { r ->
                                    ctl.sheet = Sheet.Payment(r)
                                    ctl.act(closeSheet = false) { nisSeen(r.smsId!!); null }
                                }
                                // Asked about: an unnamed transfer (name it) or money sent abroad (file it).
                                u.key.startsWith("who|") || u.key.startsWith("rfx|") -> s.askAbout.firstOrNull { s.askKey(it) == u.key }?.let { r ->
                                    ctl.sheet = if (u.key.startsWith("who|")) Sheet.NameDebit(r) else Sheet.Payment(r)
                                }
                                else -> ctl.sheet = Sheet.Foreign(u)
                            }
                        },
                        onDismissLook = { u -> ctl.act { dismissLook(u.key); "Dismissed" } },
                        onLoadDemo = if (BuildConfig.DEBUG) ({ ctl.act { "Loaded ${loadDemo()} demo bank SMS (debug build only)" } }) else null,
                    )
                    Tab.MONTH -> MonthScreen(
                        s, isNew, onBudgets = { ctl.sheet = Sheet.Budgets },
                        onRent = { c, yes ->
                            ctl.act {
                                if (yes) markRent(c) else dismissRent(c)
                                if (yes) "Payments to ${c.name} of about ${rupees(c.typicalPaise)} are now Rent" else "OK, not rent"
                            }
                        },
                        onSalary = { ctl.page = Page.SalaryPeriod(it) },
                        onShop = { ctl.page = Page.Shop(it) },
                        onLeft = { ctl.page = Page.Left },
                        onCards = { tab = Tab.CARDS },
                        onLook = { ctl.page = Page.Year(it) },
                        onRow = openRow,
                    )
                    Tab.CARDS -> CardsScreen(s, isNew, onCardSettings = { ctl.sheet = Sheet.CardSettings(it) },
                        onGroupCards = { g ->
                            // Two cards: group them now (with Undo). More: let the owner untick the ones on another statement.
                            if (g.cards.size == 2) {
                                var id: String? = null
                                ctl.act(undo = { id?.let { saveCardGroup(it, g.bank, emptyList(), true) }; allowCardGroupSuggestion(g.bank) }) {
                                    id = saveCardGroup(null, g.bank, g.cards, true); "Grouped ${g.bank} ${g.cards.joinToString(" & ") { it.last4 }} · tap ✎ to set the limit"
                                }
                            } else s.cards.firstOrNull { it.card in g.cards }?.let { ctl.sheet = Sheet.CardSettings(it, preselect = g.cards) }
                        },
                        onPickCard = { row, card, always ->
                            val shop = row.txn.parsed.counterparty?.takeIf { always && it.isNotBlank() }
                            ctl.act(closeSheet = false, undo = { clearCardOfSms(row.smsId!!); shop?.let { setCardOfShop(it, null) } }) {
                                setCardOfSms(row.smsId!!, card)
                                shop?.let { setCardOfShop(it, card) }
                                "Put on ${sourceLabel(card)}" + (shop?.let { " · always for $it" } ?: "")
                            }
                        },
                        onMarkPaid = { h, paid ->
                            val name = h.title ?: sourceLabel(h.card)
                            // What's left of the bill (or the whole bill) is what the owner says they paid.
                            val amount = h.billLeftPaise?.takeIf { it > 0 } ?: h.statement?.totalDuePaise ?: 0L
                            if (paid) ctl.act(undo = { markPaid(h, null) }) { markPaid(h, amount); "$name bill marked paid" }
                            else ctl.act(undo = { markPaid(h, amount) }) { markPaid(h, null); "$name bill back to unpaid" }
                        },
                        onDeclineGroup = { bank -> ctl.act(undo = { allowCardGroupSuggestion(bank) }) { declineCardGroup(bank); "OK, $bank cards stay separate" } },
                        onRow = openRow)
                    Tab.PEOPLE -> PeopleScreen(
                        s,
                        onSettle = { d -> ctl.act { settleDebt(d, s.rows); "${d.name} is settled" } },
                        onGroup = { ctl.sheet = Sheet.Group(it) },
                        onReviewPayees = { ctl.sheet = Sheet.PayeeReview },
                        onTheyPaid = { ctl.sheet = Sheet.TheyPaid() },
                        onSettleUp = { ctl.sheet = Sheet.SettleUp() },
                        onSettleIOwe = { d -> ctl.act { settleIOwe(d, s.rows); "Marked paid: ${d.name}" } },
                        onDismissReview = { ctl.act { dismissPayeeReview(); "OK. Tap ✎ on any payment to change it later" } },
                    ) { ctl.page = Page.Person(it.key) }
                    Tab.MORE -> MoreScreen(
                        snap = s, setup = setup, isNew = isNew, onRow = openRow,
                        actions = moreActions(ctl, s, pickers, onOpenBatterySettings),
                        settings = MoreSettings(
                            theme = theme, onTheme = onTheme, lockOn = lockOn, onLock = onLock, screenshotsOn = screenshotsOn, onScreenshots = onScreenshots,
                            digestOn = Digest.enabled(context),
                            onDigest = { on ->
                                Digest.setEnabled(context, on)
                                ctl.say(if (on) "Evening summary on: a quiet notification at 9 pm" else "Evening summary off")
                                ctl.reload()
                            },
                            weekOn = Digest.weekEnabled(context),
                            onWeek = { on ->
                                Digest.setWeekEnabled(context, on)
                                ctl.say(if (on) "Weekly recap on: a quiet notification on Sunday at 9 pm" else "Weekly recap notification off")
                                ctl.reload()
                            },
                            autoBackup = AutoBackup.state(context),
                            alerts = repo.alertApps().let { apps ->
                                val on = apps.filter { it.enabled }
                                if (alertAccessOff) "Notification access is off" else if (on.isEmpty()) "None" else on.joinToString(", ") { it.label }
                            },
                            auditOn = com.girish.expensetracker.data.Audit.enabled(context),
                            onAudit = { on ->
                                com.girish.expensetracker.data.Audit.setEnabled(context, on)
                                ctl.say(if (on) "Audit log on" else "Audit log off")
                                ctl.reload()
                            },
                        ),
                    )
                }
            } }
        }
    }
    }
    snap?.let { SheetHost(ctl, it, pickers) }
}

/** Search, trips and a person's page: full screens over the tabs. */
@Composable
private fun PageHost(ctl: AppController, s: Snapshot, isNew: (Row) -> Boolean, openRow: (Row) -> Unit) {
    when (val p = ctl.page) {
        Page.Search -> SearchScreen(s, isNew, onBack = { ctl.page = null }, onRow = openRow)
        Page.Habits -> HabitsScreen(s, onBack = { ctl.page = null })
        Page.Left -> LeftScreen(s, onBack = { ctl.page = null })
        Page.Week -> WeekScreen(s, isNew, onBack = { ctl.page = null }, onRow = openRow)
        is Page.Year -> {
            val tones = LocalTones.current
            YearPages(
                s, p.at, isNew, onRow = openRow, onLeave = { ctl.page = null },
                onShare = { year -> runCatching { shareYear(ctl.context, s, tones, year) }.onFailure { ctl.say("Couldn't share: ${it.message}") } },
            )
        }
        Page.Sources -> SourcesScreen(s, onBack = { ctl.page = null }, onSource = { ctl.sheet = Sheet.SourceSettings(it) })
        Page.Trips -> TripsScreen(
            s, isNew, onBack = { ctl.page = null }, onNew = { ctl.sheet = Sheet.NewTrip },
            onDelete = { trip -> ctl.act { store.deleteTrip(trip.id); "Deleted ${trip.name}" } }, onRow = openRow,
            onAdd = { ctl.sheet = Sheet.TripAdd(it) },
        )
        is Page.Shop -> ShopScreen(s, p.key, isNew, onBack = { ctl.page = null }, onRow = openRow)
        is Page.SalaryPeriod -> SalaryPeriodScreen(s, p.start, isNew, onBack = { ctl.page = null }, onRow = openRow)
        is Page.Person -> {
            val person = people(s).firstOrNull { it.key == p.key }
            if (person == null) ctl.page = null
            else PersonScreen(
                snap = s, person = person, onBack = { ctl.page = null }, onRow = openRow,
                onTheyPaid = { ctl.sheet = Sheet.TheyPaid(person.key) },
                onSettleUp = { ctl.sheet = Sheet.SettleUp(person.key) },
                onMarkShop = { who ->
                    ctl.page = null
                    ctl.act {
                        who.labels.forEach { retag(it, PayeeType.MERCHANT, "Uncategorised") }
                        "${who.name} is now a shop. Set its category from Needs a category."
                    }
                },
            )
        }
        null -> Unit
    }
}

/** What the More screen can do: each a one-line request to the controller or a system picker. */
private fun moreActions(ctl: AppController, s: Snapshot, pickers: Pickers, onBattery: () -> Unit) = MoreActions(
    reviewSetup = { ctl.sheet = Sheet.Owner },
    addCash = { ctl.sheet = Sheet.Cash },
    importSms = {
        ctl.act {
            val r = try { Importer.importInbox(ctl.context, ctl::importProgress) } finally { ctl.importDone() }
            "Checked ${r.scanned} SMS · ${r.stored} new bank messages added"
        }
    },
    importStatement = pickers.openCsv,
    importHistory = pickers.openArchive,
    matchContacts = pickers.matchContacts,
    hidden = { ctl.sheet = Sheet.Hidden },
    transfers = { ctl.sheet = Sheet.Transfers },
    transferCount = s.transferPairs.size,
    hiddenCount = s.hidden.size,
    sources = { ctl.page = Page.Sources },
    alertApps = { ctl.sheet = Sheet.AlertApps },
    imports = { ctl.sheet = Sheet.Imports },
    debugBundle = { ctl.sheet = Sheet.DebugBundle },
    exportCsv = { ctl.act(closeSheet = false) { runCatching { "Saved to " + CsvExport.export(ctl.context, s) }.getOrElse { "Couldn't save the CSV: ${it.message}" } } },
    budgets = { ctl.sheet = Sheet.Budgets },
    trips = { ctl.page = Page.Trips },
    restore = pickers.restoreBackup,
    autoBackup = { ctl.sheet = Sheet.AutoBackup },
    track = { src -> ctl.act { store.track(src); "Now tracking ${sourceLabel(src)}" } },
    teach = { sms -> ctl.sheet = Sheet.Teach(sms) },
    battery = onBattery,
    streak = { ctl.sheet = Sheet.Streak },
    year = { ctl.page = Page.Year() },
    editCardGroup = { h -> ctl.sheet = Sheet.CardSettings(h) },
    askCardGroupsAgain = { bank -> ctl.act(undo = { declineCardGroup(bank) }) { allowCardGroupSuggestion(bank); "Grouping suggestion for $bank is back on the Cards tab" } },
)
