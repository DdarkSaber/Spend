package com.girish.expensetracker.data

import com.girish.expensetracker.core.BudgetLine
import com.girish.expensetracker.core.Budgets
import com.girish.expensetracker.core.CardFacts
import com.girish.expensetracker.core.CardGroup
import com.girish.expensetracker.core.UNASSIGNED
import com.girish.expensetracker.core.normalizeName
import com.girish.expensetracker.core.CardHealth
import com.girish.expensetracker.core.CardStatement
import com.girish.expensetracker.core.Classifier
import com.girish.expensetracker.core.Credit
import com.girish.expensetracker.core.Emi
import com.girish.expensetracker.core.FixedCost
import com.girish.expensetracker.core.FixedCosts
import com.girish.expensetracker.core.Forecast
import com.girish.expensetracker.core.Forecasts
import com.girish.expensetracker.core.Habits
import com.girish.expensetracker.core.HabitsReport
import com.girish.expensetracker.core.NewRecurring
import com.girish.expensetracker.core.NewRecurrings
import com.girish.expensetracker.core.Streak
import com.girish.expensetracker.core.Streaks
import com.girish.expensetracker.core.Emis
import com.girish.expensetracker.core.Holding
import com.girish.expensetracker.core.Investments
import com.girish.expensetracker.core.LearnedLayout
import com.girish.expensetracker.core.Savings
import com.girish.expensetracker.core.SavingsMonth
import com.girish.expensetracker.core.Trip
import com.girish.expensetracker.core.Unusual
import com.girish.expensetracker.core.UnusualSpend
import com.girish.expensetracker.core.Debt
import com.girish.expensetracker.core.Owe
import com.girish.expensetracker.core.SplitShare
import com.girish.expensetracker.core.Kind
import com.girish.expensetracker.core.LimitSeen
import com.girish.expensetracker.core.People
import com.girish.expensetracker.core.Subscription
import com.girish.expensetracker.core.Subscriptions
import com.girish.expensetracker.core.Dedupe
import com.girish.expensetracker.core.DetectedProfile
import com.girish.expensetracker.core.DetectedSource
import com.girish.expensetracker.core.InboxSms
import com.girish.expensetracker.core.Profile
import com.girish.expensetracker.core.ProfileDetector
import com.girish.expensetracker.core.Direction
import com.girish.expensetracker.core.Ledger
import com.girish.expensetracker.core.ParsedSms
import com.girish.expensetracker.core.PayeeType
import com.girish.expensetracker.core.PayeeRules
import com.girish.expensetracker.core.ReadResult
import com.girish.expensetracker.core.SmsReader
import com.girish.expensetracker.core.Source
import com.girish.expensetracker.core.SourceType
import com.girish.expensetracker.core.Template
import com.girish.expensetracker.core.Txn
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

val CASH = Source("CASH", "CASH", SourceType.ACCOUNT)

/** A transaction plus where it came from, so the UI can retag it or delete a cash entry. */
data class Row(
    val txn: Txn, val smsId: Long?, val manualId: Long?, val rawBody: String?,
    /** Where it came from: "sms", "notif:{package}", "archive:{name}", "stmt" (statement row) or "cash". */
    val channel: String = CHANNEL_SMS,
    /** Other channels that reported the same payment (collapsed by dedupe level 2). */
    val alsoVia: List<String> = emptyList(),
    /** The imported statement row this came from (it can be filed, split and tagged like an alert). */
    val stmtId: Long? = null,
) {
    /** What its tag and split are kept under: an alert, a cash entry or an imported statement row. */
    val key: String? get() = smsId?.let { "sms:$it" } ?: manualId?.let { "cash:$it" } ?: stmtId?.let { "stmt:$it" }
    /** The id a filing is kept under: an alert's, or minus a statement row's; cash entries have none. */
    val filingId: Long? get() = smsId ?: stmtId?.let { -it }
}

/** A debit and a credit the app paired as a transfer; [before] is the debit as it read before pairing. */
data class TransferPair(val debit: Row, val credit: Row, val before: Txn) {
    /** Alerts and statement rows can be pinned by hand (a statement row's choice is kept on minus its id). */
    val undoable: Boolean get() = debit.smsId != null || credit.smsId != null || debit.stmtId != null || credit.stmtId != null
}

data class UnparsedSms(val id: Long, val sender: String, val body: String, val receivedAt: LocalDateTime)
data class NewSource(val source: Source, val example: String)

/** Everything the screens and the notification need, computed from raw inputs in one pass. */
data class Snapshot(
    val rows: List<Row>,
    val unparsed: List<UnparsedSms>,
    val newSources: List<NewSource>,
    val today: LocalDate,
    val owner: Owner? = null,
    val rentCandidates: List<com.girish.expensetracker.core.RentCandidate> = emptyList(),
    val statements: List<CardStatement> = emptyList(),
    val limitsSeen: List<LimitSeen> = emptyList(),
    val plan: Plan = Plan(),
    /** Who still owes the owner money, from loans and splits (netted against what the owner owes them). */
    val debts: List<Debt> = emptyList(),
    /** Whom the owner still owes, from "They paid for me" (netted against what they owe the owner). */
    val iOwe: List<Debt> = emptyList(),
    /** Alerts the owner marked "Not a spend": never counted, restorable from More. */
    val hidden: List<UnparsedSms> = emptyList(),
    /** Foreign-currency charges seen in the last week (they can't be counted in rupees, so they are flagged). */
    val foreign: List<Unusual> = emptyList(),
    /** Row key -> the owner's tag ("Goa trip", "office"). */
    val tags: Map<String, String> = emptyMap(),
    val trips: List<Trip> = emptyList(),
    /** Tags the owner used, last used first. */
    val recentTags: List<String> = emptyList(),
    /** What the owner said about each account or card. */
    val sourceMeta: Map<Source, com.girish.expensetracker.core.SourceMeta> = emptyMap(),
    /** Each account or card's latest transaction day (debit cards under their own number). */
    val lastActivity: Map<Source, LocalDate> = emptyMap(),
    /** Dedupe level 2 collapses (kept, dropped), for the audit log. */
    val collapses: List<Pair<Row, Row>> = emptyList(),
    /** Accounts and cards the owner chose to ignore: never counted. */
    val ignored: Set<Source> = emptySet(),
    /** Payee label -> phone contact name, for payees matched to exactly one contact. */
    val contactNames: Map<String, String> = emptyMap(),
    /** Payees that are a person only by default, for the one-time "Shop or person?" review. */
    val payeeReview: List<com.girish.expensetracker.core.PayeeReview> = emptyList(),
    /** Debits and credits the app paired as moves between the owner's own accounts, newest first (reviewable). */
    val transferPairs: List<TransferPair> = emptyList(),
    /** Card OTPs with no spend alert on any channel (SBI Card sometimes sends only the OTP). */
    val otpMissing: List<com.girish.expensetracker.core.OtpAttempt> = emptyList(),
    /** Alerts inside an imported statement's period that the statement doesn't show: failed or reversed? */
    val notInStatement: List<Row> = emptyList(),
    /** Recent payments only the owner can explain: unnamed transfers out ("who was it to?") and money sent abroad. */
    val askAbout: List<Row> = emptyList(),
    /** Worth-a-look keys the owner dismissed. */
    val dismissedLooks: Set<String> = emptySet(),
) {
    /** The Worth-a-look key of a row in [askAbout]: "who|<id>" or "rfx|<id>" (a statement row's id is negative). */
    fun askKey(r: Row): String =
        (if (com.girish.expensetracker.core.Remittance.isRemittanceTxn(r.txn)) "rfx|" else "who|") + (r.smsId ?: r.stmtId?.let { -it })

    fun statusOf(s: Source): com.girish.expensetracker.core.SourceStatus =
        com.girish.expensetracker.core.SourceMeta.effective(sourceMeta[s], lastActivity[s], today)

    /** Active, the owner's own, and not a debit card shown under its account: the cards credit health is about. */
    private fun healthCard(s: Source): Boolean {
        val m = sourceMeta[s]
        return statusOf(s) == com.girish.expensetracker.core.SourceStatus.ACTIVE && m?.isAddOn != true && m?.linkedTo == null
    }

    val txns: List<Txn> by lazy { rows.map { it.txn } }
    // The owner's own spend: money to family and investments are shown on their own (Month blocks), not in these.
    /** Home, the notification and the widget show the owner's current own spending; family and investments have their own places. */
    val todayTotal: Long by lazy { txns.filter { it.day == today }.sumOf(com.girish.expensetracker.core.SpendView::mine) }
    val monthTotal: Long by lazy { txns.filter { it.day in today.withDayOfMonth(1)..today }.sumOf(com.girish.expensetracker.core.SpendView::mine) }
    val cycleStart: LocalDate by lazy { Ledger.cycleStart(today, txns) }

    /** Every tracked credit card (or, before setup, every card seen), bank A to Z then last digits. */
    val trackedCards: List<Source> by lazy {
        // "*" and "?" stand for "some card of this bank", not a card of their own.
        fun real(s: Source) = s.type == SourceType.CARD && s.last4 != "*" && s.last4 != UNASSIGNED
        (owner?.tracked?.filter(::real) ?: txns.map { it.parsed.source }.filter(::real).distinct())
            .filter(::healthCard)
            .sortedWith(compareBy({ it.bank }, { it.last4 }))
    }

    /** The owner's card groups, keeping only cards still tracked; a group left with one card is just that card. */
    val cardGroups: List<CardGroup> by lazy {
        plan.cardGroups.map { g -> g.copy(cards = trackedCards.filter { c -> g.cards.any { it.bank == c.bank && it.last4 == c.last4 } }) }
            .filter { it.cards.size >= 2 }
    }

    /** Banks with 2+ ungrouped cards that the owner hasn't said "no" to: offer to group them. */
    val cardGroupSuggestions: List<CardGroup> by lazy {
        val grouped = cardGroups.flatMap { it.cards }.toSet()
        trackedCards.filter { it !in grouped && it.bank !in plan.cardGroupsDeclined && cardGroups.none { g -> g.bank == it.bank } }
            .groupBy { it.bank }.filterValues { it.size >= 2 }.map { (bank, cs) -> CardGroup(bank, cs) }
    }

    /** For each suggested bank, the cards whose "available limit" SMS run as one balance: very likely one shared limit. */
    val likelyShared: Map<String, List<Source>> by lazy {
        cardGroupSuggestions.associate { g ->
            g.bank to g.cards.filter { c -> g.cards.any { o -> o != c && Credit.looksShared(c, o, limitsSeen, txns) } }
        }.filterValues { it.size >= 2 }
    }

    /** Banks where the owner said no to grouping but still has 2+ ungrouped cards: they can ask again from More. */
    val cardGroupsOff: List<String> by lazy {
        val grouped = cardGroups.flatMap { it.cards }.toSet()
        plan.cardGroupsDeclined.filter { bank -> trackedCards.count { it.bank == bank && it !in grouped } >= 2 }.sorted()
    }

    /** The group a card is in; a "*" or "?" card (no digits) is the group's when it holds every card of the bank. */
    fun groupOf(card: Source): CardGroup? =
        cardGroups.firstOrNull { card in it.cards } ?: if (card.last4 == "*" || card.last4 == UNASSIGNED)
            cardGroups.firstOrNull { g -> g.bank == card.bank && trackedCards.filter { it.bank == card.bank }.all { it in g.cards } } else null

    /** "ICICI cards", or "ICICI cards 1111 + 9999" when the bank has more than one group, or the owner's own name. */
    fun groupTitle(g: CardGroup): String =
        g.name ?: if (cardGroups.count { it.bank == g.bank } > 1) "${g.bank} cards ${g.cards.joinToString(" + ") { it.last4 }}" else "${g.bank} cards"

    /** Card spends and refunds whose SMS had no card number, at a bank where the owner has more than one card: ask which. */
    val unassignedCardRows: List<Row> by lazy {
        rows.filter { r ->
            val s = r.txn.parsed.source
            r.smsId != null && s.type == SourceType.CARD && s.last4 == UNASSIGNED && trackedCards.count { it.bank == s.bank } >= 2 &&
                // A bank whose cards are all one group (one statement) needs no answer: the group counts these already.
                cardGroups.none { g -> g.bank == s.bank && trackedCards.filter { it.bank == s.bank }.all { it in g.cards } }
        }.sortedByDescending { it.txn.receivedAt }
    }

    /** Utilisation and bill per card, with grouped cards shown once as their group; bank A to Z. */
    val cards: List<CardHealth> by lazy {
        val grouped = cardGroups.flatMap { it.cards }.toSet()
        val single = trackedCards.filter { it !in grouped }.map { c ->
            Credit.health(
                c, txns, statements, limitsSeen, plan.cardLimits[sourceKey(c)], plan.statementDays[sourceKey(c)], today,
                marked = plan.markedPaid[sourceKey(c)],
                accountPaysHere = trackedCards.count { it.bank == c.bank } == 1,
            )
        }
        val groups = cardGroups.map { g ->
            val key = sourceKey(g.anchor)
            Credit.groupHealth(
                g, txns, statements, limitsSeen, plan.cardLimits[key], plan.statementDays[key],
                g.cards.mapNotNull { c -> plan.cardLimits[sourceKey(c)]?.let { c to it } }.toMap(), today,
                // Not yet put on a card, but it can only be this group's: it holds every card of the bank.
                unassigned = trackedCards.filter { it.bank == g.bank }.all { it in g.cards },
                title = groupTitle(g),
                marked = plan.markedPaid[key],
            )
        }
        (single + groups).sortedWith(compareBy({ it.card.bank }, { if (it.isGroup) it.members.first().card.last4 else it.card.last4 }))
    }


    val budgets: List<BudgetLine> by lazy { Budgets.lines(txns, cycleStart, today, plan.budgetTotal, plan.budgetByCategory) }

    /** Recurring charges, without loan instalments (those are listed as EMIs). */
    /** Rent, maid, bills, SIPs: learned from the last three finished months. */
    /** Everyone family payments were filed for so far, besides Home. */
    val familyNames: List<String> by lazy {
        rows.filter { com.girish.expensetracker.core.SpendView.isFamily(it.txn) }
            .map { com.girish.expensetracker.core.SpendView.place(it.txn, tagOf(it)).group }.distinct() - com.girish.expensetracker.core.SpendView.HOME
    }
    val fixedCosts: List<FixedCost> by lazy { FixedCosts.find(txns, Ledger.cycles(today, txns, 4).drop(1)) }

    val forecast: Forecast by lazy { Forecasts.of(txns, cycleStart, today, fixedCosts) }

    /** When the next salary is expected; null when none was seen lately. */
    val nextSalary: LocalDate? by lazy { com.girish.expensetracker.core.Outlook.nextSalary(txns, today, com.girish.expensetracker.core.Ledger.salaryDay) }

    /** Money expected to go out before this day has to stay in the bank. */
    val keepUntil: LocalDate by lazy { nextSalary ?: cycleStart.plusMonths(1) }

    /** Card bills, rent, SIPs and subscriptions expected in the next 30 days (or until salary, if that is later). */
    val upcoming: List<com.girish.expensetracker.core.Upcoming> by lazy {
        com.girish.expensetracker.core.Outlook.upcoming(txns, today, maxOf(today.plusDays(30), keepUntil), cards, fixedCosts, subscriptions, emis) { c ->
            (c.title ?: com.girish.expensetracker.ui.sourceLabel(c.card)) + " bill"
        }
    }

    /** What can still be spent this month; null until there is a finished month or a budget. */
    val left: com.girish.expensetracker.core.Left? by lazy { com.girish.expensetracker.core.Outlook.left(txns, cycleStart, today, plan.budgetTotal, upcoming) }

    val todayHeat: Float by lazy { com.girish.expensetracker.core.Outlook.todayHeat(txns, today, left, fixedCosts) }

    private val everydayByDay: Map<LocalDate, Long> by lazy {
        txns.groupBy { it.day }.mapValues { (_, l) -> l.sumOf { com.girish.expensetracker.core.WeekRecaps.everyday(it, fixedCosts) } }
    }
    private val usualDay: Long? by lazy {
        com.girish.expensetracker.core.WeekRecaps.run { of(txns, monday(today), today, fixedCosts) }.usual?.div(7)
    }
    private val usualMonth: Long? by lazy { com.girish.expensetracker.core.Outlook.usualMonth(txns, today) }

    /** How a day compares with a usual one (rent and bills aside), and a month with the usual month: colours the graphs. */
    fun dayHeat(day: LocalDate): Float = com.girish.expensetracker.core.Heat.day(everydayByDay[day] ?: 0, usualDay)
    fun monthHeat(start: LocalDate, paise: Long): Float = if (start == cycleStart) left?.heat ?: 0f else com.girish.expensetracker.core.Heat.month(paise, usualMonth)

    val habits: HabitsReport by lazy { Habits.of(txns, fixedCosts, today) }

    val streak: Streak by lazy {
        Streaks.of(habits.perDay, plan.streakLimit ?: Streaks.suggest(habits.perDay, today), today, habits.from)
    }

    val newRecurring: List<NewRecurring> by lazy { NewRecurrings.find(txns, today) }

    val subscriptions: List<Subscription> by lazy {
        val loans = emis.map { com.girish.expensetracker.core.normalizeName(it.name) }.toSet()
        Subscriptions.find(txns, today).filterNot { com.girish.expensetracker.core.normalizeName(it.name) in loans }
    }

    /** Double charges, unusually large payments and foreign charges from the last week. */
    val unusual: List<Unusual> by lazy {
        val money = { p: Long -> com.girish.expensetracker.ui.plainRupees(p) }
        val otp = otpMissing.map { a ->
            Unusual(a.key, "Card OTP, no spend alert: ${money(a.amountPaise)} at ${a.merchant}",
                "${a.bank} card ${a.last4}. The bank sent an OTP but no spend alert came.", a.at.toLocalDate())
        }
        val nis = notInStatement.map { r ->
            Unusual("nis|${r.smsId}", "Not on the statement: ${money(r.txn.amountPaise)} ${r.txn.parsed.counterparty.orEmpty()}".trim(),
                "Your ${r.txn.parsed.source.bank} statement for that period doesn't show it. It may have failed or been reversed.", r.txn.day)
        }
        val ask = askAbout.map { r ->
            val t = r.txn
            if (com.girish.expensetracker.core.Remittance.isRemittanceTxn(t))
                Unusual(askKey(r), "Money sent abroad: ${money(t.amountPaise)}",
                    "${t.parsed.counterparty ?: "Remittance"}. Counted as an investment (foreign stocks); tap if it was spend abroad or for family.", t.day)
            else
                Unusual(askKey(r), "Who was ${money(t.amountPaise)} sent to?",
                    "${t.parsed.narration?.takeIf { it.length <= 6 } ?: "Transfer"} from ${t.parsed.source.bank} ${t.parsed.source.last4}. The bank didn't say.", t.day)
        }
        // A payment that is already asked about isn't also "unusually large".
        val asked = askAbout.map { "big|${it.txn.receivedAt}|${it.txn.amountPaise}" }.toSet()
        (foreign + otp + nis + ask + UnusualSpend.find(txns, today, money = money).filterNot { it.key in asked })
            .filterNot { it.key in dismissedLooks }.sortedByDescending { it.day }
    }

    val savings: List<SavingsMonth> by lazy { Savings.months(txns, Ledger.cycles(today, txns, 6)) }

    val emis: List<Emi> by lazy { Emis.find(txns, today) }

    val holdings: List<Holding> by lazy { Investments.holdings(txns, cycleStart) }

    fun tagOf(row: Row): String? = row.key?.let(tags::get)

    private val tagUses: List<com.girish.expensetracker.core.TagUse> by lazy {
        rows.mapNotNull { r -> tagOf(r)?.let { com.girish.expensetracker.core.TagUse(it, r.txn.day) } }
    }

    /** Trips worked out from tags alone (no dates entered), newest first. */
    val tagTrips: List<com.girish.expensetracker.core.TagTrip> by lazy { com.girish.expensetracker.core.Tags.trips(tagUses, trips) }

    /** Every tag to offer for a payment on [day], best first. */
    fun tagsFor(day: LocalDate): List<String> = com.girish.expensetracker.core.Tags.ranked(day, tagUses, trips, recentTags)
}

