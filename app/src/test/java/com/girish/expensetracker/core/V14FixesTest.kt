package com.girish.expensetracker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 1.4.0: remittances, account-number transfers and saved payees, filing as Investment/Transfer, card OTPs without a
 * spend alert, paying for a friend, and statements read from PDF text. Made-up numbers and names throughout.
 */
class V14FixesTest {

    private val hdfc = Source("HDFC", "1234", SourceType.ACCOUNT)
    private val sbiCard = Source("SBI", "5678", SourceType.CARD)
    private val profile = Profile(setOf(hdfc), setOf(sbiCard, Source("ICICI", "4321", SourceType.CARD)), setOf("Test Owner"), emptySet())
    private val at = LocalDateTime.of(2026, 11, 17, 10, 37)

    private fun parsed(sender: String, body: String): ParsedSms {
        val r = SmsReader.read(sender, body, profile)
        assertTrue("expected Parsed, got $r", r is ReadResult.Parsed)
        return (r as ReadResult.Parsed).parsed
    }

    // ------------------------------------------------------------------ remittance

    private val rfx = "UPDATE: INR 1,88,900.00 debited from HDFC Bank XX1234 on 17-NOV-26. Info: RFX 161126BTT00001 USD2000.0@94.45. Avl bal:INR 1,00,000.00"

    @Test fun remittanceIsAnInvestmentNotABill() {
        val p = parsed("VM-HDFCBK-S", rfx)
        assertEquals(Template.HDFC_ACH_UPDATE, p.template)
        assertEquals(188_900_00L, p.amountPaise)
        assertEquals("Foreign remittance USD 2000", p.counterparty)
        val t = Classifier.classify(p, at, profile)
        assertEquals(Kind.INVESTMENT_LUMPSUM, t.kind)
        assertEquals(Classifier.INVESTMENT, t.category)
        // Not the owner's own spend: it shows as invested.
        assertEquals(0L, Ledger.ownAmount(t))
    }

    @Test fun remittanceFiledByTheOwnerKeepsTheirChoice() {
        val p = parsed("VM-HDFCBK-S", rfx)
        val rules = PayeeRules.of("Foreign remittance USD 2000" to PayeeRules.Rule(PayeeType.MERCHANT, Classifier.TRANSFER))
        assertEquals(Kind.TRANSFER, Classifier.classify(p, at, profile, rules).kind)
    }

    @Test fun remittanceIsNotAForeignCardCharge() {
        assertNull(UnusualSpend.foreignCharge("HDFC", rfx, at))
        // A real card charge in dollars is still flagged.
        assertNotNull(UnusualSpend.foreignCharge("HDFC", "USD 20.00 spent on HDFC Bank Card 9999 at STEAM on 2026-11-17", at))
    }

    // ------------------------------------------------------------------ transfers to an account number, saved payees

    private val imps = "IMPS INR 2,00,000.00 sent from HDFC Bank A/c XX1234 on 23-11-26 To A/c xxxxxxxxxx9876 Ref-632700000001 Not you?Call 18002586161/SMS BLOCK OB to 7308080808"

    @Test fun impsToAnAccountNumberReadsWithTheAccountAsPayee() {
        val p = parsed("VM-HDFCBK-S", imps)
        assertEquals(Template.HDFC_IMPS_SENT, p.template)
        assertEquals(200_000_00L, p.amountPaise)
        assertEquals("A/c 9876", p.counterparty)
        assertEquals("632700000001", p.ref)
    }

    @Test fun theSameTransferByEmailIsReadDespiteItsFooter() {
        val email = "View: Account update for your HDFC Bank A/c INR 2,00,000.00 has been debited from your account ending xxxxxxxxxx1234 on 23-11-26 " +
            "and credited to the account ending xxxxxxxxxx9876 via IMPS. IMPS Reference No: 632700000001 Available Balance: INR 10,00,000.00 " +
            "Did you know? You can pay your utility bills automatically using BillPay. Click here to know more."
        val p = parsed("NT-HDFCBK-T", email)
        assertEquals(Template.HDFC_IMPS_SENT, p.template)
        assertEquals("632700000001", p.ref)
        assertEquals("A/c 9876", p.counterparty)
    }

    @Test fun savedPayeeNamesTheTransfer() {
        val book = PayeeBook.build(sequenceOf("JX-HDFCBK-S" to "Alert! You've added/modified payee Mother with A/c XX9876 Via HDFC Bank Online Banking. Not you?Call 18002586161"))
        assertEquals(mapOf("HDFC|9876" to "Mother"), book)
        val p = PayeeBook.apply(parsed("VM-HDFCBK-S", imps), book)
        assertEquals("Mother", p.counterparty)
        val t = Classifier.classify(p, at, profile)
        assertEquals(Kind.SPEND, t.kind)
        assertEquals(PayeeType.PERSON, t.payeeType)
    }

