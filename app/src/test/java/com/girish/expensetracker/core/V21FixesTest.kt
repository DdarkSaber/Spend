package com.girish.expensetracker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 2.1: what a full history import showed (Truecaller archive, old cards, foreign charges). */
class V21FixesTest {
    private val profile = Profile(emptySet(), emptySet(), setOf("Ravi Kumar"), emptySet(), acceptAll = true)
    private val at = LocalDateTime.of(2025, 2, 16, 20, 49)

    private fun parsed(sender: String, body: String): ParsedSms? = (SmsReader.read(sender, body, profile) as? ReadResult.Parsed)?.parsed

    @Test fun hdfcCardShopAfterTwoDotsIsRead() {
        val p = parsed("JD-HDFCBK-S", "Rs.975 spent on HDFC Bank Card x1234 at ..ADYAR ANANDA BHA_ on 2025-02-16:20:49:04.Not U? To Block & Reissue Call 18002586161/SMS BLOCK CC 1234 to 7308080808")!!
        assertEquals("ADYAR ANANDA BHA", p.counterparty)
        assertEquals(97500L, p.amountPaise)
    }

    @Test fun bankPlaceholderNamesAreNoName() {
        val p = parsed("TC-SBIINB-T", "Dear UPI user A/C X1111 debited by 50000.0 on date 06Nov23 trf to {payeeName} Refno 123456789012. If not u? call 1800111109. -SBI")!!
        assertNull(p.counterparty)
        assertTrue(SmsReader.isPlaceholderName("DUMMY NAME"))
        assertTrue(SmsReader.isPlaceholderName("19:04:47- DCB Bank LTD"))
        assertTrue(SmsReader.isPlaceholderName("https"))
        assertTrue(!SmsReader.isPlaceholderName("BANANA LEAF"))
    }

    @Test fun emiOffersAndDueRemindersMoveNoMoney() {
        val emi = SmsReader.read("JD-HDFCBK-S", "Hurry! Split Rs.10796.82 spent on HDFC Bank Credit Card x1234 into SmartEMIs. Lower monthly outgo, easy approval! https://hdfcbk.io/x T&C", profile)
        assertTrue(emi.toString(), emi !is ReadResult.Parsed)
        val due = SmsReader.read("JX-ICICIT-S", "Rs 307/min Rs 100 due for ICICI Bank Credit Card XX4321 on 21-Oct-26. Pay https://icici.co/x . Ignore if paid.", profile)
        assertTrue(due.toString(), due !is ReadResult.Parsed)
    }

    private data class A(val body: String, val at: Long, val channel: String = "archive:truecaller", val sender: String = "TC-HDFCBK-T")
    private fun ms(h: Int, m: Int, d: Int = 29) = LocalDateTime.of(2024, 11, d, h, m).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun anArchiveAlertTwiceOnADayIsReadOnce() {
        val steam = "Rs.1646 spent on HDFC Bank Card x1234 at Steam Purchase on 2024-11-29:12:00:01"
        val sip = "Amt Deducted! Rs.20,000.00 from your HDFC Bank A/c XX1234 for NEFT txn"
        val kept = SameText.keep(listOf(A(steam, ms(12, 0)), A(sip, ms(12, 0)), A(steam, ms(23, 58)), A(sip, ms(23, 58)), A(steam, ms(12, 0, 30))),
            { it.sender }, { it.body }, { it.at }, { it.channel })
        // The pinned alert collapses on its day (a new day is a new payment); text that pins nothing stays twice.
        assertEquals(2, kept.count { it.body == steam })
        assertEquals(2, kept.count { it.body == sip })
    }

    private val dcb = Source("DCB", "5678", SourceType.ACCOUNT)
    private fun debit(rs: Long, who: String?, h: Int) = Txn(
        ParsedSms(Template.GENERIC_DEBIT, Direction.DEBIT, rs * 100, dcb, who, LocalDate.of(2025, 2, 19), null, null),
        Kind.SPEND, PayeeType.MERCHANT, "Uncategorised", LocalDateTime.of(2025, 2, 19, h, 4),
    )