/** What the owner set by hand: card limits and statement days, and budgets. Amounts in paise. */
data class Plan(
    val cardLimits: Map<String, Long> = emptyMap(),
    val statementDays: Map<String, Int> = emptyMap(),
    val budgetTotal: Long? = null,
    val budgetByCategory: Map<String, Long> = emptyMap(),
    /** Daily limit for the low-spend streak; null = suggested from the owner's own days. */
    val streakLimit: Long? = null,
    val groups: List<FriendGroup> = emptyList(),
    /** Cards of one bank that share a statement (and usually a limit). */
    val cardGroups: List<CardGroup> = emptyList(),
    /** Banks where the owner said their cards are not to be grouped: no more suggestions. */
    val cardGroupsDeclined: Set<String> = emptySet(),
    /** Card (or group) key -> the statement the owner marked as paid. */
    val markedPaid: Map<String, com.girish.expensetracker.core.MarkedPaid> = emptyMap(),
)

/** A named set of people (flatmates) to split with in one tap. Labels are how each appears in bank SMS. */
data class FriendGroup(val name: String, val members: List<Pair<String, String>>)

fun sourceKey(s: Source) = "${s.bank}|${s.last4}|${s.type}"

/** Who owns this phone, as far as the app knows: "none" before the first import, "detected", then "confirmed". */
data class Owner(val state: String, val displayName: String, val salaryDay: Int, val tracked: Set<Source>)

private const val KEY_SETUP = "setup"
private const val KEY_CONTACT_MATCHES = "contact_matches"
private const val KEY_SETTLED_OWED = "settled_owed"
private const val KEY_NOT_SPEND = "not_spend"
/** Foreign charges the owner entered in rupees (their flag keys): no longer flagged. */
private const val KEY_FX_DONE = "fx_done"
/** Cash entries made for a foreign charge: id|BANK|last4 per line, so the card statement's row of it replaces the entry. */
private const val KEY_FX_LINKS = "fx_links"
/** Money in from people that the owner said is a return: all of it lowers spend, whoever was paid. Row ids, one a line. */
private const val KEY_RETURNED = "returned"
/** A cash entry in a filing file. */
private val CASH_KEY = Regex("cash:[0-9]+")
/** Worth-a-look items the owner dismissed (their keys): not shown again, also after a backup is restored. */
private const val KEY_LOOK_DISMISSED = "look_dismissed"
/** A foreign charge not counted in rupees is asked about for this long, unless a statement covering it is imported. */
private const val FX_ASK_DAYS = 60L

/** A foreign-currency card alert seen while reading, with the limit it printed (if any). */
private data class FxSeen(val sms: RawSms, val at: LocalDateTime, val charge: Unusual, val limit: LimitSeen?)

/** Where a cash entry for a foreign charge was charged. */
private data class FxLink(val bank: String, val last4: String)
private const val KEY_CLEANED_128 = "cleaned_128"
/** Once (1.4.0): overrides that filed a remittance as a spend because "Investment" couldn't be picked are dropped. */
private const val KEY_CLEANED_140 = "cleaned_140"
/** Card OTP attempts the owner answered ("it went through" or "it didn't"). */
private const val KEY_OTP_ANSWERED = "otp_answered"
/** Imported statement periods: BANK|last4|TYPE|from|to per line. */
private const val KEY_STMT_PERIODS = "stmt_periods"
/** Alerts the owner checked after "Not on the statement" (sms ids): not flagged again. */
private const val KEY_NIS_SEEN = "nis_seen"
const val KEY_SENSITIVE_HIDDEN_AT = "sensitive_hidden_at"
/** "last_alert:{package}" -> when a bank alert was last stored from that app (millis). */
const val KEY_LAST_ALERT = "last_alert:"
/** When the notification listener last connected / disconnected (millis), for the health line in Alert apps. */
const val KEY_LISTENER_UP = "listener_up"
const val KEY_LISTENER_DOWN = "listener_down"
private const val KEY_CREDIT_PERSON = "credit_person"
/** Alert id (or minus a statement row id) -> who an unnamed payment out went to, as the owner said. */
private const val KEY_DEBIT_PERSON = "debit_person"
private const val KEY_PAYEE_REVIEW_DISMISSED = "payee_review_dismissed"
private const val KEY_NAME = "display_name"
private const val KEY_SALARY_DAY = "salary_day"
private const val KEY_SELF_NAMES = "self_names"
private const val KEY_SELF_VPAS = "self_vpas"
private const val KEY_IGNORED = "ignored_sources"
private const val KEY_RENT = "rent_payees"
private const val KEY_RENT_DISMISSED = "rent_dismissed"
private const val KEY_IMPORTED = "imported"
private const val KEY_CARD_LIMITS = "card_limits"
private const val KEY_STATEMENT_DAYS = "statement_days"
private const val KEY_BUDGET_TOTAL = "budget_total"
private const val KEY_BUDGETS = "budgets"
private const val KEY_ALERTS_SENT = "alerts_sent"
private const val KEY_SETTLED_LOANS = "settled_loans"
private const val KEY_STREAK_LIMIT = "streak_limit"
private const val KEY_GROUPS = "groups"
private const val KEY_CARD_GROUPS = "card_groups"
private const val KEY_CARD_GROUPS_DECLINED = "card_groups_declined"
private const val KEY_CARD_OF_SMS = "card_of_sms"
private const val KEY_CARD_OF_SHOP = "card_of_shop"
private const val KEY_MARKED_PAID = "marked_paid"
private const val KEY_ALERT_APPS = "alert_apps"
/** Tags in the order they were last used, most recent first, one per line. */
private const val KEY_RECENT_TAGS = "recent_tags"

