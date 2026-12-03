package com.girish.expensetracker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** Fixes from the independent review of 1.4.0: OTPs, saved payees, statement text edge cases. Made-up data. */
class V14AuditFixesTest {

    // ------------------------------------------------------------------ OTPs

    private val at = LocalDateTime.of(2026, 11, 16, 12, 0)
    private fun attempt(hour: Int, last4: String = "5678", id: Long = hour.toLong()) =
        OtpAttempt("SBI", last4, 381_00, "SHOP", at.withHour(hour), id)

    private fun spend(time: LocalDateTime, source: Source) = Txn(
        ParsedSms(Template.SBI_CARD_SPENT, Direction.DEBIT, 381_00, source, "SHOP", time.toLocalDate(), null, null),
        Kind.SPEND, PayeeType.MERCHANT, "Food", time,
    )

    @Test fun oneSpendAnswersOneOtp() {
        // Two real ₹381 purchases hours apart, one spend alert: the second is still offered.
        val a = attempt(10); val b = attempt(14)
        val txns = listOf(spend(a.at.plusMinutes(1), Source("SBI", "5678", SourceType.CARD)))
        assertEquals(listOf(b), OtpWatch.missing(listOf(a, b), txns, at.withHour(20), emptySet()))
    }

    @Test fun debitCardOtpIsAnsweredByItsAccountsSpend() {
        val acct = Source("HDFC", "1234", SourceType.ACCOUNT)
        val a = OtpAttempt("HDFC", "9999", 381_00, "SHOP", at, 1)
        val txns = listOf(spend(at.plusMinutes(1), acct))
        assertEquals(listOf(a), OtpWatch.missing(listOf(a), txns, at.plusHours(5), emptySet()))
        assertTrue(OtpWatch.missing(listOf(a), txns, at.plusHours(5), emptySet(), mapOf(acct to setOf("9999"))).isEmpty())
    }

    @Test fun answeringTheResendCoversTheFirstOtp() {
        val a = attempt(10, id = 1); val b = OtpAttempt("SBI", "5678", 381_00, "SHOP", a.at.plusMinutes(2), 2)
        assertTrue(OtpWatch.missing(listOf(a, b), emptyList(), at.withHour(20), setOf(b.key)).isEmpty())
    }

    // ------------------------------------------------------------------ saved payees

    @Test fun payeeNamesComeOnlyFromThatBanksSenders() {
        val text = "You've added/modified payee Mother with A/c XX9876 Via Online Banking."
        assertTrue(PayeeBook.build(sequenceOf("AX-RANDOM-S" to text)).isEmpty())
        assertTrue(PayeeBook.build(sequenceOf("VD-HDFCBN-P" to text)).isEmpty())
        val book = PayeeBook.build(sequenceOf("JX-HDFCBK-S" to text))
        val sbiTransfer = ParsedSms(Template.GENERIC_DEBIT, Direction.DEBIT, 100, Source("SBI", "1111", SourceType.ACCOUNT), "A/c 9876", null, null, null)
        assertEquals("A/c 9876", PayeeBook.apply(sbiTransfer, book).counterparty)
    }

    @Test fun otherBeneficiaryWordings() {
        assertEquals("9876" to "Mother", PayeeBook.read("Beneficiary Mother with A/c no. XX9876 has been added successfully. Not you? Call us."))
        assertEquals("4567" to "Ravi Kumar", PayeeBook.read("Beneficiary Ravi Kumar added successfully with A/c ending 4567 in your net banking."))
        assertNull(PayeeBook.read("Your payee list is updated."))
    }

    // ------------------------------------------------------------------ statement text

    @Test fun aChequeRowWithOnlyANumberIsKept() {
        val p = StatementText.parse(listOf(
            "STATE BANK OF INDIA", "Account Number : XXXXXXX1111",
            "Opening Balance 50,000.00",
            "02 Nov 2026 02 Nov 2026 TO TRANSFER-UPI/DR/600000000001/SHOP 250.00 49,750.00",
            "04 Nov 2026 04 Nov 2026 000124 500.00 49,250.00",
        ))
        assertEquals(2, p.rows.size)
        assertEquals(500_00L, p.rows[1].amountPaise)
        assertTrue(p.rows[1].debit)
        assertTrue(p.check.toString(), p.check is StatementText.Check.Balanced)
    }

    @Test fun skippedLinesWithoutAClosingBalanceAreNotCalledBalanced() {
        val p = StatementText.parse(listOf(
            "STATE BANK OF INDIA", "Account Number : XXXXXXX1111",
            "Opening Balance 50,000.00",
            "02 Nov 2026 02 Nov 2026 TO TRANSFER-UPI/DR/600000000001/SHOP 250.00 49,750.00",
            "04 Nov 2026 04 Nov 2026 SOMETHING UNREADABLE",
        ))
        assertTrue(p.check.toString(), p.check is StatementText.Check.Unchecked)
    }

    @Test fun hdfcPeriodAndSummaryTable() {
        val p = StatementText.parse(listOf(
            "HDFC BANK Ltd.", "Account No : 50100000001234",
            "Statement From : 01/11/2026 To : 30/11/2026",
            "Date Narration Chq./Ref.No. Value Dt Withdrawal Amt. Deposit Amt. Closing Balance",
            "02/11/26 UPI-SHOP-SHOP@OKAXIS-600000000001 0000600000000001 02/11/26 250.00 49,750.00",
            "05/11/26 NEFT CR-FRIEND ONE 0000000000000002 05/11/26 1,000.00 50,750.00",
            "STATEMENT SUMMARY :-",
            "Opening Balance Dr Count Cr Count Debits Credits Closing Bal",
            "50,000.00 1 1 250.00 1,000.00 50,750.00",
        ))
        assertEquals("HDFC", p.bank); assertEquals("1234", p.last4)
        assertEquals(LocalDate.of(2026, 11, 1), p.from); assertEquals(LocalDate.of(2026, 11, 30), p.to)
        assertEquals(listOf(true, false), p.rows.map { it.debit })
        assertTrue(p.check.toString(), p.check is StatementText.Check.Balanced)
    }

    @Test fun iciciRowsWithASerialNumberAreRead() {
        val p = StatementText.parse(listOf(
            "ICICI Bank", "Account Number XXXXXXXX1234",
            "Opening Balance 10,000.00",
            "1 01/11/2026 UPI/600000000001/SHOP/PAYMENT 100.00 9,900.00",
            "2 03/11/2026 UPI/600000000002/FRIEND/REFUND 50.00 9,950.00",
            "Closing Balance 9,950.00",
        ))
        assertEquals(2, p.rows.size)
        assertEquals(listOf(true, false), p.rows.map { it.debit })
        assertTrue(p.check.toString(), p.check is StatementText.Check.Balanced)
    }

    @Test fun accountOpeningChargesIsNotAnOpeningBalance() {
        val p = StatementText.parse(listOf(
            "STATE BANK OF INDIA", "Account Number : XXXXXXX1111",
            "02 Nov 2026 ACCOUNT OPENING CHARGES 100.00 49,900.00",
            "03 Nov 2026 BY TRANSFER FRIEND 100.00 50,000.00",
        ))
        // No opening balance: unchecked, not a wrong "opening" taken from a fee line.
        assertTrue(p.check.toString(), p.check is StatementText.Check.Unchecked)
    }
}
