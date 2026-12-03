package com.girish.expensetracker.core

import java.time.LocalDate
import java.time.LocalDateTime

enum class SourceType { ACCOUNT, CARD }

/** A bank account or card, identified by bank + last 4 digits. last4 = "*" means "any card of this bank" (SBI bill SMS has no digits). */
data class Source(val bank: String, val last4: String, val type: SourceType)

/** Every SMS layout we know how to read. One real transaction can produce several of these (see Dedupe). */
enum class Template {
    HDFC_UPI_SENT,
    HDFC_UPI_MANDATE,
    HDFC_ACH_UPDATE,
    HDFC_ACH_ALERT,
    HDFC_CARD_SPENT,
    HDFC_CARD_AMOUNT_SPENT,
    HDFC_AUTOPAY_SUCCESS,
    HDFC_CARD_PAYMENT_RECEIVED,
    HDFC_CARD_PAYMENT_CREDITED,
    HDFC_UPI_CREDIT,
    HDFC_DEPOSIT,
    HDFC_IMPS_RECEIVED,
    SBI_UPI_DEBIT,
    SBI_CREDIT,
    SBI_CARD_SPENT,
    SBI_CARD_PAYMENT,
    DCB_CREDIT,
    DCB_UPI_CREDIT,
    DCB_UPI_DEBIT,
    DCB_CARD_SPENT,
    ICICI_CARD_SPENT,
    ICICI_CARD_PAYMENT,
    HDFC_CARD_WITHDRAWAL,
    HDFC_SMARTPAY_BILL,
    /** IMPS/NEFT/RTGS to an account number (SMS or email); the narration holds the rail. */
    HDFC_IMPS_SENT,
    // Any other bank, read by the generic phrasing rules (see Generic in SmsReader).
    GENERIC_DEBIT,
    GENERIC_CREDIT,
    GENERIC_CARD_SPENT,
    GENERIC_CARD_PAYMENT,
    GENERIC_CARD_REFUND,
    // A row from an imported bank statement (CSV).
    STATEMENT_DEBIT,
    STATEMENT_CREDIT,
    // Entered by hand in the app (cash).
    MANUAL,
}

enum class Direction { DEBIT, CREDIT }

data class ParsedSms(
    val template: Template,
    val direction: Direction,
    val amountPaise: Long,
    val source: Source,
    /** Payee for debits, payer (name or VPA) for credits, merchant for card spends. */
    val counterparty: String?,
    /** Date printed in the SMS; null when the SMS has none (then the received date is used). */
    val date: LocalDate?,
    val ref: String?,
    /** Free text such as the ACH/NEFT narration. */
    val narration: String?,
)

enum class Kind {
    SPEND,
    SUBSCRIPTION,
    INVESTMENT_SIP,
    INVESTMENT_LUMPSUM,
    TRANSFER,
    INCOME,
    PERSON_CREDIT,
    REFUND,
    /** Money lent to a person (marked by the owner): not spend, tracked until they pay it back. */
    LENT,
    /** A person paying back money lent to them: settles the loan, does not reduce spend. */
    REPAID,
}

enum class PayeeType { MERCHANT, PERSON }

data class Txn(
    val parsed: ParsedSms,
    val kind: Kind,
    val payeeType: PayeeType?,
    val category: String,
    val receivedAt: LocalDateTime,
    val isSalary: Boolean = false,
    /** The other people's shares when the owner split this payment; only the owner's share counts as spend. */
    val splitWith: List<SplitShare> = emptyList(),
    /** "They paid for me": the person who paid this (hand-entered) spend for the owner, who now owes them. */
    val owedTo: SplitShare? = null,
    /** The part of a payment to a person that paid back what the owner owed them: not spend. Set by [Owe]. */
    val settlesPaise: Long = 0,
    /**
     * The part of money in from a person that is plain money in, not a payback of something the owner paid them: it
     * does not lower spend, so a friend's transfer never pushes a month below zero. Set by [Owe].
     */
    val plainInPaise: Long = 0,
) {
    val day: LocalDate get() = parsed.date ?: receivedAt.toLocalDate()
    val amountPaise: Long get() = parsed.amountPaise
    /** What this payment costs the owner: the full amount, or their share of a split, less any part that paid a debt. */
    val ownPaise: Long get() = (amountPaise - splitWith.sumOf { it.sharePaise } - settlesPaise).coerceAtLeast(0L)
}

/**
 * One other person's part of a split payment. [label] is how they appear in bank SMS (a UPI ID or bank name) when
 * they were picked from People, so their payback is matched exactly; otherwise their [name] is matched loosely.
 */
data class SplitShare(val name: String, val sharePaise: Long, val label: String? = null, val settled: Boolean = false)

/** Personal setup: which accounts/cards are real, and which names/VPAs are "me" (self transfers). */
data class Profile(
    val accounts: Set<Source>,
    val cards: Set<Source>,
    val selfNames: Set<String>,
    val selfVpas: Set<String>,
    /** Detection mode: read every bank account/card before the owner has confirmed which are theirs. */
    val acceptAll: Boolean = false,
) {
    fun isKnown(s: Source): Boolean = acceptAll || when (s.type) {
        SourceType.ACCOUNT -> s in accounts
        // "*" (SBI bill payments) and "?" (no card number in the SMS): any card of the owner's at that bank.
        SourceType.CARD -> if (s.last4 == "*" || s.last4 == "?") cards.any { it.bank == s.bank } else s in cards
    }

    private val selfNameKeys by lazy { selfNames.map(::normalizeName).toSet() }
    private val selfVpaKeys by lazy { selfVpas.map { it.lowercase() }.toSet() }
    private val selfVpaBases by lazy { selfVpas.map { vpaBase(it.lowercase()) }.toSet() }

    /** Also the bank's short form: "RAVI K" for "Ravi Kumar M P" (first name, then the start of the next). */
    fun isSelfName(name: String): Boolean {
        val n = normalizeName(name)
        if (n in selfNameKeys) return true
        fun words(s: String) = s.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        val c = words(name)
        if (c.size != 2) return false
        return selfNames.any { k -> val o = words(k); o.size >= 2 && o[0] == c[0] && o[1].startsWith(c[1]) }
    }

    /** "name2007-1@okhdfcbank" counts as self when "name2007@oksbi" (or just "name2007") is listed. */
    fun isSelfVpa(vpa: String): Boolean {
        val v = vpa.lowercase()
        if ("@" !in v) return false
        return v in selfVpaKeys || vpaBase(v) in selfVpaBases
    }
}

/** "name-2@okaxis" -> "name": the UPI handle without its numbered suffix or bank. */
private fun vpaBase(vpa: String): String = vpa.substringBefore('@').replace(Regex("-[0-9]+$"), "")

/** "RAVI KUMARM P" and "Ravi Kumar M P" both become "RAVIKUMARMP". */
fun normalizeName(name: String): String = name.uppercase().filter { it in 'A'..'Z' }

/** Key for remembered retags: a UPI ID keeps its digits ("9876543210@ybl" must not match every @ybl), names use [normalizeName]. */
fun ruleKey(label: String): String = when {
    '@' in label -> label.trim().lowercase()
    // "A/c 2703" (a transfer to an account number): the digits are the payee.
    PayeeBook.digitsOf(label) != null -> "ac:" + PayeeBook.digitsOf(label)
    else -> normalizeName(label)
}