/** Google Messages (RCS), Truecaller (Business Chat) and Gmail (bank emails, all accounts). */
val DEFAULT_ALERT_APPS = listOf(
    Repo.AlertApp("com.google.android.apps.messaging", "Google Messages", true),
    Repo.AlertApp("com.truecaller", "Truecaller", true),
    Repo.AlertApp("com.google.android.gm", "Gmail", true),
)
private val NL = 10.toChar().toString()

class Repo(val store: Store) {

    /** True while the first-run import is filling the inbox; detection waits until it is complete. */
    @Volatile var importing = false

    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** Store an SMS if it comes from a bank transaction sender. Returns true when it was new. */
    fun ingest(sender: String, body: String, receivedAt: Long): Boolean = ingestId(sender, body, receivedAt) != null

    /** One alert to store: sender, text, when it arrived and where from. */
    data class Incoming(val sender: String, val body: String, val receivedAt: Long, val channel: String = CHANNEL_SMS)

    /** Stores many alerts in one transaction, reading the profile once; returns how many were new. */
    fun ingestAll(items: List<Incoming>): Int {
        if (items.isEmpty()) return 0
        val profile = profile()
        val learned = store.learned()
        return store.inTransaction { items.count { store(it, profile, learned) } }
    }

    // True when [m] is a bank alert that was not stored before.
    private fun store(m: Incoming, profile: Profile, learned: List<LearnedLayout>): Boolean =
        when (SmsReader.read(m.sender, m.body, profile, learned)) {
            ReadResult.NotBank, ReadResult.Promo -> false
            else -> store.insertSmsId(m.sender, m.body, m.receivedAt, m.channel) != null
        }

    /** Per channel of a history file: what it held and how much of it was new. */
    data class ArchiveCount(val channel: String, val alerts: Int, val alertsNew: Int, val rows: Int, val rowsNew: Int)
    data class ArchiveResult(val counts: List<ArchiveCount>, val rejected: List<com.girish.expensetracker.core.Archive.Rejected>)

    /**
     * Stores a parsed history file: alerts like SMS (with their archive channel), rows as statement rows. 500 items per
     * transaction, with (done, total) progress. Importing the same file again adds nothing.
     */
    fun importArchive(file: com.girish.expensetracker.core.Archive.Parsed, onProgress: (Int, Int) -> Unit = { _, _ -> }): ArchiveResult {
        val profile = profile()
        val learned = store.learned()
        val counts = linkedMapOf<String, IntArray>() // alerts, alertsNew, rows, rowsNew
        var done = 0
        for (chunk in file.items.chunked(500)) {
            store.inTransaction {
                for (item in chunk) {
                    val c = counts.getOrPut(item.channel) { IntArray(4) }
                    when (item) {
                        is com.girish.expensetracker.core.Archive.Item.Alert -> {
                            c[0]++
                            if (store(Incoming(item.sender, item.body, item.atMillis, item.channel), profile, learned)) c[1]++
                        }
                        is com.girish.expensetracker.core.Archive.Item.Row -> {
                            c[2]++
                            c[3] += store.addStatementRows(item.source, listOf(StatementRow(item.day, item.amountPaise, item.debit, item.description, batch = "archive")))
                        }
                    }
                }
            }
            done += chunk.size
            onProgress(done, file.items.size)
        }
        // Cards and accounts first seen in the history file (an old card's alerts) are the owner's, like those found in
        // the inbox on the first run, unless the owner switched them off before. Without this their payments were
        // quietly left out until the owner found them in the accounts sheet.
        if (counts.values.any { it[1] > 0 }) {
            val ignored = lines(KEY_IGNORED)
            ProfileDetector.detect(inbox()).sources.filter { key(it.source) !in ignored }.forEach { store.track(it.source) }
        }
        return ArchiveResult(counts.map { (ch, c) -> ArchiveCount(ch, c[0], c[1], c[2], c[3]) }, file.rejected)
    }

    // ---------------------------------------------------------------- alerts from other apps' notifications

    /** An app whose notifications are read for bank alerts. */
    data class AlertApp(val pkg: String, val label: String, val enabled: Boolean)

    fun alertApps(): List<AlertApp> = store.setting(KEY_ALERT_APPS)?.split(NL)?.mapNotNull { l ->
        l.split('|').takeIf { it.size == 3 }?.let { AlertApp(it[0], it[1], it[2] == "1") }
    } ?: DEFAULT_ALERT_APPS

    fun setAlertApps(apps: List<AlertApp>) =
        store.setSetting(KEY_ALERT_APPS, apps.distinctBy { it.pkg }.joinToString(NL) { "${it.pkg}|${it.label.replace('|', ' ')}|${if (it.enabled) 1 else 0}" })

    /** What happened to one notification text, for the audit log. */
    data class NotifOutcome(
        val text: String, val sender: String?, val gate: String, val decision: String, val smsId: Long?,
        val result: ReadResult?,
    )

    /**
     * One notification text from [pkg]: bank from the text (the title is a hint), gate, re-post and same-text checks,
     * then stored like an SMS with channel "notif:{pkg}".
     */
    fun ingestNotification(pkg: String, title: String?, text: String, at: Long, from: String? = null): NotifOutcome {
        val channel = "notif:$pkg"
        if (!store.firstSeen(sha(pkg + "\u0000" + text), at)) return NotifOutcome(text, null, "-", "repost", null, null)
        // The notification of an SMS must pass the checks the SMS itself passes. A conversation under a phone number
        // is a person or an unregistered sender (banks never alert from one), and a text the SMS reader already
        // turned away stays turned away.
        val name = from?.trim().orEmpty()
        if (phoneNumber.matches(name)) return NotifOutcome(text, null, "phone-sender", "gate", null, null)
        if (store.seen(rejectedKey(text))) return NotifOutcome(text, null, "sms-rejected", "gate", null, null)
        // Titled with a sender header ("AX-SBICRD-P"): that is the real sender, promo suffix and all.
        val sender = if (SmsReader.isSenderHeader(name)) name.uppercase().takeIf { SmsReader.bankOf(it) != null }
            else com.girish.expensetracker.core.BankFromText.sender(text, title)
        sender ?: return NotifOutcome(text, null, "-", "no-bank", null, null)
        val profile = profile()
        val learned = store.learned()
        val gate = com.girish.expensetracker.core.NotifGate.check(sender, text, profile, learned)
        if (!gate.pass) return NotifOutcome(text, sender, gate.reason, "gate", null, null)
        val result = SmsReader.read(sender, text, profile, learned)
        if (store.sameTextElsewhere(text, channel, at)) return NotifOutcome(text, sender, gate.reason, "dup-text", null, result)
        val id = store.insertSmsId(sender, text, at, channel)
        return NotifOutcome(text, sender, gate.reason, if (id != null) "stored" else "dup-same-channel", id, result)
    }

    /** Saves what the owner said about [m]'s account or card; ignoring it stops it being counted anywhere. */
    fun saveSourceMeta(m: com.girish.expensetracker.core.SourceMeta) {
        val k = key(m.source)
        val wasIgnored = k in lines(KEY_IGNORED)
        store.setSourceMeta(m)
        if (m.status == com.girish.expensetracker.core.SourceStatus.IGNORED) {
            store.untrack(m.source)
            store.setSetting(KEY_IGNORED, (lines(KEY_IGNORED) + k).joinToString(NL))
        } else if (wasIgnored || m.source !in store.tracked()) {
            store.setSetting(KEY_IGNORED, (lines(KEY_IGNORED) - k).joinToString(NL))
            store.track(m.source)
        }
    }

    /** After a history import: keep [keep] (tracked, shown as past when old) and ignore [drop]. */
    fun keepOlderSources(keep: Set<Source>, drop: Set<Source>) {
        val metas = store.sourceMetas()
        keep.forEach { saveSourceMeta((metas[it] ?: com.girish.expensetracker.core.SourceMeta(it)).copy(status = com.girish.expensetracker.core.SourceStatus.AUTO)) }
        drop.forEach { saveSourceMeta((metas[it] ?: com.girish.expensetracker.core.SourceMeta(it)).copy(status = com.girish.expensetracker.core.SourceStatus.IGNORED)) }
    }

    private val phoneNumber = Regex("^\\+?[\\d\\s()\\-]{7,}$")

    private fun sha(text: String) =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    // Only a hash is kept (for 7 days), never the text: most turned-away SMS are personal.
    private fun rejectedKey(body: String) = "sms:" + sha(com.girish.expensetracker.core.SameText.normalize(body))

    /** Bumped when a notification copy is removed because its SMS was turned away, so the totals get refreshed. */
    @Volatile var removedCopies = 0
        private set

    /** Like [ingest], returning the stored SMS's id (for the quick-tag notification). */
    fun ingestId(sender: String, body: String, receivedAt: Long): Long? {
        return when (SmsReader.read(sender, body, profile(), store.learned())) {
            ReadResult.NotBank, ReadResult.Promo -> {
                // Its notification (Google Messages, Truecaller) must not get in by the other door: remember the text
                // as turned away, and remove a copy that got stored before this SMS was read.
                store.firstSeen(rejectedKey(body), receivedAt)
                if (store.dropNotifCopies(body, receivedAt) > 0) removedCopies++
                null
            }
            // Informational bank SMS are kept too: a future layout may turn them into transactions.
            else -> store.insertSmsId(sender, body, receivedAt)
        }
    }

    /** The owner's profile, entirely from settings (detected from their own SMS, then confirmed or edited). */
    fun profile(): Profile {
        val tracked = store.tracked()
        Ledger.salaryDay = store.setting(KEY_SALARY_DAY)?.toIntOrNull() ?: 28
        return Profile(
            accounts = tracked.filter { it.type == SourceType.ACCOUNT }.toSet(),
            cards = tracked.filter { it.type == SourceType.CARD }.toSet(),
            selfNames = lines(KEY_SELF_NAMES),
            selfVpas = lines(KEY_SELF_VPAS),
        )
    }

    fun owner() = Owner(
        state = store.setting(KEY_SETUP) ?: "none",
        displayName = store.setting(KEY_NAME).orEmpty(),
        salaryDay = store.setting(KEY_SALARY_DAY)?.toIntOrNull() ?: 28,
        tracked = store.tracked(),
    )

    private fun key(s: Source) = sourceKey(s)

    private fun lines(key: String) = store.setting(key)?.split('\n')?.filter { it.isNotBlank() }?.toSet() ?: emptySet()

    private fun inbox() = store.smsSince(0).map { InboxSms(it.sender, it.body, LocalDateTime.ofInstant(Instant.ofEpochMilli(it.receivedAt), zone)) }

    /** First run (after the SMS import) or an upgrade from the hardcoded version: learn the owner from their inbox once. */
    @Synchronized
    fun ensureDetected() {
        // Learn the owner only from a complete inbox: after the first import, or on upgrade from a version that had one.
        if (importing || store.setting(KEY_SETUP) != null || store.smsCount() == 0L) return
        if (store.setting(KEY_IMPORTED) == null && store.setting(KEY_NAME) == null && !upgradedInstall()) return
        detectAndSave()
    }

    /** Detects accounts, cards, self names/UPI IDs and salary day; adds to (never removes from) what is already saved. */
    @Synchronized
    fun detectAndSave(): DetectedProfile {
        val d = ProfileDetector.detect(inbox())
        val ignored = lines(KEY_IGNORED)
        d.sources.filter { key(it.source) !in ignored }.forEach { store.track(it.source) }
        store.setSetting(KEY_SELF_NAMES, (lines(KEY_SELF_NAMES) + d.selfNames).joinToString("\n"))
        store.setSetting(KEY_SELF_VPAS, (lines(KEY_SELF_VPAS) + d.selfVpas).joinToString("\n"))
        d.salaryDay?.let { if (store.setting(KEY_SALARY_DAY) == null) store.setSetting(KEY_SALARY_DAY, it.toString()) }
        d.displayName?.let { if (store.setting(KEY_NAME).isNullOrBlank()) store.setSetting(KEY_NAME, it) }
        if (store.setting(KEY_SETUP) == null) store.setSetting(KEY_SETUP, "detected")
        return d
    }

    /** Everything the inbox shows, with message counts, for the review sheet. */
    fun detectedSources(): List<DetectedSource> = ProfileDetector.detect(inbox()).sources