    @Test fun accountNumberPayeesKeepTheirOwnRules() {
        assertEquals("ac:9876", ruleKey("A/c 9876"))
        assertTrue(ruleKey("A/c 9876") != ruleKey("A/c 1111"))
    }

    @Test fun filingChoicesMapToKinds() {
        assertEquals(Kind.LENT, Classifier.kindFor(Classifier.LENT))
        assertEquals(Kind.INVESTMENT_LUMPSUM, Classifier.kindFor(Classifier.INVESTMENT))
        assertEquals(Kind.TRANSFER, Classifier.kindFor(Classifier.TRANSFER))
        assertEquals(Kind.SPEND, Classifier.kindFor("Family"))
    }

    // ------------------------------------------------------------------ card OTPs without a spend alert

    private fun otp(body: String, minute: Int, id: Long = minute.toLong()) =
        OtpWatch.parse("SBI", body, LocalDateTime.of(2026, 11, 16, 18, minute), id)

    private val sbiOtp = "452620 is the OTP for Trxn. of INR 381.00 at DELIGHTFUL with your credit card ending 5678. OTP is valid for 10 mins. Do not share it with anyone - SBI Card"

    @Test fun otpShapesAreRead() {
        val a = otp(sbiOtp, 17)!!
        assertEquals(381_00L, a.amountPaise); assertEquals("DELIGHTFUL", a.merchant); assertEquals("5678", a.last4)
        val icici = OtpWatch.parse("ICICI", "894820 is One-Time Password for INR 1664.00 transaction towards AMAZON using ICICI Bank Credit Card XX4321. OTPs are SECRET. DO NOT disclose", at, 1)!!
        assertEquals(1664_00L, icici.amountPaise); assertEquals("AMAZON", icici.merchant); assertEquals("4321", icici.last4)
        assertNull(OtpWatch.parse("HDFC", "393865 is your SECRET One Time Password (OTP) for HDFC Bank Outward Remittance Transaction.", at, 2))
    }

    private fun cardSpend(rs: Long, time: LocalDateTime, last4: String = "5678") = Txn(
        ParsedSms(Template.SBI_CARD_SPENT, Direction.DEBIT, rs * 100, Source("SBI", last4, SourceType.CARD), "SHOP", time.toLocalDate(), null, null),
        Kind.SPEND, PayeeType.MERCHANT, "Food", time,
    )

    @Test fun anOtpWithNoSpendIsOfferedAfterTwoHours() {
        val a = otp(sbiOtp, 17)!!
        assertTrue(OtpWatch.missing(listOf(a), emptyList(), a.at.plusMinutes(30), emptySet()).isEmpty())
        assertEquals(listOf(a), OtpWatch.missing(listOf(a), emptyList(), a.at.plusHours(3), emptySet()))
    }

    @Test fun anOtpWhoseSpendCameIsNotOffered() {
        val a = otp(sbiOtp, 17)!!
        assertTrue(OtpWatch.missing(listOf(a), listOf(cardSpend(381, a.at.plusMinutes(1))), a.at.plusHours(3), emptySet()).isEmpty())
        // A Truecaller card without digits matches too.
        assertTrue(OtpWatch.missing(listOf(a), listOf(cardSpend(381, a.at.plusMinutes(1), UNASSIGNED)), a.at.plusHours(3), emptySet()).isEmpty())
    }

    @Test fun aResentOtpIsOneAttemptAndAnAnswerSticks() {
        val a = otp(sbiOtp, 15, 1)!!
        val b = otp(sbiOtp, 16, 2)!!
        assertEquals(1, OtpWatch.missing(listOf(a, b), emptyList(), a.at.plusHours(3), emptySet()).size)
        assertTrue(OtpWatch.missing(listOf(a, b), emptyList(), a.at.plusHours(3), setOf(a.key)).isEmpty())
    }

    @Test fun anAddedOtpSpendReadsAsACardSpend() {
        val a = otp(sbiOtp, 17)!!
        val p = parsed("NT-SBICRD-T", OtpWatch.spendText(a))
        assertEquals(Direction.DEBIT, p.direction)
        assertEquals(381_00L, p.amountPaise)
        assertEquals(Source("SBI", "5678", SourceType.CARD), p.source)
        assertEquals("DELIGHTFUL", p.counterparty)
        assertEquals(LocalDate.of(2026, 11, 16), p.date)
    }

    // ------------------------------------------------------------------ paying for a friend

