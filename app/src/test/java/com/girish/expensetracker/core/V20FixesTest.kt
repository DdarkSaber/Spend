package com.girish.expensetracker.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class V20FixesTest {
    private val profile = Profile(emptySet(), emptySet(), setOf("Ravi Kumar"), emptySet(), acceptAll = true)
    private val at = LocalDateTime.of(2026, 7, 1, 10, 0)
    private val acct = Source("SBI", "1111", SourceType.ACCOUNT)
    private val card = Source("SBI", "2222", SourceType.CARD)

    private fun row(dir: Direction, rs: Long, who: String, src: Source = acct, narration: String = who) = Classifier.classify(
        ParsedSms(if (dir == Direction.DEBIT) Template.STATEMENT_DEBIT else Template.STATEMENT_CREDIT, dir, rs * 100, src, who, LocalDate.of(2026, 7, 1), null, narration),
        at, profile,
    )

    @Test fun companyCreditsAreMoneyInNotRefunds() {
        assertEquals(Kind.INCOME, row(Direction.CREDIT, 101107, "ACME INDIA PRIVATE LIMITED").kind)
        assertEquals(Kind.INCOME, row(Direction.CREDIT, 143982, "NEFT*BANK0001*REF123*ACME").kind)
        assertEquals(Kind.INCOME, row(Direction.CREDIT, 70500, "IMPS-600000000001-SOMETECHNOLOGYPRIVATELI").kind)
        assertEquals(Kind.REFUND, row(Direction.CREDIT, 499, "AMAZON PAY INDIA PRIVATE LIMITED").kind)
        assertEquals(Kind.PERSON_CREDIT, row(Direction.CREDIT, 2000, "ASHA R").kind)
    }

    @Test fun creditsOnACardAreBillsOrRefundsNeverPeople() {
        val paid = row(Direction.CREDIT, 23198, "PAYMENT RECEIVED 000000000DSBI", card)
        assertEquals(Kind.TRANSFER, paid.kind); assertEquals("Card bill", paid.category)
        assertEquals(Kind.REFUND, row(Direction.CREDIT, 1841, "SOME SHOP Bangalore IND", card).kind)
    }

    @Test fun restoredExportRowsAreNotGroceries() {
        val t = row(Direction.DEBIT, 300000, Classifier.EXPORT_PLACEHOLDER)
        assertEquals("Uncategorised", t.category)
        assertEquals(Kind.INCOME, row(Direction.CREDIT, 5000, "export").kind)
    }

    @Test fun moneyBackFromFamilyDoesNotLowerOwnSpend() {
        val home = Txn(ParsedSms(Template.STATEMENT_DEBIT, Direction.DEBIT, 20000000, acct, "Ms.Lakshmi", LocalDate.of(2026, 11, 22), null, null), Kind.SPEND, PayeeType.PERSON, "Family", at)
        val back = Txn(ParsedSms(Template.STATEMENT_CREDIT, Direction.CREDIT, 20000000, acct, "Ms.Lakshmi", LocalDate.of(2026, 11, 22), null, null), Kind.PERSON_CREDIT, PayeeType.PERSON, "Paid back", at)
        val out = Owe.settle(listOf(home, back)).txns
        assertEquals(20000000L, out[1].plainInPaise)
    }

    @Test fun hdfcCutUpiIdStillGivesTheName() {
        assertEquals("ASHA RAO", StatementCsv.payee("UPI-ASHA RAO-ASHARAO2", true))
        assertEquals("ASHA RAO", StatementCsv.payee("UPI-ASHA RAO-asharao@okaxis-600000000001", true))
    }

    @Test fun addOnCardStatementRowsAreFiledApart() {
        val t = row(Direction.DEBIT, 1248, "SHOP Bangalore IND · add-on card RAVIKUMAR S K", card, "SHOP Bangalore IND · add-on card RAVIKUMAR S K")
        assertEquals(Classifier.ADDON_CARD, t.category)
    }
}