    fun saveOwner(keep: Set<Source>, offered: Set<Source>, displayName: String, salaryDay: Int) {
        (offered - keep).forEach { store.untrack(it) }
        store.setSetting(KEY_IGNORED, ((lines(KEY_IGNORED) - keep.map(::key).toSet()) + (offered - keep).map(::key)).joinToString("\n"))
        keep.forEach { store.track(it) }
        store.setSetting(KEY_NAME, displayName.trim())
        store.setSetting(KEY_SALARY_DAY, salaryDay.coerceIn(1, 31).toString())
        store.setSetting(KEY_SETUP, "confirmed")
    }

    /** Recompute the ledger (all stored history by default, so per-person views can go back to the first SMS). */
    fun snapshot(days: Long = 3650): Snapshot {
        ensureDetected()
        val today = LocalDate.now(zone)
        val since = today.minusDays(days)
        val sinceMillis = since.atStartOfDay(zone).toInstant().toEpochMilli()
        val profile = profile()
        val ownRules = store.rules()
        // A payee matched to one phone contact is a person (the owner's own retags still win).
        val contactNames = contactMatches()
        val rules = ownRules.withDefaults(contactNames.keys.associateWith { PayeeRules.Rule(PayeeType.PERSON, "People") })
        val ignored = lines(KEY_IGNORED)
        removeRemittanceWorkarounds()
        val overrides = store.overrides()
        val splits = store.splits()
        val settledLoans = lines(KEY_SETTLED_LOANS)
        val settledOwed = lines(KEY_SETTLED_OWED)
        val creditPerson = creditPersons()
        val debitPerson = debitPersons()
        val learned = store.learned()
        val foreign = mutableListOf<Unusual>()
        val fxDone = lines(KEY_FX_DONE)
        val dismissedRent = lines(KEY_RENT_DISMISSED)
        val rentPayees = lines(KEY_RENT).mapNotNull { l -> l.split('|').takeIf { it.size == 2 }?.let { it[0] to (it[1].toLongOrNull() ?: 0L) } }

        val cardOfSms = cardOfSms()
        val cardOfShop = cardOfShop()
        val metas = store.sourceMetas()
        // Each account or card's latest transaction day, before debit cards are moved under their accounts.
        val lastActivity = HashMap<Source, LocalDate>()
        val parserVersion = com.girish.expensetracker.core.ParseCache.version(profile, learned, zone.id, com.girish.expensetracker.BuildConfig.VERSION_CODE)
        val readings = readings(parserVersion)
        val fresh = HashMap<Long, String>()
        val rows = mutableListOf<Row>()
        val unparsed = mutableListOf<UnparsedSms>()
        val newSources = linkedMapOf<Source, String>()
        val statements = mutableListOf<CardStatement>()
        val limits = mutableListOf<LimitSeen>()

        // Level 0: the same alert stored twice (live + import with slightly different stamps, or an SMS and its
        // notification copy) is read once.
        removeMisreadCards()
        val notSpend = lines(KEY_NOT_SPEND).mapNotNull { it.toLongOrNull() }.toSet()
        val hidden = mutableListOf<UnparsedSms>()
        // Alerts the owner hid, as read: each one still claims its own statement row.
        val hiddenAlerts = mutableListOf<Pair<ParsedSms, LocalDate>>()
        val fxSeen = mutableListOf<FxSeen>()
        val alerts = com.girish.expensetracker.core.SameText.keep(store.smsSince(sinceMillis), { it.sender }, { it.body }, { it.receivedAt }, { it.channel })
        // Saved beneficiaries ("added payee Mother with A/c XX3456") name the transfers that print only an account number.
        val payeeBook = com.girish.expensetracker.core.PayeeBook.build(alerts.asSequence().map { it.sender to it.body })
        val otpAttempts = mutableListOf<com.girish.expensetracker.core.OtpAttempt>()
        for (sms in alerts) {
            val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(sms.receivedAt), zone)
            // Reading an SMS is the slow part, and its result only changes when the owner's cards or taught layouts do.
            val read = readings[sms.id] ?: com.girish.expensetracker.core.Reading(
                SmsReader.read(sms.sender, sms.body, profile, learned),
                CardFacts.statement(sms.sender, sms.body, at),
                CardFacts.limit(sms.sender, sms.body, at),
                SmsReader.bankOf(sms.sender)?.let { bank -> UnusualSpend.foreignCharge(bank, sms.body, at) },
            ).also { readings[sms.id] = it; fresh[sms.id] = com.girish.expensetracker.core.ParseCache.encode(it) }
            // "Not a spend": the owner said this alert moved no money (an offer, a scam, or a second copy of a payment).
            // It still stands for its payment on a statement, so the statement's row of it is not counted either.
            if (sms.id in notSpend) {
                hidden += UnparsedSms(sms.id, sms.sender, sms.body, at)
                (read.result as? ReadResult.Parsed)?.parsed?.let { p ->
                    hiddenAlerts += p.copy(source = metas[p.source]?.linkedTo ?: p.source) to at.toLocalDate()
                }
                continue
            }
            // Statement and limit SMS move no money but tell how each credit card stands.
            read.statement?.let { statements += it }
            read.limit?.let { limits += it }

            // A foreign-currency charge: counted in rupees from the card's limit drop when possible (after the loop),
            // else asked until the owner enters it or a statement covering that day is imported.
            if (read.result !is ReadResult.Parsed) read.foreign?.takeIf { it.key !in fxDone }?.let { fxSeen += FxSeen(sms, at, it, read.limit) }
            when (val r = read.result) {
                is ReadResult.Parsed -> {
                    // "Who was it to?": the owner named an unnamed payment out; it then reads like a payment to that name.
                    val named = com.girish.expensetracker.core.PayeeBook.apply(r.parsed, payeeBook).let { p ->
                        debitPerson[sms.id]?.takeIf { p.direction == Direction.DEBIT }?.let { p.copy(counterparty = it) } ?: p
                    }
                    var t = Classifier.classify(named, at, profile, rules)
                    // A card SMS without a card number, put on a card by the owner.
                    if (t.parsed.source.type == SourceType.CARD && t.parsed.source.last4 == UNASSIGNED) {
                        val bank = t.parsed.source.bank
                        (cardOfSms[sms.id] ?: t.parsed.counterparty?.let { cardOfShop["$bank|${normalizeName(it)}"] })
                            ?.let { d -> t = t.copy(parsed = t.parsed.copy(source = Source(bank, d, SourceType.CARD))) }
                    }
                    lastActivity.merge(t.parsed.source, t.day) { a, b -> maxOf(a, b) }
                    // A debit card linked to its account: shown under the account and counted once there.
                    metas[t.parsed.source]?.linkedTo?.let { acc -> t = t.copy(parsed = t.parsed.copy(source = acc)) }
                    val forced = overrides[sms.id]
                    if (forced != null && overridable(t)) t = applyOverride(t, forced)
                    else if (forced == null && rentPayees.any { (label, typical) -> com.girish.expensetracker.core.RentFinder.isRent(t, label, typical) }) t = t.copy(category = "Rent")
                    splits["sms:${sms.id}"]?.let { t = t.copy(splitWith = it) }
                    // "Paid on their behalf": a credit the owner put under a person (the payer's name differs).
                    creditPerson[sms.id]?.let { label ->
                        if (t.parsed.direction == Direction.CREDIT) t = t.copy(
                            parsed = t.parsed.copy(counterparty = label), kind = Kind.PERSON_CREDIT, payeeType = PayeeType.PERSON, category = "Paid back",
                        )
                    }
                    // A loan settled by hand: neither spend nor still owed.
                    if (t.kind == Kind.LENT && sms.id.toString() in settledLoans) t = t.copy(kind = Kind.REPAID, category = "Lent · settled")
                    rows += Row(t, sms.id, null, sms.body, sms.channel)
                }
                // A foreign-currency charge is handled as such (counted from the limit, or asked in rupees), not as unread.
                is ReadResult.Unparsed -> if (read.foreign == null) unparsed += UnparsedSms(sms.id, sms.sender, sms.body, at)
                // A card OTP proves a payment was attempted; it is checked against the spends below.
                ReadResult.Informational -> if (sms.channel == CHANNEL_SMS)
                    com.girish.expensetracker.core.OtpWatch.parse(SmsReader.bankOf(sms.sender), sms.body, at, sms.id)?.let { otpAttempts += it }
                is ReadResult.UnknownSource -> if (key(r.parsed.source) !in ignored) newSources.putIfAbsent(r.parsed.source, sms.body)
                else -> Unit
            }
        }
        // A balanced card statement PDF says what the bill was, which beats an SMS that was missed or misread.
        for (p in statementPeriods()) if (p.source.type == SourceType.CARD && p.totalDuePaise != null) {
            statements += CardStatement(p.source.bank, p.source.last4, p.to, p.totalDuePaise, null, p.dueDate, fromPdf = true)
        }

        // New readings are saved, so the next start (and every refresh) skips reading them again.
        if (fresh.isNotEmpty()) store.saveParsed(parserVersion, fresh)

        // Foreign-currency charges. A card alert that also prints the available limit is counted in rupees when the
        // limit's drop since the card's previous alert (within 2 days) is a believable rate for that currency. The
        // rest are asked in rupees until the owner enters them or a statement covering that day is imported.
        val periods = statementPeriods()
        for (fx in fxSeen) {
            val day = fx.at.toLocalDate()
            val bank = SmsReader.bankOf(fx.sms.sender) ?: continue
            val card = fx.limit?.let { Source(bank, it.digits.takeLast(4), SourceType.CARD) }
            val rupees = fx.limit?.let { com.girish.expensetracker.core.ForeignRupees.fromLimits(fx.charge.title, it, limits) }
            if (card != null && rupees != null && profile.isKnown(card)) {
                val parsed = ParsedSms(Template.GENERIC_CARD_SPENT, Direction.DEBIT, rupees, card,
                    com.girish.expensetracker.core.ForeignRupees.merchant(fx.sms.body), day, null, fx.sms.body)
                var t = Classifier.classify(parsed, fx.at, profile, rules)
                metas[card]?.linkedTo?.let { acc -> t = t.copy(parsed = t.parsed.copy(source = acc)) }
                overrides[fx.sms.id]?.let { f -> if (overridable(t)) t = applyOverride(t, f) }
                splits["sms:${fx.sms.id}"]?.let { t = t.copy(splitWith = it) }
                lastActivity.merge(card, day) { a, b -> maxOf(a, b) }
                rows += Row(t, fx.sms.id, null, fx.sms.body, fx.sms.channel)
                continue
            }
            val covered = periods.any { p -> p.source.bank == bank && p.source.type == SourceType.CARD && day in p.from..p.to }
            if (!covered && !day.isBefore(today.minusDays(FX_ASK_DAYS))) foreign += fx.charge
        }

