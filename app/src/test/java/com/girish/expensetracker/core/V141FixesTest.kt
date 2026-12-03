package com.girish.expensetracker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * 1.4.1: what the Dec 3 phone check found. Bill-due reminders read as spends, the HDFC NEFT "Amt Deducted" SMS,
 * and shops taken for people. Made-up numbers and names throughout.
 */
class V141FixesTest {

    private val hdfc = Source("HDFC", "1234", SourceType.ACCOUNT)
    private val profile = Profile(
        setOf(hdfc),
        setOf(Source("SBI", "5678", SourceType.CARD), Source("HDFC", "4321", SourceType.CARD)),
        setOf("Test Owner"), emptySet(),
    )
    private val at = LocalDateTime.of(2026, 11, 26, 14, 14)

    // ------------------------------------------------------------------ bill reminders are not spends

    @Test fun truecallerBillDueCardIsNotASpend() {
        // Truecaller rebuilds a card's "bill due" card as if it were a spend at a shop called "BILL DUE ON ...".
        val noCard = "Rs.40838 spent on your SBI Credit Card at BILL DUE ON 21ST DEC on 03/12/26. Trxn."
        val withCard = "Rs.200 spent on your HDFC Bank Credit Card ending 4321 at BILL DUE ON 2ND DEC on 30/11/26."
        assertEquals(ReadResult.Informational, SmsReader.read("NT-SBICRD-T", noCard, profile))
        assertEquals(ReadResult.Informational, SmsReader.read("NT-HDFCBK-T", withCard, profile))
    }

    @Test fun aRealSpendAtAShopNamedLikeABillIsStillASpend() {
        val r = SmsReader.read("NT-SBICRD-T", "Rs.500 spent on your SBI Credit Card ending 5678 at BILLU DHABA on 03/12/26. Trxn.", profile)
        assertTrue("$r", r is ReadResult.Parsed)
    }

    // ------------------------------------------------------------------ HDFC NEFT through net banking

    private val neft = "Amt Deducted! Rs.400000 from your HDFC Bank A/c XX1234 for NEFT txn via HDFC Bank Online Banking Not you?Call 18002586161/SMS BLOCK OB to 7308080808"

    @Test fun netBankingNeftIsReadAsATransferWithNoName() {
        val r = SmsReader.read("VD-HDFCBK-S", neft, profile)
        assertTrue("$r", r is ReadResult.Parsed)
        val p = (r as ReadResult.Parsed).parsed
        assertEquals(Template.HDFC_IMPS_SENT, p.template)
        assertEquals(400_000_00L, p.amountPaise)
        assertEquals(hdfc, p.source)
        assertEquals("NEFT", p.narration)
        assertNull(p.counterparty)
    }

    @Test fun anUnnamedTransferIsAPaymentToSomeoneNotAShop() {
        val p = (SmsReader.read("VD-HDFCBK-S", neft, profile) as ReadResult.Parsed).parsed
        val t = Classifier.classify(p, at, profile)
        assertEquals(Kind.SPEND, t.kind)
        assertEquals(PayeeType.PERSON, t.payeeType)
        assertEquals("People", t.category)
        assertTrue(Unnamed.isUnnamed(t))
    }

    @Test fun namingTheTransferUsesTheRuleForThatName() {
        val p = (SmsReader.read("VD-HDFCBK-S", neft, profile) as ReadResult.Parsed).parsed.copy(counterparty = "Mother")
        val rules = PayeeRules.of("Mother" to PayeeRules.Rule(PayeeType.PERSON, "Family"))
        val t = Classifier.classify(p, at, profile, rules)
        assertEquals("Family", t.category)
        assertEquals(false, Unnamed.isUnnamed(t))
        // ...and as a loan to a friend it is not spend.
        val lent = Classifier.classify(p.copy(counterparty = "A Friend"), at, profile, PayeeRules.of("A Friend" to PayeeRules.Rule(PayeeType.PERSON, Classifier.LENT)))
        assertEquals(Kind.LENT, lent.kind)
    }

    @Test fun anAccountNumberIsNotAName() {
        val imps = "IMPS INR 5,000.00 sent from HDFC Bank A/c XX1234 on 23-11-26 To A/c xxxxxxxxxx9876 Ref-632700000001"
        val t = Classifier.classify((SmsReader.read("VM-HDFCBK-S", imps, profile) as ReadResult.Parsed).parsed, at, profile)
        assertTrue(Unnamed.isUnnamed(t))
    }

    @Test fun cardSpendsAndNamedUpiAreNotAskedAbout() {
        val upi = "Sent Rs.446.00 From HDFC Bank A/C *1234 To BLINKIT On 28/11/26 Ref 669800000001"
        assertEquals(false, Unnamed.isUnnamed(Classifier.classify((SmsReader.read("JX-HDFCBK-T", upi, profile) as ReadResult.Parsed).parsed, at, profile)))
    }