    @Test fun paidForAFriendIsNotSpendAndTheirPaymentSettlesIt() {
        val shop = Source("HDFC", "1234", SourceType.ACCOUNT)
        val pay = Txn(ParsedSms(Template.HDFC_UPI_SENT, Direction.DEBIT, 30_330_00, shop, "SOME GAMING STORE", LocalDate.of(2026, 11, 21), "r1", null),
            Kind.SPEND, PayeeType.MERCHANT, "Shopping", LocalDateTime.of(2026, 11, 21, 15, 54),
            splitWith = listOf(SplitShare("Friend One", 30_330_00)))
        val back = Txn(ParsedSms(Template.SBI_CREDIT, Direction.CREDIT, 30_330_00, Source("SBI", "1111", SourceType.ACCOUNT), "FRIENDONE", LocalDate.of(2026, 11, 22), "r2", null),
            Kind.PERSON_CREDIT, PayeeType.PERSON, "Paid back", LocalDateTime.of(2026, 11, 22, 9, 0))
        val s = Owe.settle(listOf(pay, back))
        assertEquals(0L, Ledger.monthAmount(s.txns[0]))
        assertEquals(Kind.REPAID, s.txns[1].kind)
        assertEquals(0L, Ledger.monthAmount(s.txns[1]))
        assertTrue(s.debts.isEmpty())
    }

    // ------------------------------------------------------------------ statements from PDF text

    private val account = listOf(
        "STATE BANK OF INDIA",
        "Account Statement",
        "Account Number : XXXXXXX1111",
        "Statement From : 01-11-2026 to 30-11-2026",
        "Txn Date Value Date Description Ref No./Cheque No. Debit Credit Balance",
        "Opening Balance 50,000.00",
        "02 Nov 2026 02 Nov 2026 TO TRANSFER-UPI/DR/600000000001/SHOP 250.00 49,750.00",
        "05 Nov 2026 05 Nov 2026 BY TRANSFER-UPI/CR/600000000002/FRIENDONE/",
        "friendone@okaxis/Payment 30,330.00 80,080.00",
        "10 Nov 2026 10 Nov 2026 ATM WDL 2,000.00 78,080.00",
        "Page 1 of 1",
        "Closing Balance 78,080.00",
    )

    @Test fun accountStatementChainsFromOpeningToClosing() {
        val p = StatementText.parse(account)
        assertEquals("SBI", p.bank); assertEquals("1111", p.last4); assertEquals(SourceType.ACCOUNT, p.type)
        assertEquals(LocalDate.of(2026, 11, 1), p.from); assertEquals(LocalDate.of(2026, 11, 30), p.to)
        assertEquals(3, p.rows.size)
        assertEquals(listOf(true, false, true), p.rows.map { it.debit })
        assertEquals(listOf(250_00L, 30_330_00L, 2_000_00L), p.rows.map { it.amountPaise })
        assertTrue(p.rows[1].description.contains("FRIENDONE"))
        assertTrue(p.check.toString(), p.check is StatementText.Check.Balanced)
    }

    @Test fun newestFirstStatementsAreReadToo() {
        val rows = account.filter { it.first().isDigit() || it.startsWith("friendone") }
        val reordered = account.take(6) + listOf(rows[3], rows[1], rows[2], rows[0]) + account.drop(10)
        val p = StatementText.parse(reordered)
        assertEquals(listOf(true, false, true), p.rows.sortedBy { it.day }.map { it.debit })
        assertTrue(p.check.toString(), p.check is StatementText.Check.Balanced)
    }

    @Test fun aMisreadAmountIsCaught() {
        val broken = account.map { it.replace("2,000.00 78,080.00", "2,500.00 78,080.00") }
        assertTrue(StatementText.parse(broken).check is StatementText.Check.Off)
    }

    private val card = listOf(
        "SBI Card",
        "Credit Card Statement",
        "Credit Card Number XXXX XXXX XXXX 5678",
        "Statement Period : 04 Oct 2026 to 03 Nov 2026",
        "Previous Balance Payments Purchases & Other Debits Total Amount Due",
        "28,225.00 28,225.00 3,055.98 3,055.98",
        "Date Transaction Details Amount (₹)",
        "05 Oct 26 PAYMENT RECEIVED 000000000000001 28,225.00 C",
        "16 Oct 26 ZOMATO 744.89 D",
        "22 Oct 26 ZEPTO MARKETPLACE 1,771.09 D",
        "30 Oct 26 DELIGHTFUL BAKERY 540.00 D",
        "Minimum Amount Due 200.00",
    )

    @Test fun cardStatementAddsUpToTheTotalDue() {
        val p = StatementText.parse(card)
        assertEquals("SBI", p.bank); assertEquals("5678", p.last4); assertEquals(SourceType.CARD, p.type)
        assertEquals(4, p.rows.size)
        assertEquals(listOf(false, true, true, true), p.rows.map { it.debit })
        assertTrue(p.check.toString(), p.check is StatementText.Check.Balanced)
        val off = StatementText.parse(card.map { it.replace("540.00 D", "450.00 D") })
        assertTrue(off.check is StatementText.Check.Off)
    }

    @Test fun statementDatesInEveryShape() {
        listOf("21/11/26", "21-11-2026", "21 Nov 2026", "21-Nov-26", "21 Nov, 2026", "21Nov26", "2026-11-21", "21 November 2026")
            .forEach { assertEquals(it, LocalDate.of(2026, 11, 21), StatementText.parseDate(it)) }
    }
}
