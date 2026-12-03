package com.girish.expensetracker.core

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** A card payment the bank sent an OTP for: proof it was attempted, not that it went through. */
data class OtpAttempt(
    val bank: String,
    val last4: String,
    val amountPaise: Long,
    val merchant: String,
    val at: LocalDateTime,
    /** The OTP SMS's id, kept so the owner's answer sticks. */
    val smsId: Long,
) {
    val key: String get() = "otp|$bank|$last4|$amountPaise|${at.withSecond(0).withNano(0)}"
}

/**
 * Card spends that only an OTP saw. SBI Card sometimes sends the OTP SMS but no spend alert on any channel, so
 * the spend is never counted. An OTP with no card spend of the same bank and amount within [WINDOW_HOURS] is
 * offered under "Worth a look" once [GRACE_HOURS] have passed: one tap adds it, another says it didn't go through.
 */
object OtpWatch {

    const val GRACE_HOURS = 2L
    const val WINDOW_HOURS = 24L
    /** Older attempts are not offered any more (a statement import covers them). */
    const val MAX_DAYS = 30L

    private const val AMT = "([\\d,]+(?:\\.\\d{1,2})?)"
    private val I = RegexOption.IGNORE_CASE
    private val shapes = listOf(
        // SBI Card: 452620 is the OTP for Trxn. of INR 381.00 at DELIGHTFUL with your credit card ending 4321.
        Regex("OTP for Trxn\\.? of (?:INR|Rs\\.?) ?$AMT at (.+?) with your (?:credit )?card ending (\\d{4})", I) to intArrayOf(1, 2, 3),
        // ICICI: 894820 is One-Time Password for INR 1664.00 transaction towards AMAZON using ICICI Bank Credit Card XX4008.
        Regex("(?:One[- ]Time Password|OTP) for (?:INR|Rs\\.?) ?$AMT transaction towards (.+?) using .{0,30}?Card XX(\\d{4})", I) to intArrayOf(1, 2, 3),
        // HDFC: OTP is 123456 for txn of INR 500.00 at AMAZON on HDFC Bank card ending 1234.
        Regex("(?:OTP|One[- ]Time Password).{0,30}? for (?:txn|transaction|trxn)\\.? of (?:INR|Rs\\.?) ?$AMT at (.+?) on .{0,30}?card ending (\\d{4})", I) to intArrayOf(1, 2, 3),
    )

    /** The attempt an OTP SMS describes, or null for any other SMS (login OTPs, account transfers). */
    fun parse(bank: String?, body: String, at: LocalDateTime, smsId: Long): OtpAttempt? {
        if (bank == null) return null
        if (!body.contains("OTP", true) && !body.contains("one-time", true) && !body.contains("one time", true)) return null
        val text = body.replace(Regex("\\s+"), " ")
        for ((re, g) in shapes) {
            val m = re.find(text) ?: continue
            val paise = toPaise(m.groupValues[g[0]]) ?: continue
            val merchant = m.groupValues[g[1]].trim().trim('.', ',')
            return OtpAttempt(bank, m.groupValues[g[2]], paise, merchant, at, smsId)
        }
        return null
    }

    /**
     * Attempts with no card spend to show for them, newest first. Repeated OTPs for one payment (a resend) count once.
     * [txns] are the counted transactions; [answered] the attempt keys the owner already answered.
     */
    fun missing(
        attempts: List<OtpAttempt>, txns: List<Txn>, now: LocalDateTime, answered: Set<String>,
        /** Account -> last digits of debit cards shown under it: those cards' spends are filed on the account. */
        linkedCards: Map<Source, Set<String>> = emptyMap(),
    ): List<OtpAttempt> {
        val spends = txns.filter { t ->
            t.parsed.direction == Direction.DEBIT &&
                (t.parsed.source.type == SourceType.CARD || linkedCards[t.parsed.source].orEmpty().isNotEmpty())
        }.groupBy { it.parsed.source.bank to it.amountPaise }
        // Each spend answers one attempt: two real equal purchases need two spends.
        val usedSpends = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Txn, Boolean>())
        // Attempts already dealt with (matched, listed or answered): an OTP resent within 15 minutes is the same payment.
        val handled = mutableListOf<OtpAttempt>()
        fun resendOf(a: OtpAttempt) = handled.any { it.last4 == a.last4 && it.amountPaise == a.amountPaise && abs(java.time.Duration.between(it.at, a.at).toMinutes()) <= 15 }
        val out = mutableListOf<OtpAttempt>()
        for (a in attempts.sortedBy { it.at }) {
            if (a.at.isBefore(now.minusDays(MAX_DAYS))) continue
            if (resendOf(a)) continue
            handled += a
            if (attempts.any { o -> o.key in answered && o.last4 == a.last4 && o.amountPaise == a.amountPaise && abs(java.time.Duration.between(o.at, a.at).toMinutes()) <= 15 }) continue
            val spend = spends[a.bank to a.amountPaise].orEmpty().firstOrNull { t ->
                val s = t.parsed.source
                val digitsOk = if (s.type == SourceType.CARD) s.last4 == a.last4 || s.last4 == UNASSIGNED || s.last4 == "*"
                    else a.last4 in linkedCards[s].orEmpty()
                // Alerts carry a time; statement rows only a day.
                val close = if (t.parsed.template == Template.STATEMENT_DEBIT) abs(t.day.toEpochDay() - a.at.toLocalDate().toEpochDay()) <= 3
                    else !t.receivedAt.isBefore(a.at.minusHours(1)) && !t.receivedAt.isAfter(a.at.plusHours(WINDOW_HOURS))
                digitsOk && close && t !in usedSpends
            }
            if (spend != null) { usedSpends += spend; continue }
            // Still within the grace period: the alert may yet come.
            if (a.at.isAfter(now.minusHours(GRACE_HOURS))) continue
            out += a
        }
        return out.sortedByDescending { it.at }
    }

    private val day = DateTimeFormatter.ofPattern("dd-MM-yy", Locale.ENGLISH)

    /** The spend to store when the owner says the attempt went through: worded so the generic card rules read it. */
    fun spendText(a: OtpAttempt): String {
        val rupees = java.math.BigDecimal.valueOf(a.amountPaise, 2).toPlainString()
        return "INR $rupees spent on ${a.bank} Card XX${a.last4} at ${a.merchant} on ${a.at.format(day)}."
    }

    private fun toPaise(raw: String): Long? {
        val clean = raw.replace(",", "")
        val parts = clean.split('.')
        val rupees = parts[0].toLongOrNull() ?: return null
        val frac = parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLongOrNull() ?: 0L
        return rupees * 100 + frac
    }
}