    // ------------------------------------------------------------------ shops that read like people

    @Test fun shopsWithTradeWordsAreShops() {
        listOf("ASHA SWEET CENTER", "ISMDPL 2W POS 1", "SRI RAM SWEET CENTRE", "GANESH MEDICAL CENTRE", "ROYAL OUTLET").forEach {
            assertEquals(it, PayeeType.MERCHANT, PayeeGuess.type(it))
        }
        assertEquals("Food", PayeeGuess.category("ASHA SWEET CENTER"))
    }

    @Test fun peopleStayPeople() {
        listOf("SWEETY R", "KESHAVA NARAYANA K", "Mr ANIRUDH V S", "POSHAN KUMAR").forEach {
            assertEquals(it, PayeeType.PERSON, PayeeGuess.type(it))
        }
    }

    // ------------------------------------------------------------------ remittance

    @Test fun remittanceIsMarkedSoItCanBeAskedAbout() {
        val rfx = "UPDATE: INR 1,88,900.00 debited from HDFC Bank XX1234 on 17-NOV-26. Info: RFX 161126BTT00001 USD2000.0@94.45. Avl bal:INR 1,00,000.00"
        val t = Classifier.classify((SmsReader.read("VM-HDFCBK-S", rfx, profile) as ReadResult.Parsed).parsed, at, profile)
        assertTrue(Remittance.isRemittanceTxn(t))
        assertEquals(Kind.INVESTMENT_LUMPSUM, t.kind)
    }
}

/** HDFC credit card PDF text (Millennia layout, 2026): made-up names and numbers in the bank's arrangement. */
class HdfcCardPdfTest {
    private val text = """
        TOTAL AMOUNT DUE
        C649.00
        MINIMUM DUE
        C200.00
        DUE DATE
        02 Dec, 2026
        Opening Balance Earned Disbursed Adjusted/Lapsed
        14,000 200 0 0
        Domestic Transactions
        DATE & TIME TRANSACTION DESCRIPTION AMOUNT PI
        TEST OWNER [CKYC ID : 10000000000001 ]
        12/10/2026| 00:00 CGST-VPS1000000000001-RATE 9.0 -33 (Ref# 10000000000000000000001) C 0.03 l
        17/10/2026| 18:25 EMI SOME SHOP PRIVATE LIBENGALURU C 20,440.00 l
        17/10/2026| 21:02 PIZZA PLACEBANGALORE C 981.42 l
        22/10/2026| 19:15 CREDIT CARD PAYMENTNet Banking (Ref# 00000000001022000000001) + C 21,421.83 l
        25/10/2026| 23:17 NETFLIXMUMBAI C 649.00 l
        Page 1 of 2
        PREVIOUS STATEMENT DUES
        PAYMENTS/CREDITS
        RECEIVED
        PURCHASES/DEBIT
        (Current Billing Cycle)
        FINANCE CHARGES
        C0.38 C21,421.83 C22,070.45 C0.00
        Credit Card No.
        Alternate Account Number
        Statement Date
        Billing Period
        12 Nov, 2026
        13 Oct, 2026 - 12 Nov, 2026
        500000XXXXXX4321
        HDFC Bank Credit Cards
    """.trimIndent().lines()

    @Test fun readsAndBalances() {
        val p = StatementText.parse(text)
        assertEquals("HDFC", p.bank)
        assertEquals("4321", p.last4)
        assertEquals(SourceType.CARD, p.type)
        assertEquals(java.time.LocalDate.of(2026, 10, 13), p.from)
        assertEquals(java.time.LocalDate.of(2026, 11, 12), p.to)
        assertEquals(5, p.rows.size)
        assertTrue(p.check.toString(), p.check is StatementText.Check.Balanced)
        val pay = p.rows.single { !it.debit }
        assertEquals(21_421_83L, pay.amountPaise)
        assertEquals(java.time.LocalDate.of(2026, 10, 17), p.rows[1].day)
        assertEquals("EMI SOME SHOP PRIVATE LIBENGALURU", p.rows[1].description)
    }

    @Test fun aRowReadWrongIsRefusedNotImported() {
        // A spend misread (the amount dropped) no longer adds up: the import is refused.
        val broken = text.map { if (it.startsWith("17/10/2026| 21:02")) "17/10/2026| 21:02 PIZZA PLACEBANGALORE" else it }
        assertTrue(StatementText.parse(broken).check is StatementText.Check.Off)
    }
}

/** What the first real HDFC account statement import showed (Dec 3): made-up refs and amounts. */
class StatementRowsTest {
    private val acct = Source("HDFC", "1234", SourceType.ACCOUNT)
    private val profile = Profile(setOf(acct), emptySet(), setOf("Test Owner"), emptySet())
    private val day = java.time.LocalDate.of(2026, 11, 17)