    @Test fun oneDebitInTwoWordingsCountsOnce() {
        data class R(val t: Txn, val body: String, val ch: String = "archive:truecaller")
        val a = R(debit(50000, null, 19), "DCB Bank Alert - A/c no. *5678 is debited by INR 50,000.00 on 19-02-2025")
        val b = R(debit(50000, "KIRAN", 19), "Dear Customer, Your Account XXXXXXX5678 has been debited with INR 50,000.00 towards KIRAN")
        val kept = TwoWordings.apply(listOf(a, b), { it.t }, { it.ch }, { it.body })
        assertEquals(listOf("KIRAN"), kept.map { it.t.parsed.counterparty })
        // Two alerts that both name someone, or are worded alike, are two payments.
        val c = R(debit(50000, "ASHA", 19), b.body.replace("KIRAN", "ASHA"))
        assertEquals(2, TwoWordings.apply(listOf(b, c), { it.t }, { it.ch }, { it.body }).size)
        val d = R(debit(50000, null, 20), a.body)
        assertEquals(2, TwoWordings.apply(listOf(a, d), { it.t }, { it.ch }, { it.body }).size)
    }

    @Test fun aPurchaseReversalIsARefund() {
        val acct = Source("HDFC", "1234", SourceType.ACCOUNT)
        fun credit(t: Template, narration: String) = Classifier.classify(
            ParsedSms(t, Direction.CREDIT, 20113_00, acct, null, LocalDate.of(2025, 1, 21), null, narration), at, profile,
        ).kind
        assertEquals(Kind.REFUND, credit(Template.HDFC_DEPOSIT, "DEBIT CARD PUR ADJ DT 19/01/25"))
        assertEquals(Kind.REFUND, credit(Template.GENERIC_CREDIT, "UPI txn reversal credited"))
        assertEquals(Kind.INCOME, credit(Template.HDFC_DEPOSIT, "NEFT CR ACME"))
    }

    @Test fun foreignRupeesFromTheLimitDrop() {
        val t1 = LocalDateTime.of(2026, 12, 3, 13, 48)
        val t2 = t1.plusMinutes(26)
        val before = LimitSeen("ICICI", "4321", 1_50_000_00L, t1)
        val after = LimitSeen("ICICI", "4321", 1_45_051_08L, t2)
        assertEquals(4_948_92L, ForeignRupees.fromLimits("Foreign charge: USD 53.10", after, listOf(before, after)))
        // Too long since the previous alert (a bill paid in between would raise the limit), or an unbelievable rate.
        assertNull(ForeignRupees.fromLimits("Foreign charge: USD 53.10", after, listOf(before.copy(at = t2.minusDays(5)), after)))
        assertNull(ForeignRupees.fromLimits("Foreign charge: USD 5.10", after, listOf(before, after)))
        assertEquals("ANTHROPIC, PBC", ForeignRupees.merchant("USD 53.10 spent using ICICI Bank Card XX4321 on 03-Dec-26 on ANTHROPIC, PBC. Avl Limit: INR 1,45,051.08. If not you, call 1800"))
    }

    @Test fun twoCashEntriesTypedTogetherAreNotADoubleCharge() {
        val today = LocalDate.of(2026, 12, 3)
        fun cash(day: LocalDate, min: Int) = Txn(
            ParsedSms(Template.MANUAL, Direction.DEBIT, 9_898_00, Source("CASH", "", SourceType.ACCOUNT), "Foreign charge USD 106.20", day, null, "Subscriptions"),
            Kind.SPEND, PayeeType.MERCHANT, "Subscriptions", today.atTime(19, min),
        )
        val found = UnusualSpend.find(listOf(cash(today.minusDays(7), 29), cash(today.minusDays(5), 30)), today, { "₹$it" })
        assertTrue(found.toString(), found.none { it.key.startsWith("dup|") })
    }

    @Test fun aForeignChargeNamesItsCard() {
        val u = UnusualSpend.foreignCharge("ICICI", "USD 23.60 spent using ICICI Bank Card XX4321 on 03-Dec-26 on ANTHROPIC, PBC. Avl Limit: INR 1,50,000.00.", at)!!
        assertTrue(u.text, "ICICI card 4321" in u.text)
    }
}
