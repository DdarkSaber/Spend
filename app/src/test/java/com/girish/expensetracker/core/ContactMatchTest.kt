package com.girish.expensetracker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Made-up contacts and payee spellings in the shapes banks print. */
class ContactMatchTest {

    private val contacts = listOf(
        Contact("Bobby Office", listOf("+91 98765 43210")),
        Contact("Daniel Smith", listOf("09876500001")),
        Contact("Daniel Babu", listOf("9876500002")),
        Contact("Gracie Worthington", emptyList()),
        Contact("Dad", listOf("98450 12345")),
        Contact("Dad (old)", listOf("9845012345")),
    )

    private fun m(label: String) = ContactMatch.match(label, contacts)?.name

    @Test fun mainWordMatchesIgnoringInitialsAndHonorifics() {
        assertEquals("Bobby Office", m("BOBBY S"))
        assertEquals("Bobby Office", m("Mr. M BOBBY"))
        assertEquals("Bobby Office", m("SHRI BOBBY K V"))
        assertEquals(listOf("BOBBY"), ContactMatch.tokens("Mr. R BOBBY 2"))
    }

    @Test fun sharedFirstNamesAreLeftAlone() {
        // DANIEL (the main word) is in two contacts: left alone, even with SMITH alongside.
        assertNull(m("DANIEL"))
        assertNull(m("DANIEL SMITH"))
    }

    @Test fun bankCutLastWordMatchesByPrefix() {
        assertEquals("Gracie Worthington", m("GRACIE WORTHING"))  // 15 characters, last word cut
        assertNull(m("WORTHING")) // short name: not cut, no whole-word match
    }

    @Test fun phoneUpiIdsMatchByNumber() {
        assertEquals("Bobby Office", m("9876543210@ybl"))
        assertEquals("Bobby Office", m("919876543210@paytm"))
        assertEquals("Daniel Smith", m("9876500001@axl"))
        // Same number saved twice under different names: not one clear contact.
        assertNull(m("9845012345@ybl"))
        assertNull(m("1111111111@ybl"))
    }

    @Test fun shopsAreNeverMatched() {
        val withShopLikeContact = contacts + Contact("Zomato Support", emptyList()) + Contact("Sakthi Agencies", emptyList())
        assertNull(ContactMatch.match("ZOMATO", withShopLikeContact))
        assertNull(ContactMatch.match("SRI SAKTHI AGENCIES", withShopLikeContact))
        assertFalse(ContactMatch.isCandidate("ABC TRADERS"))
        assertTrue(ContactMatch.isCandidate("BOBBY S"))
    }

    @Test fun matchesRoundTripThroughSettings() {
        val all = ContactMatch.matchAll(listOf("BOBBY S", "9876543210@ybl", "DANIEL", "ZOMATO"), contacts)
        assertEquals(mapOf("BOBBY S" to "Bobby Office", "9876543210@ybl" to "Bobby Office"), all)
        assertEquals(all, ContactMatch.decode(ContactMatch.encode(all)))
    }

    @Test fun matchedPayeesBecomePeopleButOwnRulesWin() {
        val rules = PayeeRules.of("SALT AND SPICE" to PayeeRules.Rule(PayeeType.MERCHANT, "Food"))
            .withDefaults(mapOf("SALT AND SPICE" to PayeeRules.Rule(PayeeType.PERSON, "People"), "Mr X" to PayeeRules.Rule(PayeeType.PERSON, "People")))
        assertEquals(PayeeType.MERCHANT, rules.lookup("SALT AND SPICE")!!.type)
        assertEquals(PayeeType.PERSON, rules.lookup("MR X")!!.type)
    }

    @Test fun reviewListsDefaultPeopleAndPreTicksLikelyShops() {
        val ac = Source("HDFC", "1234", SourceType.ACCOUNT)
        var n = 0
        fun t(name: String, rs: Long, dir: Direction = Direction.DEBIT) = Txn(
            ParsedSms(Template.HDFC_UPI_SENT, dir, rs, ac, name, LocalDate.of(2026, 10, 1), "r${n++}", null),
            if (dir == Direction.DEBIT) Kind.SPEND else Kind.PERSON_CREDIT, PayeeType.PERSON, "People", LocalDate.of(2026, 10, 1).atTime(9, 0),
        )
        val txns = listOf(
            t("SALT AND SPICE", 18_950), t("SALT AND SPICE", 24_000 + 37), t("SALT AND SPICE", 31_210),  // uneven, 3x, never paid back
            t("JOHN K", 50_000), t("JOHN K", 20_000, Direction.CREDIT),                                      // a friend
            t("Mr ERIN", 10_000), t("BOBBY S", 1_000), t("OWNED", 100),
        )
        val r = PayeeReviews.of(txns, { it == "OWNED" }, setOf("BOBBY S"))
        assertEquals(listOf("SALT AND SPICE", "JOHN K"), r.map { it.label })
        assertTrue(r[0].likelyShop)
        assertFalse(r[1].likelyShop)
    }
}