    private fun row(desc: String, debit: Boolean, paise: Long = 100_00): Txn {
        val p = ParsedSms(if (debit) Template.STATEMENT_DEBIT else Template.STATEMENT_CREDIT, if (debit) Direction.DEBIT else Direction.CREDIT,
            paise, acct, StatementCsv.payee(desc, debit), day, null, desc)
        return Classifier.classify(p, day.atTime(12, 0), profile)
    }

    @Test fun dividendsAreIncomeNotRefunds() {
        listOf("ACH C- SOME POWER FNLDIV 2025 26-100001 0000002733000001 11/09/26", "0400000001 SOME BANK FINAL DIV 2025-2026 0000040800000001 06",
            "ACH C- SOME TV NETWORK LTD-9000001 0000002657000001 27/08/26").forEach { d ->
            val t = row(d, debit = false)
            assertEquals(d, Kind.INCOME, t.kind)
        }
    }

    @Test fun bankChargesAndTaxAreChargesNotPeople() {
        listOf("161126BTT10001 DPO2732100000001 CGST 0000171126000001 17/11/", "161126BTT10001 DPO2732100000001 SGST 0000171126000002 17/11/",
            "AUGAUG26 INSTAALERTCHG 6 SMS-EPR27261500 EPR2726150000001 18", "IMPS P2P 632700000001#23/11/2026-EPR2732 EPR2732900000001 25").forEach { d ->
            val t = row(d, debit = true, paise = 130_00)
            assertEquals(d, "Bank charges", t.category)
            assertEquals(d, PayeeType.MERCHANT, t.payeeType)
        }
    }

    @Test fun netBankingCardBillIsACardBill() {
        val t = row("IB BILLPAY DR-HDFC94-500000XXXXXX4321 1787165500000001 20/08", debit = true, paise = 6_175_00)
        assertEquals(Kind.TRANSFER, t.kind)
        assertEquals("Card bill", t.category)
    }

    @Test fun aPersonsNeftIsStillAPerson() {
        assertEquals(Kind.PERSON_CREDIT, row("NEFT CR-CIUB0000150-SOME FRIEND-TEST OWNER CIUBH26248000001 05", debit = false).kind)
    }

    @Test fun theBankIsTheStatementsOwnNotOneInANarration() {
        val lines = listOf(
            "Date Narration Chq./Ref.No. Value Dt Withdrawal Amt. Deposit Amt. Closing Balance",
            "01/11/26 UPI-SOMEONE-SOMEONE@OKICICI-ICICI-IOBA0003768-600000000001-UPI 0000600000000001 01/11/26 100.00 900.00",
            "02/11/26 UPI-SHOP-SHOP@YBL 0000600000000002 02/11/26 50.00 850.00",
            "Address : HDFC BANK LTD", "Account No : 50100000001234 OTHER", "HDFC BANK LIMITED",
            "Opening Balance 1,000.00", "Closing Balance 850.00",
        )
        val p = StatementText.parse(lines)
        assertEquals("HDFC", p.bank)
        assertEquals("1234", p.last4)
    }

    @Test fun addOnCardRowsAreMarkedAndFiledApart() {
        val p = StatementText.parse(listOf(
            "SBI Card", "Credit Card Number", "XXXX XXXX XXXX XX21", "RAVI P",
            "TRANSACTIONS FOR ARUNKUMAR M P", "02 Nov 26 ZOMATO NEWDELHI IND 317.09 D",
            "TRANSACTIONS FOR RAVI P", "06 Nov 26 PYU*AMAZON Bangalore IND 293.00 D",
        ), "SBI_Card_Statement_4321_01-12-2026.pdf")
        assertEquals("4321", p.last4)
        assertTrue(p.rows[0].description, StatementText.ADDON_MARK in p.rows[0].description)
        assertTrue(p.rows[1].description, StatementText.ADDON_MARK !in p.rows[1].description)
    }

    @Test fun sbiAccountWithoutOpeningBalanceChecksAgainstItsSummary() {
        val p = StatementText.parse(listOf(
            "STATE BANK OF INDIA", "Account Summary", "SB", "1,98,331.56 1,98,331.56", "STATEMENT OF ACCOUNT",
            "01/01/2026 01/01/2026 WDL TFR UPI/DR/295730216545/AuraGold/ - 1,000.00 - 2,28,331.56",
            "02/01/2026 02/01/2026 WDL TFR UPI/DR/295730216546/Shop/ - 30,000.00 - 1,98,331.56",
        ))
        assertTrue(p.check.toString(), p.check is StatementText.Check.Balanced)
    }
}