        val manuals = store.manualSince(since)
        for (m in manuals) {
            val parsed = ParsedSms(Template.MANUAL, Direction.DEBIT, m.amountPaise, CASH, m.note, m.day, null, m.category)
            val typedAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(m.createdAt), zone)
            // Something a friend paid on an earlier day comes before that day's transfers, so the owner's payment back
            // settles it even when the entry was typed afterwards.
            val at = if (m.owedTo != null && typedAt.toLocalDate() > m.day) m.day.atStartOfDay() else typedAt
            var t = Classifier.classify(parsed, at, profile, rules)
            splits["cash:${m.id}"]?.let { t = t.copy(splitWith = it) }
            // "They paid for me": the owner's spend, and owed to that person until paid back (or marked paid).
            if (m.owedTo != null && m.id.toString() !in settledOwed) t = t.copy(owedTo = SplitShare(m.owedTo, m.amountPaise, m.owedLabel))
            rows += Row(t, null, m.id, null, "cash")
        }

        // Dedupe level 1b: one payment sent as two differently worded alerts, one of them naming nobody (DCB does
        // this). Done before statement rows are matched, so the statement row meets the copy that is kept.
        com.girish.expensetracker.core.TwoWordings.apply(rows.toList(), { it.txn }, { it.channel }, { it.rawBody.orEmpty() }).let { rows.clear(); rows += it }

        // Imported statement rows fill history and what alerts never reported (SBI credits, email-only card spends).
        val groups = cardGroups()
        // Foreign charges the owner entered in rupees, by cash entry id: replaced by the card statement's own row
        // of that charge (the exact rupees), so it is never counted twice.
        val fxLinks = fxLinks()
        val manualById = manuals.associateBy { it.id }
        val replacedManual = HashSet<Long>()
        // The same payment in two imports (a CSV and later the PDF of one month) is one payment: a row with a twin
        // from another import (same account or card, direction and amount, a day apart at most) is dropped. Rows of
        // one import are all kept: two equal metro taps on a day are two payments.
        class StmtEntry(val s: StatementRow, val src: Source) { var claimed = false }
        val facts = HashMap<Triple<String, Boolean, Long>, MutableList<StmtEntry>>()
        val stmtRows = mutableListOf<Pair<Source, StatementRow>>()
        val twins = mutableListOf<Pair<Source, StatementRow>>()
        for ((rowSource, s) in store.statementRowsSince(since)) {
            lastActivity.merge(rowSource, s.day) { a, b -> maxOf(a, b) }
            val source = metas[rowSource]?.linkedTo ?: rowSource
            val list = facts.getOrPut(Triple(source.bank, s.debit, s.amountPaise)) { mutableListOf() }
            val twin = list.firstOrNull { e ->
                !e.claimed && e.s.batch != s.batch && sameStatementSource(e.src, source, groups) &&
                    kotlin.math.abs(e.s.day.toEpochDay() - s.day.toEpochDay()) <= 1
            }
            if (twin != null) { twin.claimed = true; twins += source to s; continue }
            list += StmtEntry(s, source)
            stmtRows += source to s
        }
        // Each statement row is matched one to one with an alert of the same account or card, direction and amount:
        // by the bank reference when the description holds it, then the exact card, then the nearest day (2 days for
        // accounts, 3 for cards, which post later). Rows stored before 1.4.0 (no import batch) keep the old rule, so
        // history doesn't change: skipped whenever such an alert is near, without using it up.
        val alertIdx = HashMap<Triple<String, Direction, Long>, MutableList<Int>>()
        rows.forEachIndexed { i, r -> if (r.channel != "cash") alertIdx.getOrPut(Triple(r.txn.parsed.source.bank, r.txn.parsed.direction, r.txn.amountPaise)) { mutableListOf() } += i }
        val used = HashSet<Int>()
        fun alertFor(source: Source, s: StatementRow, legacy: Boolean): Int? {
            val dir = if (s.debit) Direction.DEBIT else Direction.CREDIT
            val window = if (source.type == SourceType.CARD) 3L else 2L
            return alertIdx[Triple(source.bank, dir, s.amountPaise)]?.filter { i ->
                (legacy || i !in used) && sameStatementSource(rows[i].txn.parsed.source, source, groups) &&
                    kotlin.math.abs(rows[i].txn.day.toEpochDay() - s.day.toEpochDay()) <= window
            }?.minWithOrNull(compareBy<Int>(
                { i -> if (rows[i].txn.parsed.ref?.let { ref -> ref.length >= 6 && ref in s.description } == true) 0 else 1 },
                { i -> if (rows[i].txn.parsed.source == source) 0 else 1 },
                { i -> kotlin.math.abs(rows[i].txn.day.toEpochDay() - s.day.toEpochDay()) },
                { i -> com.girish.expensetracker.core.FactDedupe.rank(rows[i].channel) },
            ))
        }
        // A row dropped as a twin of an older import is still the statement showing that payment: its alert counts as
        // on the statement (else a legacy twin, which uses nothing up, leaves the alert flagged "Not on the statement").
        for ((source, s) in twins) if (s.batch.isNotEmpty()) alertFor(source, s, legacy = false)?.let { used += it }
        for ((source, s) in stmtRows) {
            val dir = if (s.debit) Direction.DEBIT else Direction.CREDIT
            val legacy = s.batch.isEmpty()
            val match = alertFor(source, s, legacy)
            if (match != null) { if (!legacy) used += match; continue }
            // An alert the owner hid (a duplicate, an offer) still stands for this row: the row isn't counted either.
            val window = if (source.type == SourceType.CARD) 3L else 2L
            val hiddenTwin = hiddenAlerts.indexOfFirst { (p, d) ->
                p.direction == dir && p.amountPaise == s.amountPaise && p.source.bank == source.bank &&
                    sameStatementSource(p.source, source, groups) && kotlin.math.abs(d.toEpochDay() - s.day.toEpochDay()) <= window
            }
            if (hiddenTwin >= 0) { hiddenAlerts.removeAt(hiddenTwin); continue }
            // A foreign charge entered in rupees: the statement's row is the same charge at the exact amount.
            val fxCategory = if (s.debit && source.type == SourceType.CARD) fxLinks.entries.firstOrNull { (id, l) ->
                val m = manualById[id]
                m != null && id !in replacedManual && l.bank == source.bank &&
                    (l.last4 == source.last4 || sameStatementSource(Source(l.bank, l.last4, SourceType.CARD), source, groups)) &&
                    kotlin.math.abs(m.day.toEpochDay() - s.day.toEpochDay()) <= 4 &&
                    kotlin.math.abs(m.amountPaise - s.amountPaise) <= m.amountPaise / 8
            }?.let { (id, _) -> replacedManual += id; manualById.getValue(id).category } else null
            if (-s.id in notSpend) { hidden += UnparsedSms(-s.id, "Statement · ${source.bank}", s.description, s.day.atTime(12, 0)); continue }
            val other = com.girish.expensetracker.core.StatementCsv.payee(s.description, s.debit)
            val parsed = ParsedSms(if (s.debit) Template.STATEMENT_DEBIT else Template.STATEMENT_CREDIT, dir, s.amountPaise, source, other, s.day, null, s.description)
            val named = com.girish.expensetracker.core.PayeeBook.apply(parsed, payeeBook).let { p ->
                debitPerson[-s.id]?.takeIf { p.direction == Direction.DEBIT }?.let { p.copy(counterparty = it) } ?: p
            }
            var t = Classifier.classify(named, s.day.atTime(12, 0), profile, rules)
            fxCategory?.let { c -> if (overrides[-s.id] == null && overridable(t)) t = applyOverride(t, null to c) }
            overrides[-s.id]?.let { f -> if (overridable(t)) t = applyOverride(t, f) }
            splits["stmt:${s.id}"]?.let { t = t.copy(splitWith = it) }
            creditPerson[-s.id]?.let { label ->
                if (t.parsed.direction == Direction.CREDIT) t = t.copy(
                    parsed = t.parsed.copy(counterparty = label), kind = Kind.PERSON_CREDIT, payeeType = PayeeType.PERSON, category = "Paid back",
                )
            }
            if (t.kind == Kind.LENT && (-s.id).toString() in settledLoans) t = t.copy(kind = Kind.REPAID, category = "Lent · settled")
            rows += Row(t, null, null, s.description, "stmt", stmtId = s.id)
        }
        val matchedAlerts = used.map { rows[it].txn }
        if (replacedManual.isNotEmpty()) rows.removeAll { it.manualId in replacedManual }

        // Family by default: a payment to someone who holds an add-on card on the owner's statement (mother, brother)
        // is money to family, not the owner's spend, until the owner files it otherwise.
        val familyKeys = stmtRows.mapNotNull { (_, s) -> s.description.substringAfter(com.girish.expensetracker.core.StatementText.ADDON_MARK, "").trim().takeIf { it.isNotEmpty() } }
            .mapNotNull { familyKey(it) }.toSet()
        if (familyKeys.isNotEmpty()) for (i in rows.indices) {
            val r = rows[i]; val t = r.txn
            val id = r.smsId ?: r.stmtId?.let { -it }
            if (t.kind == Kind.SPEND && t.payeeType == PayeeType.PERSON && t.category == "People" && (id == null || id !in overrides) &&
                familyKey(t.parsed.counterparty.orEmpty()) in familyKeys) rows[i] = r.copy(txn = t.copy(category = com.girish.expensetracker.core.Ledger.FAMILY))
        }
        rows.sortBy { it.txn.receivedAt }
        // Match by object identity: two real identical SIPs are equal as data but are separate payments.
        val rowByParsed = java.util.IdentityHashMap<ParsedSms, Row>().apply { rows.forEach { put(it.txn.parsed, it) } }
        val l1 = Dedupe.apply(rows.map { it.txn }).map { k -> rowByParsed.getValue(k.parsed).copy(txn = k) }
        // Level 2: the same payment reported on two channels is kept once, from the best channel.
        val l2 = com.girish.expensetracker.core.FactDedupe.apply(l1, { it.txn }, { it.channel })
        val kept = l2.kept.mapIndexed { i, r -> l2.alsoVia[i]?.let { r.copy(alsoVia = it) } ?: r }
        // Money moving between the owner's own accounts and cards is a transfer, not spend or income.
        val pairIdx = mutableListOf<Pair<Int, Int>>()
        val paired = com.girish.expensetracker.core.Transfers.pair(
            kept.map { it.txn },
            isOwn = profile::isKnown,
            // The owner's filing (of an alert or a statement row) is never re-paired.
            locked = { i -> (kept[i].smsId ?: kept[i].stmtId?.let { -it })?.let(overrides::containsKey) == true },
            onPair = { d, c -> pairIdx += d to c },
        )
        // Loans and splits: paybacks from someone who owes money settle it instead of reducing spend.
        val owe = Owe.settle(paired)
        val returned = lines(KEY_RETURNED)
        val deduped = kept.zip(owe.txns) { r, t ->
            val back = t.kind == Kind.PERSON_CREDIT && (r.smsId ?: r.stmtId?.let { -it })?.toString() in returned
            r.copy(txn = if (back) t.copy(plainInPaise = 0) else t)
        }
        val transferPairs = pairIdx.map { (d, c) -> TransferPair(deduped[d], deduped[c], kept[d].txn) }.sortedByDescending { it.debit.txn.day }
        // Debit cards shown under their account: their OTPs are answered by the account's spends.
        val linkedCards = metas.values.mapNotNull { m -> m.linkedTo?.let { acc -> acc to m.source.last4 } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
        val otpMissing = com.girish.expensetracker.core.OtpWatch.missing(otpAttempts, deduped.map { it.txn }, LocalDateTime.now(zone), lines(KEY_OTP_ANSWERED), linkedCards)
        val notInStatement = notInStatement(deduped, matchedAlerts, statementPeriods(), lines(KEY_NIS_SEEN), groups)
        // Asked once: a payment the owner named, filed (this payment or every one to the name) is never asked again.
        val askAbout = deduped.filter { r ->
            val t = r.txn
            val id = r.smsId ?: r.stmtId?.let { -it } ?: return@filter false
            if (id in overrides || id in debitPerson) return@filter false
            when {
                com.girish.expensetracker.core.Remittance.isRemittanceTxn(t) ->
                    !t.day.isBefore(today.minusDays(60)) && rules.lookup(t.parsed.counterparty.orEmpty()) == null
                com.girish.expensetracker.core.Unnamed.isUnnamed(t) -> !t.day.isBefore(today.minusDays(30))
                else -> false
            }
        }

        return Snapshot(
            rows = deduped,
            transferPairs = transferPairs,
            otpMissing = otpMissing,
            notInStatement = notInStatement,
            askAbout = askAbout,
            dismissedLooks = lines(KEY_LOOK_DISMISSED),
            unparsed = unparsed.reversed(),
            hidden = hidden.reversed(),
            newSources = newSources.map { (s, body) -> NewSource(s, body) },
            today = today,
            owner = owner(),
            rentCandidates = com.girish.expensetracker.core.RentFinder.find(deduped.map { it.txn }).filter { it.key !in dismissedRent },
            statements = statements,
            limitsSeen = limits,
            plan = plan(),
            debts = owe.debts,
            iOwe = owe.iOwe,
            foreign = foreign,
            tags = store.tags(),
            trips = store.trips(),
            recentTags = recentTags(),
            sourceMeta = metas,
            collapses = l2.collapses.map { it.kept to it.dropped },
            lastActivity = lastActivity,
            contactNames = contactNames,
            payeeReview = if (store.setting(KEY_PAYEE_REVIEW_DISMISSED) == "1") emptyList()
                else com.girish.expensetracker.core.PayeeReviews.of(deduped.map { it.txn }, { ownRules.lookup(it) != null }, contactNames.keys, today),
            ignored = (ignored.mapNotNull(com.girish.expensetracker.core.SourceMeta::parseKey) +
                metas.values.filter { it.status == com.girish.expensetracker.core.SourceStatus.IGNORED }.map { it.source }).toSet(),
        )
    }

    /**
     * "Not a transfer": both alerts are pinned as the owner's own choice, so pairing never touches them again; the
     * debit goes back to what it read as before pairing (a spend in its old category).
     */
    fun notTransfer(p: TransferPair) {
        (p.debit.smsId ?: p.debit.stmtId?.let { -it })?.let { store.setOverride(it, p.before.category.takeIf { c -> c != "Transfer" && c != "Card bill" } ?: "Uncategorised", p.before.payeeType) }
        (p.credit.smsId ?: p.credit.stmtId?.let { -it })?.let { store.setOverride(it, "Paid back", PayeeType.PERSON) }
    }

    // ---------------------------------------------------------------- filing a payment, statements, OTPs

    /** Debits the owner can file as something else: spends, loans, investments, own transfers (not card bills). */
    private fun overridable(t: Txn): Boolean = t.parsed.direction == Direction.DEBIT && when (t.kind) {
        Kind.SPEND, Kind.LENT, Kind.INVESTMENT_LUMPSUM, Kind.INVESTMENT_SIP, Kind.SUBSCRIPTION -> true
        Kind.TRANSFER -> t.category != "Card bill"
        else -> false
    }

    /** The owner's filing: the category, and the kind it implies (Lent, Investment, Transfer, else a spend). */
    private fun applyOverride(t: Txn, forced: Pair<PayeeType?, String>): Txn = t.copy(
        category = forced.second, payeeType = forced.first ?: t.payeeType, kind = Classifier.kindFor(forced.second),
    )

    /**
     * A statement row and an alert are about the same account or card. A card statement also covers the cards it is
     * billed with (a card group: add-on or shared-limit cards on one statement) and card alerts without digits ("?",
     * "*"); a separately billed card of the same bank is not covered.
     */
    private fun sameStatementSource(alert: Source, stmt: Source, groups: List<CardGroup>): Boolean {
        if (stmt.type != SourceType.CARD) return alert == stmt
        if (alert.type != SourceType.CARD || alert.bank != stmt.bank) return false
        if (alert.last4 == stmt.last4) return true
        val loose = setOf(UNASSIGNED, "*")
        if (alert.last4 in loose || stmt.last4 in loose) return true
        return groups.any { g -> g.bank == stmt.bank && g.cards.any { it.last4 == alert.last4 } && g.cards.any { it.last4 == stmt.last4 } }
    }

    /** Same account, or two cards of one bank (one of them possibly without digits): a matched alert's copy on another channel. */
    private fun sameSourceLoose(a: Source, b: Source): Boolean =
        a == b || (a.type == SourceType.CARD && b.type == SourceType.CARD && a.bank == b.bank && (a.last4 in setOf(UNASSIGNED, "*") || b.last4 in setOf(UNASSIGNED, "*")))

    /** A statement period that was imported. */
    data class StatementPeriod(val source: Source, val from: LocalDate, val to: LocalDate, val totalDuePaise: Long? = null, val dueDate: LocalDate? = null)

    fun statementPeriods(): List<StatementPeriod> = lines(KEY_STMT_PERIODS).mapNotNull { l ->
        val p = l.split('|')
        if (p.size < 5) return@mapNotNull null
        val type = runCatching { SourceType.valueOf(p[2]) }.getOrNull() ?: return@mapNotNull null
        val from = runCatching { LocalDate.parse(p[3]) }.getOrNull() ?: return@mapNotNull null
        val to = runCatching { LocalDate.parse(p[4]) }.getOrNull() ?: return@mapNotNull null
        StatementPeriod(Source(p[0], p[1], type), from, to, p.getOrNull(5)?.toLongOrNull(), p.getOrNull(6)?.let { runCatching { LocalDate.parse(it) }.getOrNull() })
    }

    /**
     * Alerts (SMS or notification) inside an imported statement's period that no statement row matched: the payment
     * may have failed or been reversed. Card statements leave out the last 3 days (posting runs late).
     */
    private fun notInStatement(rows: List<Row>, matched: List<Txn>, periods: List<StatementPeriod>, seen: Set<String>, groups: List<CardGroup>): List<Row> {
        if (periods.isEmpty()) return emptyList()
        val byKey = matched.groupBy { Triple(it.parsed.source.bank, it.parsed.direction, it.amountPaise) }
        return rows.filter { r ->
            val id = r.smsId ?: return@filter false
            if (id.toString() in seen || r.txn.kind == Kind.TRANSFER && r.txn.category == "Card bill") return@filter false
            val src = r.txn.parsed.source
            val inPeriod = periods.any { p ->
                sameStatementSource(src, p.source, groups) && r.txn.day >= p.from && r.txn.day <= (if (p.source.type == SourceType.CARD) p.to.minusDays(3) else p.to)
            }
            inPeriod && byKey[Triple(src.bank, r.txn.parsed.direction, r.txn.amountPaise)].orEmpty()
                .none { sameSourceLoose(it.parsed.source, src) && kotlin.math.abs(it.day.toEpochDay() - r.txn.day.toEpochDay()) <= 3 }
        }.sortedByDescending { it.txn.receivedAt }
    }

    /** "Checked it" on a "Not on the statement" flag: it isn't flagged again. */
    fun nisSeen(smsId: Long) = store.setSetting(KEY_NIS_SEEN, (lines(KEY_NIS_SEEN) + smsId.toString()).joinToString(NL))

    /**
     * Stores a statement read from a PDF (or CSV) under [source], and remembers the period it covers. Identical rows in
     * one statement (two equal metro taps on a day) are both kept: the second gets " #2". Importing the same statement
     * again adds nothing.
     */
    fun importStatement(source: Source, rows: List<com.girish.expensetracker.core.CsvRow>, from: LocalDate?, to: LocalDate?, totalDuePaise: Long? = null, dueDate: LocalDate? = null): Int {
        val batch = "import:${System.currentTimeMillis()}"
        val seen = HashMap<String, Int>()
        val stored = rows.map { r ->
            val k = "${r.day}|${r.amountPaise}|${r.debit}|${r.description}"
            val n = seen.merge(k, 1, Int::plus)!!
            StatementRow(r.day, r.amountPaise, r.debit, if (n == 1) r.description else "${r.description} #$n", batch = batch)
        }
        val added = store.addStatementRows(source, stored)
        if (from != null && to != null) {
            val line = "${source.bank}|${source.last4}|${source.type}|$from|$to" +
                (if (totalDuePaise != null) "|$totalDuePaise|${dueDate ?: ""}" else "")
            store.setSetting(KEY_STMT_PERIODS, (lines(KEY_STMT_PERIODS) + line).joinToString(NL))
        }
        return added
    }

    /** "GRACE P", "Ms.Grace", "JOHNK U" -> the first 5 letters of the first name ("grace", "johnk"). */
    private fun familyKey(name: String): String? =
        name.lowercase().replace(Regex("^(?:mr|mrs|ms|dr)\\.?\\s*"), "").split(Regex("[^a-z]+")).firstOrNull { it.length >= 4 }?.take(5)?.takeIf { it.length >= 4 }

    fun imports(): List<Store.ImportBatch> = store.importBatches()

    /** Takes an import back out: its rows, and the period it added (so its alerts aren't checked against it). */
    fun removeImport(b: Store.ImportBatch): Int {
        val removed = store.deleteStatementBatch(b.batch)
        val keep = lines(KEY_STMT_PERIODS).filterNot { l ->
            val p = l.split('|')
            p.size >= 5 && p[0] == b.source.bank && p[1] == b.source.last4 && p[2] == b.source.type.name &&
                runCatching {
                    kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(p[3]), b.from)) <= 31 &&
                        kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(p[4]), b.to)) <= 31
                }.getOrDefault(false)
        }
        store.setSetting(KEY_STMT_PERIODS, keep.joinToString(NL))
        return removed
    }

    /** The owner's answer on a card OTP with no spend alert: [wentThrough] stores the spend. */
    fun answerOtp(a: com.girish.expensetracker.core.OtpAttempt, wentThrough: Boolean) {
        if (wentThrough) {
            val code = SmsReader.codeFor(a.bank) ?: a.bank
            store.insertSmsId("NT-$code-T", com.girish.expensetracker.core.OtpWatch.spendText(a), a.at.atZone(zone).toInstant().toEpochMilli(), CHANNEL_FROM_OTP)
        }
        store.setSetting(KEY_OTP_ANSWERED, (lines(KEY_OTP_ANSWERED) + a.key).joinToString(NL))
    }

    /**
     * Once: before 1.4.0 a foreign remittance could only be filed as a spend category, so the owner's workaround
     * (Bills & EMI, Uncategorised) is dropped and the remittance reads as an investment.
     */
    private fun removeRemittanceWorkarounds() {
        if (store.setting(KEY_CLEANED_140) == "1") return
        val forced = store.overrides()
        if (forced.isNotEmpty()) {
            val bodies = store.smsSince(0).filter { it.id in forced }.associate { it.id to it.body }
            for ((id, f) in forced) {
                val body = bodies[id] ?: continue
                if (com.girish.expensetracker.core.Remittance.isRemittance(body) && f.second in setOf("Bills & EMI", "Uncategorised")) store.deleteOverride(id)
            }
        }
        store.setSetting(KEY_CLEANED_140, "1")
    }

    /** File one payment (an alert or a statement row) as [category]. */
    fun overrideRow(row: Row, category: String, type: PayeeType?) {
        val id = row.smsId ?: row.stmtId?.let { -it } ?: return
        store.setOverride(id, category, type)
    }

    /**
     * A filing file (first line "# spend filing"): many past payments filed at once, as if tapped one by one.
     * Lines: "row|<id>|<category>" (id: an alert's id, or minus a statement row's id), "rule|<payee>|PERSON or
     * MERCHANT|<category>", "split|<id>|<name>|<rupees>|<label>[|settled]" (others' shares; repeat for more), "notspend|<id>",
     * "trip|<name>|<from>|<to>" (ISO dates), "tag|<id>|<tag>" (a cash entry: "tag|cash:<id>|<tag>"),
     * "back|<id>" (money in that is a return: it lowers spend), "unsplit|<id>" (the whole payment is the owner's again).
     */
    fun applyFiling(text: String): String {
        var rows = 0; var rules = 0; var splits = 0; var skipped = 0
        val shares = linkedMapOf<String, MutableList<SplitShare>>()
        for (raw in text.lines().drop(1)) {
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith("#")) continue
            val f = l.split('|').map { it.trim() }
            val id = f.getOrNull(1)?.toLongOrNull()
            when {
                f[0] == "row" && id != null && f.size >= 3 -> { store.setOverride(id, f[2], null); rows++ }
                f[0] == "rule" && f.size >= 4 -> {
                    val type = runCatching { PayeeType.valueOf(f[2]) }.getOrNull()
                    if (type == null) skipped++ else { store.setRule(f[1], type, f[3]); rules++ }
                }
                f[0] == "split" && id != null && f.size >= 4 -> {
                    val paise = f[3].replace(",", "").toBigDecimalOrNull()?.movePointRight(2)?.toLong()
                    if (paise == null || paise <= 0) skipped++
                    else shares.getOrPut(if (id < 0) "stmt:${-id}" else "sms:$id") { mutableListOf() } +=
                        SplitShare(f[2], paise, f.getOrNull(4)?.ifEmpty { null }, settled = f.getOrNull(5) == "settled")
                }
                f[0] == "notspend" && id != null -> { markNotSpend(id); rows++ }
                f[0] == "tag" && id != null && f.size >= 3 -> { store.setTag(if (id < 0) "stmt:${-id}" else "sms:$id", f[2]); rows++ }
                f[0] == "tag" && f.size >= 3 && CASH_KEY.matches(f[1]) -> { store.setTag(f[1], f[2]); rows++ }
                f[0] == "back" && id != null -> { store.setSetting(KEY_RETURNED, (lines(KEY_RETURNED) + id.toString()).distinct().joinToString(NL)); rows++ }
                f[0] == "unsplit" && id != null -> { store.setSplit(if (id < 0) "stmt:${-id}" else "sms:$id", emptyList()); rows++ }
                f[0] == "trip" && f.size >= 4 -> {
                    val from = runCatching { LocalDate.parse(f[2]) }.getOrNull()
                    val to = runCatching { LocalDate.parse(f[3]) }.getOrNull()
                    if (from == null || to == null || store.trips().any { it.name == f[1] }) skipped++ else { store.addTrip(f[1], from, to); rows++ }
                }
                else -> skipped++
            }
        }
        shares.forEach { (k, v) -> store.setSplit(k, v); splits++ }
        return "Filed $rows payments, $rules payees, $splits splits" + if (skipped > 0) " ($skipped lines not understood)" else ""
    }

    fun isFiling(text: String): Boolean = text.trimStart().startsWith("# spend filing", ignoreCase = true)

    /** "Not a spend" for an alert or a statement row. */
    fun markNotSpendRow(row: Row) { (row.smsId ?: row.stmtId?.let { -it })?.let(::markNotSpend) }

    /**
     * Brings back a ledger from Spend's own Export CSV. Cash rows become cash entries (an identical one is not added
     * twice); every other row becomes a statement row on its account or card, which is skipped wherever an SMS
     * already covers it, so importing before or after the inbox re-import gives the same totals.
     */
    fun restoreExport(text: String): String {
        val r = com.girish.expensetracker.core.SpendExport.parse(text)
        val cash = r.rows.filter { it.source == null && it.debit }
        val have = store.manualSince(cash.minOfOrNull { it.day } ?: LocalDate.now()).map { Triple(it.day, it.amountPaise, it.note) }.toHashSet()
        var cashAdded = 0
        for (e in cash) {
            val note = e.payee.ifBlank { "Cash" }
            if (have.add(Triple(e.day, e.amountPaise, note))) {
                store.addManual(e.day, e.amountPaise, note, e.category.ifBlank { "Uncategorised" }); cashAdded++
            }
        }
        var bankAdded = 0
        r.rows.filter { it.source != null }.groupBy { it.source!! }.forEach { (src, list) ->
            bankAdded += store.addStatementRows(src, list.map { StatementRow(it.day, it.amountPaise, it.debit, it.payee.ifBlank { com.girish.expensetracker.core.Classifier.EXPORT_PLACEHOLDER }, batch = "export") })
        }
        return "Restored ${bankAdded + cashAdded} of ${r.rows.size} rows ($cashAdded cash). Payments your SMS already cover are not counted twice." +
            (if (r.skipped > 0) " ${r.skipped} unreadable rows skipped." else "")
    }

    /** A foreign charge entered in rupees: its flag goes away. */
    fun foreignEntered(key: String) = store.setSetting(KEY_FX_DONE, (lines(KEY_FX_DONE) + key).joinToString("\n"))

    /**
     * The owner entered a foreign charge in rupees: a cash entry now, linked to the card so that the card statement's
     * own row of the charge (the exact rupees) replaces it once imported.
     */
    fun enterForeign(charge: Unusual, day: LocalDate, paise: Long, note: String, category: String): Long {
        val id = store.addManual(day, paise, note, category)
        val bank = Regex("On your (\\w+) card").find(charge.text)?.groupValues?.get(1)
        if (id > 0 && bank != null) {
            val last4 = Regex("\\bcard (\\d{4})\\b").find(charge.text)?.groupValues?.get(1) ?: UNASSIGNED
            store.setSetting(KEY_FX_LINKS, (lines(KEY_FX_LINKS) + "$id|$bank|$last4").joinToString(NL))
        }
        foreignEntered(charge.key)
        return id
    }

    private fun fxLinks(): Map<Long, FxLink> = lines(KEY_FX_LINKS).mapNotNull { l ->
        val p = l.split('|')
        p.getOrNull(0)?.toLongOrNull()?.takeIf { p.size == 3 }?.let { it to FxLink(p[1], p[2]) }
    }.toMap()

    /** "Dismiss" on a Worth-a-look card: kept in settings, so a restored backup doesn't bring it back. */
    fun dismissLook(key: String) = store.setSetting(KEY_LOOK_DISMISSED, (lines(KEY_LOOK_DISMISSED) + key).joinToString(NL))

    /** "Not a spend": this alert is never counted again (undo from More -> Hidden payments). */
    fun markNotSpend(smsId: Long) = store.setSetting(KEY_NOT_SPEND, (lines(KEY_NOT_SPEND) + smsId.toString()).joinToString("\n"))

    fun restoreNotSpend(smsId: Long) = store.setSetting(KEY_NOT_SPEND, (lines(KEY_NOT_SPEND) - smsId.toString()).joinToString("\n"))

    /**
     * Once: 1.2.3-1.2.7 rebuilt offers shown by other apps (Google Messages) as SBI Card spends. Those rows hold the
     * rebuilt sentence, not a bank's text, and only Truecaller draws transaction cards, so they are removed.
     */
    private fun removeMisreadCards() {
        if (store.setting(KEY_CLEANED_128) == "1") return
        store.writableDatabase.execSQL(
            "DELETE FROM sms WHERE channel LIKE 'notif:%' AND channel != 'notif:com.truecaller' " +
                "AND body LIKE 'Rs.% spent on your % Credit Card % on __/__/__.%' AND length(body) < 140 AND body NOT LIKE '%not done by you%'"
        )
        store.setSetting(KEY_CLEANED_128, "1")
    }

    /** Payee label -> the phone contact's saved name (matched on the device; only matches are kept). */
    fun contactMatches(): Map<String, String> = com.girish.expensetracker.core.ContactMatch.decode(store.setting(KEY_CONTACT_MATCHES))

    fun saveContactMatches(m: Map<String, String>) = store.setSetting(KEY_CONTACT_MATCHES, com.girish.expensetracker.core.ContactMatch.encode(m))

    /** "Shop or person?" answers: each saved as a payee rule; the review card is gone once dismissed. */
    fun answerPayees(shops: Collection<String>, persons: Collection<String>) {
        shops.forEach { store.setRule(it, PayeeType.MERCHANT, com.girish.expensetracker.core.PayeeGuess.category(it) ?: "Uncategorised") }
        persons.forEach { store.setRule(it, PayeeType.PERSON, "People") }
    }

    fun dismissPayeeReview() = store.setSetting(KEY_PAYEE_REVIEW_DISMISSED, "1")

    /** Save a layout taught from an unread SMS; that SMS and every later one like it are read from now on. */
    fun teach(layout: LearnedLayout) = store.addLearned(layout)

    fun setTag(row: Row, tag: String) { setTags(listOf(row), tag) }

    /** The same tag on several payments (blank removes it), in the spelling already in use. Returns it as saved. */
    fun setTags(rows: List<Row>, tag: String): String = tagKeys(rows.mapNotNull(Row::key), tag)

    /** Tag a cash entry just added. */
    fun tagCash(id: Long, tag: String) { if (tag.isNotBlank()) tagKeys(listOf("cash:$id"), tag) }

    private fun tagKeys(keys: List<String>, tag: String): String {
        val saved = if (tag.isBlank()) "" else com.girish.expensetracker.core.Tags.canonical(tag, store.trips().map { it.name } + store.tags().values)
        keys.forEach { store.setTag(it, saved) }
        if (saved.isNotEmpty()) store.setSetting(KEY_RECENT_TAGS, com.girish.expensetracker.core.Tags.touch(recentTags(), saved).joinToString("\n"))
        return saved
    }

    /** Undo of [setTags]: each payment back to the tag it had. */
    fun restoreTags(before: Map<String, String?>) = before.forEach { (key, tag) -> store.setTag(key, tag.orEmpty()) }

    /** Last used first ([lines] is a set, which keeps the order they were written in). */
    fun recentTags(): List<String> = lines(KEY_RECENT_TAGS).toList()

    /** File several payments as [category], each on its own (no rule for the payee). Returns what undoes it. */
    fun fileAll(rows: List<Row>, category: String, type: PayeeType?): Map<Long, Pair<PayeeType?, String>?> {
        val old = store.overrides()
        return rows.mapNotNull { r -> r.filingId?.let { it to r } }.associate { (id, r) ->
            store.setOverride(id, category, type ?: r.txn.payeeType)
            id to old[id]
        }
    }

    fun restoreFiling(before: Map<Long, Pair<PayeeType?, String>?>) = before.forEach { (id, f) ->
        if (f == null) store.deleteOverride(id) else store.setOverride(id, f.second, f.first)
    }

    /** Row key for splits and tags: alerts, cash entries and imported statement rows. */
    fun rowKey(row: Row): String? = row.key

    fun setSplit(row: Row, shares: List<SplitShare>) { rowKey(row)?.let { store.setSplit(it, shares) } }

    /** "They paid for me": [name] paid [paise] for the owner (counts as the owner's spend; the owner owes them). */
    fun addTheyPaid(day: LocalDate, paise: Long, name: String, label: String?, category: String, note: String) =
        store.addManual(day, paise, note.ifBlank { "Paid by $name" }, category, name, label)

    /** What [settleUp] changed, to undo it. */
    data class SettledUp(val entries: List<Long>, val splitsBefore: Map<String, List<SplitShare>>)

    /**
     * Add what friends paid for the owner on a shared trip ([parts]), as one entry each, dated [day] and tagged
     * [tag]. [closedBy] is the transfer that ended it: the entries go just before it, so it settles them.
     * [reopen]: people whose shares were ticked "paid" by hand; those count again and are cancelled by the entries.
     */
    fun settleUp(
        parts: List<com.girish.expensetracker.core.SettleUp.Part>, day: LocalDate, category: String, note: String, tag: String?,
        closedBy: Row?, reopen: (SplitShare) -> Boolean = { false },
    ): SettledUp {
        val before = store.splits().filterValues { l -> l.any { it.settled && reopen(it) } }
        before.forEach { (key, shares) -> store.setSplit(key, shares.map { if (it.settled && reopen(it)) it.copy(settled = false) else it }) }
        val zone = ZoneId.systemDefault()
        // Never after the transfer: on its own day one second before it, else at the day's start (see snapshot).
        val at = closedBy?.txn?.receivedAt?.takeIf { it.toLocalDate() == day }?.minusSeconds(1) ?: LocalDateTime.now(zone)
        val ids = parts.map { p ->
            store.addManual(day, p.paise, note.ifBlank { "Paid by ${p.name}" }, category, p.name, p.label, at.atZone(zone).toInstant().toEpochMilli())
        }
        if (!tag.isNullOrBlank()) tagKeys(ids.map { "cash:$it" }, tag)
        return SettledUp(ids, before)
    }

    fun undoSettleUp(s: SettledUp) {
        s.entries.forEach { store.setTag("cash:$it", ""); store.deleteManual(it) }
        s.splitsBefore.forEach { (k, v) -> store.setSplit(k, v) }
    }

    /** smsId -> person label for credits the owner put under a person ("paid on their behalf"). */
    fun creditPersons(): Map<Long, String> = lines(KEY_CREDIT_PERSON).mapNotNull { l ->
        val i = l.indexOf('|'); if (i <= 0) null else l.substring(0, i).toLongOrNull()?.let { it to l.substring(i + 1) }
    }.toMap()

    fun debitPersons(): Map<Long, String> = lines(KEY_DEBIT_PERSON).mapNotNull { l ->
        val i = l.indexOf('|'); if (i <= 0) null else l.substring(0, i).toLongOrNull()?.let { it to l.substring(i + 1) }
    }.toMap()

    /** "Who was it to?": name the payment out [row] (null: back to what the bank printed). */
    fun nameDebit(row: Row, name: String?) {
        val id = row.smsId ?: row.stmtId?.let { -it } ?: return
        val m = debitPersons().toMutableMap()
        val clean = name?.replace('\n', ' ')?.replace('|', ' ')?.trim()?.takeIf { it.isNotEmpty() }
        if (clean == null) m.remove(id) else m[id] = clean
        store.setSetting(KEY_DEBIT_PERSON, m.entries.joinToString("\n") { "${it.key}|${it.value}" })
    }

    /** Put the credit [smsId] under [label] (null: back to the bank's payer name). */
    fun assignCredit(smsId: Long, label: String?) {
        val m = creditPersons().toMutableMap()
        if (label == null) m.remove(smsId) else m[smsId] = label.replace('\n', ' ')
        store.setSetting(KEY_CREDIT_PERSON, m.entries.joinToString("\n") { "${it.key}|${it.value}" })
    }

    /** Mark everything the owner owes [debt]'s person as paid (in cash, or anywhere the bank SMS can't see). */
    fun settleIOwe(debt: Debt, rows: List<Row>) {
        val ids = rows.filter { r ->
            val o = r.txn.owedTo ?: return@filter false
            r.manualId != null && ((debt.label != null && o.label == debt.label) || o.name == debt.name)
        }.map { it.manualId!!.toString() }
        if (ids.isNotEmpty()) store.setSetting(KEY_SETTLED_OWED, (lines(KEY_SETTLED_OWED) + ids).joinToString("\n"))
    }

    /** Mark everything [debt]'s person owes as paid (in cash, or anywhere the bank SMS can't see). */
    fun settleDebt(debt: Debt, rows: List<Row>) {
        for ((key, shares) in store.splits()) {
            if (shares.any { it.name == debt.name && it.label == debt.label && !it.settled }) {
                store.setSplit(key, shares.map { if (it.name == debt.name && it.label == debt.label) it.copy(settled = true) else it })
            }
        }
        // Loans filed on an alert (its id) or on a statement row (minus its id).
        val loans = rows.filter { it.txn.kind == Kind.LENT && it.txn.parsed.counterparty == debt.label }.mapNotNull { it.smsId ?: it.stmtId?.let { id -> -id } }
        if (loans.isNotEmpty()) store.setSetting(KEY_SETTLED_LOANS, (lines(KEY_SETTLED_LOANS) + loans.map(Long::toString)).joinToString("\n"))
    }

    // ---------------------------------------------------------------- owner's plan: limits, statement days, budgets

    private fun keyed(key: String): Map<String, Long> =
        lines(key).mapNotNull { l -> l.substringAfterLast('=').toLongOrNull()?.let { l.substringBeforeLast('=') to it } }.toMap()

    private fun saveKeyed(key: String, map: Map<String, Long>) =
        store.setSetting(key, map.entries.joinToString("\n") { "${it.key}=${it.value}" })

    fun plan() = Plan(
        cardLimits = keyed(KEY_CARD_LIMITS),
        statementDays = keyed(KEY_STATEMENT_DAYS).mapValues { it.value.toInt() },
        budgetTotal = store.setting(KEY_BUDGET_TOTAL)?.toLongOrNull()?.takeIf { it > 0 },
        budgetByCategory = keyed(KEY_BUDGETS),
        streakLimit = store.setting(KEY_STREAK_LIMIT)?.toLongOrNull()?.takeIf { it > 0 },
        groups = groups(),
        cardGroups = cardGroups(),
        cardGroupsDeclined = lines(KEY_CARD_GROUPS_DECLINED),
        markedPaid = markedPaid(),
    )

    // "Mark paid", one per card or group: key=statementDate|amountPaise|markedAtMillis. A newer statement replaces it.
    private fun markedPaid(): Map<String, com.girish.expensetracker.core.MarkedPaid> = lines(KEY_MARKED_PAID).mapNotNull { l ->
        val parts = l.substringAfterLast('=').split('|')
        if (parts.size != 3) return@mapNotNull null
        val day = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: return@mapNotNull null
        val at = parts[2].toLongOrNull()?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), zone) } ?: return@mapNotNull null
        l.substringBeforeLast('=') to com.girish.expensetracker.core.MarkedPaid(day, parts[1].toLongOrNull() ?: 0L, at)
    }.toMap()

    /** The owner paid [h]'s latest statement but no payment SMS came; null [amountPaise] takes the mark back. */
    fun markPaid(h: CardHealth, amountPaise: Long?) {
        val key = sourceKey(h.card)
        val others = lines(KEY_MARKED_PAID).filterNot { it.substringBeforeLast('=') == key }
        val stmt = h.statement
        val mine = if (amountPaise == null || stmt == null) null else "$key=${stmt.statementDate}|$amountPaise|${System.currentTimeMillis()}"
        store.setSetting(KEY_MARKED_PAID, (others + listOfNotNull(mine)).joinToString(NL))
    }

    // Card groups are stored one per line: BANK|shared (1 or 0)|last4;last4|id|name. Lines saved before a bank could
    // have several groups have only the first three parts; their id is "group".
    private fun cardGroups(): List<CardGroup> = lines(KEY_CARD_GROUPS).mapNotNull { l ->
        val parts = l.split('|')
        if (parts.size < 3) return@mapNotNull null
        CardGroup(
            bank = parts[0],
            cards = parts[2].split(';').filter { it.isNotBlank() }.map { Source(parts[0], it, SourceType.CARD) },
            sharedLimit = parts[1] != "0",
            id = parts.getOrNull(3)?.takeIf { it.startsWith(CardGroup.DIGITS) } ?: CardGroup.DIGITS,
            name = parts.getOrNull(4)?.takeIf { it.isNotBlank() },
        )
    }

    /**
     * Saves group [id] (null = a new group) with [cards] of one bank. Fewer than two cards removes the group. A card
     * can be in one group only, so it leaves any other group. Returns the group's id, or null when it was removed.
     */
    fun saveCardGroup(id: String?, bank: String, cards: List<Source>, sharedLimit: Boolean, name: String? = null): String? {
        val mine = cards.filter { it.bank == bank }.map { it.last4 }.distinct()
        val all = cardGroups()
        val others = all.filterNot { it.bank == bank && it.id == id }
            .map { g -> g.copy(cards = g.cards.filterNot { g.bank == bank && it.last4 in mine }) }
            .filter { it.cards.size >= 2 }
        val newId = id ?: generateSequence(0) { it + 1 }.map { if (it == 0) CardGroup.DIGITS else "${CardGroup.DIGITS}$it" }
            .first { c -> all.none { it.bank == bank && it.id == c } }
        val kept = if (mine.size >= 2) CardGroup(bank, mine.map { Source(bank, it, SourceType.CARD) }, sharedLimit, newId, name?.let(::clean)?.ifBlank { null }) else null
        store.setSetting(KEY_CARD_GROUPS, (others + listOfNotNull(kept)).joinToString("\n") { g ->
            listOf(g.bank, if (g.sharedLimit) "1" else "0", g.cards.joinToString(";") { it.last4 }, g.id, g.name.orEmpty()).joinToString("|")
        })
        // Grouped or split up by hand: either way the owner has decided, so stop suggesting it.
        declineCardGroup(bank)
        return kept?.id
    }

    // Readings of stored alerts by SMS id, for one parser version: loaded from the parse cache once, then kept in memory.
    private var readingsMemo = java.util.concurrent.ConcurrentHashMap<Long, com.girish.expensetracker.core.Reading>()
    private var readingsVersion: Long? = null
    private var readingsGeneration = -1

    /** The readings saved for parser [version]; any other version's are forgotten. */
    @Synchronized
    private fun readings(version: Long): MutableMap<Long, com.girish.expensetracker.core.Reading> {
        if (readingsVersion != version || readingsGeneration != store.generation) {
            val memo = java.util.concurrent.ConcurrentHashMap<Long, com.girish.expensetracker.core.Reading>()
            for ((id, text) in store.parsedCache(version)) com.girish.expensetracker.core.ParseCache.decode(text)?.let { memo[id] = it }
            readingsMemo = memo
            readingsVersion = version
            readingsGeneration = store.generation
        }
        return readingsMemo
    }

    // Shop -> card for card SMS without a card number: "BANK|shop=last4".
    private fun cardOfShop(): Map<String, String> =
        lines(KEY_CARD_OF_SHOP).filter { '=' in it }.associate { it.substringBeforeLast('=') to it.substringAfterLast('=') }

    /** Always put [shop]'s card SMS without a card number on [card]; null [card] forgets it. */
    fun setCardOfShop(shop: String, card: Source?) {
        val key = "${card?.bank ?: ""}|${normalizeName(shop)}"
        val all = cardOfShop().filterKeys { it.substringAfter('|') != normalizeName(shop) || (card != null && it.substringBefore('|') != card.bank) }
        store.setSetting(KEY_CARD_OF_SHOP, (if (card == null) all else all + (key to card.last4)).entries.joinToString("\n") { "${it.key}=${it.value}" })
    }

    /** Undo for [setCardOfSms]. */
    fun clearCardOfSms(smsId: Long) =
        store.setSetting(KEY_CARD_OF_SMS, (cardOfSms() - smsId).entries.joinToString("\n") { "${it.key}=${it.value}" })

    /** Undo for [declineCardGroup]: suggest grouping this bank's cards again. */
    fun allowCardGroupSuggestion(bank: String) =
        store.setSetting(KEY_CARD_GROUPS_DECLINED, (lines(KEY_CARD_GROUPS_DECLINED) - bank).joinToString("\n"))

    /** Puts a removed group back exactly as it was (undo for ungroup). */
    fun restoreCardGroup(g: CardGroup) { saveCardGroup(g.id, g.bank, g.cards, g.sharedLimit, g.name) }

    private fun cardOfSms(): Map<Long, String> =
        lines(KEY_CARD_OF_SMS).mapNotNull { l -> l.substringBefore('=').toLongOrNull()?.let { it to l.substringAfter('=') } }.toMap()

    /** Puts a card SMS that printed no card number on one of the owner's cards. */
    fun setCardOfSms(smsId: Long, card: Source) =
        store.setSetting(KEY_CARD_OF_SMS, (cardOfSms() + (smsId to card.last4)).entries.joinToString("\n") { "${it.key}=${it.value}" })

    /** "No" on the suggestion: these cards have separate statements. */

    fun declineCardGroup(bank: String) =
        store.setSetting(KEY_CARD_GROUPS_DECLINED, (lines(KEY_CARD_GROUPS_DECLINED) + bank).joinToString("\n"))

    /** null goes back to the suggested limit. */
    fun setStreakLimit(paise: Long?) = store.setSetting(KEY_STREAK_LIMIT, (paise ?: 0L).toString())

    // Groups are stored one per line: name|label=display;label=display
    private fun groups(): List<FriendGroup> = lines(KEY_GROUPS).mapNotNull { l ->
        val name = l.substringBefore('|').ifBlank { return@mapNotNull null }
        FriendGroup(name, l.substringAfter('|').split(';').filter { '=' in it }.map { it.substringBefore('=') to it.substringAfter('=') })
    }

    private fun clean(s: String) = s.replace(Regex("[|;=\n]"), " ").trim()

    fun saveGroup(g: FriendGroup, replacing: String? = null) {
        val others = groups().filter { it.name != g.name && it.name != replacing }
        store.setSetting(KEY_GROUPS, (others + g).joinToString("\n") { x -> clean(x.name) + "|" + x.members.joinToString(";") { "${clean(it.first)}=${clean(it.second)}" } })
    }

    fun deleteGroup(name: String) = store.setSetting(KEY_GROUPS, lines(KEY_GROUPS).filterNot { it.substringBefore('|') == name }.joinToString("\n"))

    /** null clears it (back to the estimate from SMS). */
    fun setCardLimit(card: Source, paise: Long?) =
        saveKeyed(KEY_CARD_LIMITS, keyed(KEY_CARD_LIMITS).let { if (paise == null) it - key(card) else it + (key(card) to paise) })

    fun setStatementDay(card: Source, day: Int?) =
        saveKeyed(KEY_STATEMENT_DAYS, keyed(KEY_STATEMENT_DAYS).let { if (day == null) it - key(card) else it + (key(card) to day.toLong()) })

    /** [category] null is the whole month; [paise] null or 0 removes the budget. */
    fun setBudget(category: String?, paise: Long?) {
        if (category == null) store.setSetting(KEY_BUDGET_TOTAL, (paise ?: 0L).toString())
        else saveKeyed(KEY_BUDGETS, keyed(KEY_BUDGETS).let { if (paise == null || paise <= 0) it - category else it + (category to paise) })
    }

    /** Alerts are posted once each; the newest 300 keys are remembered. */
    fun alertsSent(): Set<String> = lines(KEY_ALERTS_SENT)

    fun markAlertsSent(keys: Collection<String>) {
        if (keys.isEmpty()) return
        val all = (store.setting(KEY_ALERTS_SENT)?.split('\n').orEmpty().filter { it.isNotBlank() } + keys).distinct().takeLast(300)
        store.setSetting(KEY_ALERTS_SENT, all.joinToString("\n"))
    }

    fun retag(payee: String, type: PayeeType, category: String) = store.setRule(payee, type, category)

    fun overrideCategory(smsId: Long, category: String, type: PayeeType?) = store.setOverride(smsId, category, type)

    /** True until the first inbox import has completed on this install. */
    fun needsImport(): Boolean = store.setting(KEY_IMPORTED) == null && !upgradedInstall()

    fun markImported() = store.setSetting(KEY_IMPORTED, "1")

    /** Installs from before the import flag existed already imported their history (they have SMS and a setup state). */
    private fun upgradedInstall() = store.setting(KEY_SETUP) != null

    /** Confirmed rent: these payments and future ones of a similar size to this person are filed as Rent. */
    fun markRent(c: com.girish.expensetracker.core.RentCandidate) {
        store.setSetting(KEY_RENT, (lines(KEY_RENT) + "${c.labels.first()}|${c.typicalPaise}").joinToString("\n"))
    }

    fun dismissRent(c: com.girish.expensetracker.core.RentCandidate) {
        store.setSetting(KEY_RENT_DISMISSED, (lines(KEY_RENT_DISMISSED) + c.key).joinToString("\n"))
    }

    /** Debug builds only: fill the database with synthetic SMS so the emulator shows every screen. */
    fun loadDemo(): Int {
        var n = 0
        for (s in com.girish.expensetracker.ui.DemoData.messages()) {
            if (store.insertSms(s.sender, s.body, s.at.atZone(zone).toInstant().toEpochMilli())) n++
        }
        // A few payments filed for family, so its pages have something to show.
        val out = snapshot().rows.filter { it.txn.parsed.direction == com.girish.expensetracker.core.Direction.DEBIT }
        fun family(who: String, what: String?, pick: (Row) -> Boolean) = out.filter(pick).let {
            fileAll(it, com.girish.expensetracker.core.SpendView.FOR_FAMILY, null)
            setTags(it, com.girish.expensetracker.core.SpendView.familyTag(who, what))
        }
        family("Sister", null) { it.txn.parsed.counterparty.orEmpty().startsWith("ALICE") }
        family("Brother", "Card") { it.txn.parsed.source.last4 == "8888" }
        family(com.girish.expensetracker.core.SpendView.HOME, "Home things") { it.txn.parsed.counterparty.orEmpty().contains("CROMA") }
        return n
    }
}
