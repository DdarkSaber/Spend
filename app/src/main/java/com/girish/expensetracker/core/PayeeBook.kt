package com.girish.expensetracker.core

/**
 * Names for transfers that print only an account number. Banks confirm a new beneficiary by SMS ("You've added/modified
 * payee Mother with A/c XX2703"), so a later "IMPS ... To A/c xxxxxxxxxx2703" from that bank can be shown as Mother.
 * Only bank senders count, and a name is kept per bank: another bank's beneficiary (or a stranger's SMS) ending in
 * the same four digits never names a transfer.
 */
object PayeeBook {

    private val I = RegexOption.IGNORE_CASE
    private const val ACCT = "(?:A/?c|account)\\s*(?:no\\.?|number|ending(?:\\s+with)?)?\\s*[:.]?\\s*[xX*]*(\\d{3,6})\\b"
    private val shapes = listOf(
        // You've added/modified payee Mother with A/c XX2703 Via HDFC Bank Online Banking.
        Regex("(?:added|modified|registered)\\s*/?\\s*(?:modified\\s+)?(?:payee|beneficiary)\\s+(.+?)\\s+(?:with|having)\\s+$ACCT", I),
        // Beneficiary Mother added successfully with A/c ending 2703.
        Regex("(?:payee|beneficiary)\\s+(?:name\\s*:?\\s*)?(.+?)\\s+(?:has been |is |was )?(?:added|registered|activated)\\s+(?:successfully\\s+)?(?:with|having|for)\\s+$ACCT", I),
        // Beneficiary Mother with A/c no. XX2703 has been added / is activated.
        Regex("(?:payee|beneficiary)\\s+(?:name\\s*:?\\s*)?(.+?)\\s+(?:with|having)\\s+$ACCT[^.]{0,60}?\\b(?:has been |is |was )?(?:added|registered|activated|modified)\\b", I),
    )
    private val label = Regex("^A/c (\\d{3,6})$")

    /** The payee label for an account-only transfer: "A/c 2703" (last four digits). */
    fun label(digits: String): String = "A/c ${digits.takeLast(4)}"

    /** "A/c 2703" -> "2703"; null for any other payee. */
    fun digitsOf(counterparty: String?): String? = counterparty?.let { label.matchEntire(it.trim())?.groupValues?.get(1) }

    /** (last four digits, payee name) from a beneficiary-added SMS, or null. */
    fun read(body: String): Pair<String, String>? {
        if (!body.contains("payee", true) && !body.contains("beneficiary", true)) return null
        val text = body.replace(Regex("\\s+"), " ")
        for (re in shapes) {
            val m = re.find(text) ?: continue
            val name = m.groupValues[1].trim().trim('.', ',', ':', '-')
            if (name.isEmpty() || name.length > 40) continue
            return m.groupValues[2].takeLast(4) to name
        }
        return null
    }

    /** "BANK|last4" -> name from bank senders' SMS and alerts, newest wins; [alerts] (sender, text) in time order. */
    fun build(alerts: Sequence<Pair<String, String>>): Map<String, String> {
        val out = HashMap<String, String>()
        for ((sender, body) in alerts) {
            val bank = SmsReader.bankOf(sender) ?: continue
            // Promotional senders ("-P") never confirm a beneficiary.
            if (sender.trim().endsWith("-P", ignoreCase = true)) continue
            read(body)?.let { (d, n) -> out["$bank|$d"] = n }
        }
        return out
    }

    /** [p] with a saved payee's name (of the same bank) in place of "A/c 2703" (the digits stay in the narration). */
    fun apply(p: ParsedSms, book: Map<String, String>): ParsedSms {
        val d = digitsOf(p.counterparty) ?: return p
        val name = book["${p.source.bank}|$d"] ?: return p
        return p.copy(counterparty = name, narration = listOfNotNull(p.narration, "to A/c $d").joinToString(" "))
    }
}

/** Money sent abroad from an Indian account (LRS outward remittance): an investment by default, never a foreign card charge. */
object Remittance {

    private val rfx = Regex("^RFX\\b.*?\\b([A-Z]{3})\\s?([\\d,]+(?:\\.\\d+)?)\\s?@\\s?[\\d.]+", RegexOption.IGNORE_CASE)
    private val rated = Regex("\\b(?:USD|EUR|GBP|AED|SGD|AUD|CAD|JPY|CHF)\\s?[\\d,]+(?:\\.\\d+)?\\s?@\\s?[\\d.]+", RegexOption.IGNORE_CASE)
    private val words = Regex("outward remittance|cross[- ]border remittance|\\bLRS\\b", RegexOption.IGNORE_CASE)

    /** "Foreign remittance USD 2000" for an HDFC "RFX ... USD2000.0@94.45" narration, else null. */
    fun payee(info: String): String? {
        val m = rfx.find(info.trim()) ?: return null
        val amount = m.groupValues[2].replace(",", "").toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString() ?: m.groupValues[2]
        return "Foreign remittance ${m.groupValues[1].uppercase()} $amount"
    }

    /** True when the text is a remittance with its rupee amount already known (a conversion rate is quoted). */
    fun isRemittance(text: String): Boolean = rfx.containsMatchIn(text.trim()) || rated.containsMatchIn(text) || words.containsMatchIn(text)

    /** A payment out that was money sent abroad (whatever the owner filed it as). */
    fun isRemittanceTxn(t: Txn): Boolean = t.parsed.direction == Direction.DEBIT && isRemittance(t.parsed.narration.orEmpty())
}

/**
 * A payment out of an account that names nobody: net banking NEFT ("Amt Deducted! ... for NEFT txn"), or a transfer to
 * an account number with no saved payee ("A/c 2703"). Only the owner knows who it went to (a parent, a friend, their
 * own account), so the app asks instead of guessing.
 */
object Unnamed {
    fun isUnnamed(t: Txn): Boolean =
        t.parsed.direction == Direction.DEBIT && t.parsed.source.type == SourceType.ACCOUNT && t.kind == Kind.SPEND &&
            (t.parsed.counterparty.isNullOrBlank() || PayeeBook.digitsOf(t.parsed.counterparty) != null)
}
