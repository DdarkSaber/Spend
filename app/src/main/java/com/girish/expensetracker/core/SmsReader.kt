package com.girish.expensetracker.core

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/** What happened to one incoming SMS. */
sealed interface ReadResult {
    /** Not from a bank transaction sender (OTP apps, shops, personal numbers...). */
    data object NotBank : ReadResult
    /** Bank sender, but promotional (-P) or offer/scam wording. */
    data object Promo : ReadResult
    /** Known layout, but no money moved (pre-debit notices, reward points...). */
    data object Informational : ReadResult
    /** Known layout for an account/card that is not on the tracked list. */
    data class UnknownSource(val parsed: ParsedSms) : ReadResult
    /** Looks like a transaction but no layout matched: goes to the Unparsed list, never counted. */
    data class Unparsed(val body: String) : ReadResult
    data class Parsed(val parsed: ParsedSms) : ReadResult
}

object SmsReader {

    // DLT headers look like "VM-HDFCBK-S" (prefix, 6-char entity, optional S/T/G/P type).
    private val dltHeader = Regex("^[A-Z]{2}-([A-Z0-9]{6})(?:-([STGP]))?$", RegexOption.IGNORE_CASE)

    /**
     * DLT sender entity -> bank. The first four banks have exact layouts; the rest are read by [Generic].
     * Codes collected from the banks' own SMS (and cross-checked against open-source parsers).
     */
    private val bankCodes: Map<String, String> = buildMap {
        fun bank(name: String, vararg codes: String) = codes.forEach { put(it, name) }
        bank("HDFC", "HDFCBK", "HDFCBN", "HDFCCC")
        bank("SBI", "SBIUPI", "SBICRD", "MYSBIC", "SBIINB", "SBIPSG", "CBSSBI", "ATMSBI", "SBIBNK", "SBMSMS")
        bank("ICICI", "ICICIT", "ICICIB", "ICICIS", "ICICIO")
        bank("DCB", "DCBANK", "DCBBNK")
        bank("AXIS", "AXISBK", "AXISBN", "AXISCC", "AXISMR")
        bank("KOTAK", "KOTAKB", "KOTAKD", "KOTAKC", "KOTAKM")
        bank("IDFC", "IDFCBK", "IDFCFB", "IDFCCC")
        bank("YES", "YESBNK", "YESBKC")
        bank("AU", "AUBANK", "AUBKCC")
        bank("INDUSIND", "INDUSB", "INDUSL")
        bank("BOB", "BOBTXN", "BOBSMS", "BOBCRD", "BARODA")
        bank("PNB", "PNBSMS", "PNBBNK")
        bank("CANARA", "CANBNK", "CANARA")
        bank("UNION", "UNIONB", "UBINSM")
        bank("FEDERAL", "FEDBNK", "FEDSMS", "FEDFIB", "FEDSCP")
        bank("INDIAN", "INDBNK", "INDIAN")
        bank("IOB", "IOBCHN", "IOBBNK")
        bank("BOI", "BOIIND", "BOIBNK")
        bank("CENTRAL", "CENTBK")
        bank("UCO", "UCOBNK")
        bank("IDBI", "IDBIBK")
        bank("RBL", "RBLBNK", "RBLCRD")
        bank("EQUITAS", "EQUTAS", "EQUITS", "EQUITA")
        bank("BANDHAN", "BANDHN")
        bank("KARNATAKA", "KBLBNK", "KTKBNK")
        bank("SIB", "SIBSMS", "SIBBNK")
        bank("CUB", "CUBANK", "CUBLTD")
        bank("HSBC", "HSBCIN")
        bank("SC", "SCBANK", "STANCB")
        bank("AMEX", "AMEXIN")
        bank("ONECARD", "ONECRD", "ONECAR")
        bank("SLICE", "SLCBNK", "SLCEIT")
        bank("AIRTEL", "AIRBNK")
        bank("JIO", "JIOPBS")
    }

    /** A taught SMS with no account digits ("?") belongs to the owner's only card (or account) at that bank, if there is one. */
    private fun withOnlySource(p: ParsedSms, profile: Profile): ParsedSms {
        if (p.source.last4 != "?") return p
        val mine = (if (p.source.type == SourceType.CARD) profile.cards else profile.accounts).filter { it.bank == p.source.bank }
        return if (mine.size == 1) p.copy(source = mine.first()) else p
    }

    /**
     * A payee the bank never filled in: SBI's template text ("trf to {payeeName}", "DUMMY NAME"), a link ("https") or
     * a time stamp ("19:04:47- DCB Bank LTD"). Read as no name, so the payment can pair with the owner's own account
     * or be asked about, instead of looking like a real payee.
     */
    private val placeholderName = Regex("^\\{\\w*\\}$|^dummy ?name$|^https?$|^\\d{1,2}:\\d{2}(?::\\d{2})?\\b", RegexOption.IGNORE_CASE)

    fun isPlaceholderName(name: String?): Boolean = name != null && placeholderName.containsMatchIn(name.trim())

    private fun withoutPlaceholderName(p: ParsedSms): ParsedSms = if (isPlaceholderName(p.counterparty)) p.copy(counterparty = null) else p

    /** The bank behind a DLT sender ("VM-AXISBK-S" -> "AXIS"), or null for anything that isn't a bank. */
    /** The first DLT entity code of [bank] ("AXIS" -> "AXISBK"), for synthetic senders of notification alerts. */
    fun codeFor(bank: String): String? = bankCodes.entries.firstOrNull { it.value == bank }?.key

    /** Every bank the reader knows, by its short name. */
    val banks: Set<String> get() = bankCodes.values.toSet()

    /** True for any DLT sender header ("VM-HDFCBK-S", "AX-AMAZON-P"), bank or not: the title of an SMS notification. */
    fun isSenderHeader(text: String): Boolean = dltHeader.matches(text.trim())

    fun bankOf(sender: String): String? =
        dltHeader.matchEntire(sender.trim())?.groupValues?.get(1)?.uppercase()?.let { bankCodes[it] }

    private val promoPhrases = listOf(
        "pre-approved", "preapproved", "pre approved", "eligible", "eligibility", "personal loan",
        "loan offer", "offer", "claim", "click here", "step away", "kyc", "reward worth",
        "you have won", "you've won", "lucky", "limited period", "apply now", "upgrade your",
    )

    private val informationalPhrases = listOf(
        "will be debited", "reward points credited", "mandate to", "has been cancelled",
        "txn locked", "login pin", "fingerprint login", "logged in", "reset password",
        "upi registration", "adding dcb bank account",
        // Statements, reminders and duplicate confirmations: no new money moved.
        "statement", "will be deducted", "will auto-debit", "has been mailed",
        "we have successfully debited your hdfc bank credit card ending",
        // Bill reminders and overdue notices: they quote the amount due, but nothing has been paid or sent.
        "overdue", "over due", "past due", "minimum due", "min due", "minimum amount due", "min. amount due", "total amount due",
        "amount due", "not been received", "not received your payment", "not been paid", "unpaid", "late payment", "late fee",
        "pay now", "payment is due", "payment due", "due date", "is due on", "is due by", "kindly pay", "please pay",
        // Truecaller rebuilds a card's bill reminder as a spend "at BILL DUE ON 21ST DEC".
        "at bill due", "bill due on",
        // Offers to turn a past spend into EMIs ("Hurry! Split Rs.10796 spent on ... into SmartEMIs"): no new money.
        "smartemi", "smart emi", "into emis", "convert to emi", "convert it to emi",
        // ICICI's "Rs 307/min Rs 100 due for ICICI Bank Credit Card XX1234 ... Ignore if paid".
        "ignore if paid", "/min rs",
    )

    private val looksTransactional = Regex(
        "(?:rs\\.?|inr)\\s?[\\d,]+(?:\\.\\d+)?.*?(?:debited|credited|spent|sent|deducted|received|paid|withdrawn|refund|reversed)" +
            "|(?:debited|credited|spent|sent|deducted|received|paid|withdrawn|refund|reversed).*?(?:rs\\.?|inr)\\s?[\\d,]+",
        RegexOption.IGNORE_CASE,
    )

    private val emailFooter = Regex(
        "Did you know\\??|For more details on|To unsubscribe|This is a system[- ]generated|Please do not reply|©|\\(c\\) HDFC|Click here|Available Balance",
        RegexOption.IGNORE_CASE,
    )
    private val amountWord = Regex("(?:rs\\.?|inr|₹)\\s?[\\d,]+", RegexOption.IGNORE_CASE)

    private val emailSentence = Regex("Rs\\.?\\s?[\\d,.]+ spent on your SBI Credit Card ending", RegexOption.IGNORE_CASE)

    fun read(sender: String, body: String, profile: Profile, learned: List<LearnedLayout> = emptyList()): ReadResult {
        val header = dltHeader.matchEntire(sender.trim()) ?: return ReadResult.NotBank
        val entity = header.groupValues[1].uppercase()
        val type = header.groupValues[2].uppercase()
        val bank = bankCodes[entity] ?: return ReadResult.NotBank
        if (type == "P") return ReadResult.Promo

        var text = body.replace(Regex("\\s+"), " ").trim()
        // A bank email read from its notification starts with the subject and a greeting: read from the sentence itself.
        if (sender.startsWith("NT-")) {
            emailSentence.find(text)?.let { text = text.substring(it.range.first) }
            // ...and ends with a marketing footer ("Did you know? ... click here"), which must not make the alert an offer.
            emailFooter.find(text)?.let { f -> if (amountWord.containsMatchIn(text.substring(0, f.range.first))) text = text.substring(0, f.range.first).trim() }
        }
        val lower = text.lowercase()
        if (informationalPhrases.any { it in lower }) return ReadResult.Informational

        // Exact layouts first; for other banks (and new layouts of known ones) the generic phrasing rules.
        val parsed = (
            Layouts.parse(text)
                // Layouts the owner taught by tapping an SMS come before the generic guesses.
                ?: learned.asSequence().filter { it.bank == bank }.firstNotNullOfOrNull { Teach.parse(it, text) }
                ?: Generic.parse(text, bank)
            )?.let { p -> withOnlySource(p, profile) }?.let(::withoutPlaceholderName)
        // Offer and scam wording is never a transaction, however money-like it reads ("Rs.60,000 credited to your
        // pre-approved loan"). Exact layouts can't match such text; the generic rules are stopped here.
        // The payee's own name is left out of that check: "...to LUCKY RESTAURANT" is a real payment.
        if (parsed != null && parsed.template.name.startsWith("GENERIC")) {
            val rest = parsed.counterparty?.trim()?.lowercase()?.takeIf { it.length >= 3 }?.let { lower.replace(it, " ") } ?: lower
            if (promoPhrases.any { it in rest }) return ReadResult.Promo
        }
        // A notification rebuilt as a card spend "at AX-SBICRD-P": the "merchant" is an SMS sender, so it was an offer.
        if (parsed?.counterparty?.let { dltHeader.matches(it.trim()) } == true) return ReadResult.Promo
        if (parsed == null) {
            if (promoPhrases.any { it in lower }) return ReadResult.Promo
            // OTPs, requests and reminders mention money but move none: never shown as "couldn't read".
            if (Generic.isNoise(text)) return ReadResult.Informational
            return if (looksTransactional.containsMatchIn(text)) ReadResult.Unparsed(text) else ReadResult.Informational
        }
        if (!profile.isKnown(parsed.source)) {
            // A transfer between your own accounts can mention an account that bank doesn't hold; it is never spend.
            val cp = parsed.counterparty.orEmpty()
            if (profile.isSelfName(cp) || profile.isSelfVpa(cp)) return ReadResult.Informational
            return ReadResult.UnknownSource(parsed)
        }
        return ReadResult.Parsed(parsed)
    }
}

/** The bank SMS layouts seen in real messages (Jul–Oct 2026). Each returns null if the text does not match. */
internal object Layouts {

    private const val AMT = "([\\d,]+(?:\\.\\d{1,2})?)"
    private val I = RegexOption.IGNORE_CASE

    private class Layout(val regex: Regex, val build: (MatchResult) -> ParsedSms?)

    private val layouts: List<Layout> = listOf(
        // Sent Rs.135.34 From HDFC Bank A/C *1234 To RAVI SHANKAR On 25/10/26 Ref 100000000001
        Layout(Regex("^Sent Rs\\.?$AMT From HDFC Bank A/C \\*?(\\d{4}) To (.+?) On (\\d{2}/\\d{2}/\\d{2}) Ref (\\d+)", I)) { m ->
            ParsedSms(Template.HDFC_UPI_SENT, Direction.DEBIT, paise(m[1]), acct("HDFC", m[2]), m[3], Dates.parse(m[4]), m[5], null)
        },
        // UPI Mandate: Sent Rs.170.00 from HDFC Bank A/c 1234 To Google Play 15/08/26 Ref 100000000001
        Layout(Regex("^UPI Mandate: Sent Rs\\.?$AMT from HDFC Bank A/c \\*?(\\d{4}) To (.+?) (\\d{2}/\\d{2}/\\d{2}) Ref (\\d+)", I)) { m ->
            ParsedSms(Template.HDFC_UPI_MANDATE, Direction.DEBIT, paise(m[1]), acct("HDFC", m[2]), m[3], Dates.parse(m[4]), m[5], null)
        },
        // UPDATE: INR 5,000.00 debited from HDFC Bank XX1234 on 02-OCT-26. Info: ACH D- GROWW INVEST TECH PR-XXXX. Avl bal:INR ...
        Layout(Regex("^UPDATE: INR $AMT debited from HDFC Bank XX(\\d{4}) on (\\d{2}-[A-Z]{3}-\\d{2})\\. Info: (.+?)\\. Avl bal", I)) { m ->
            ParsedSms(Template.HDFC_ACH_UPDATE, Direction.DEBIT, paise(m[1]), acct("HDFC", m[2]), achPayee(m[4]), Dates.parse(m[3]), null, m[4])
        },
        // IMPS INR 2,00,000.00 sent from HDFC Bank A/c XX1234 on 23-11-26 To A/c xxxxxxxxxx2703 Ref-632761085001
        // (also NEFT/RTGS). The other side is only an account number; a saved payee's name is put on it later (PayeeBook).
        Layout(Regex("^(IMPS|NEFT|RTGS) INR $AMT sent from HDFC Bank A/c XX(\\d{4}) on (\\d{2}-\\d{2}-\\d{2}) To A/c [xX*]*(\\d{3,6}) Ref-?\\s?(\\w+)", I)) { m ->
            ParsedSms(Template.HDFC_IMPS_SENT, Direction.DEBIT, paise(m[2]), acct("HDFC", m[3]), PayeeBook.label(m[5]), Dates.parse(m[4]), m[6], m[1].uppercase())
        },
        // Amt Deducted! Rs.400000 from your HDFC Bank A/c XX1234 for NEFT txn via HDFC Bank Online Banking
        // (net banking NEFT/RTGS/IMPS): no name, no account number, no reference; the owner says who it went to.
        Layout(Regex("^Amt Deducted! Rs\\.?\\s?$AMT from your HDFC Bank A/c XX(\\d{4}) for (NEFT|RTGS|IMPS) txn", I)) { m ->
            ParsedSms(Template.HDFC_IMPS_SENT, Direction.DEBIT, paise(m[1]), acct("HDFC", m[2]), null, null, null, m[3].uppercase())
        },
        // HDFC email of the same transfer: "INR 100.00 has been debited from your account ending xxxxxxxxxx1234 on 23-11-26
        // and credited to the account ending xxxxxxxxxx2703 via IMPS. IMPS Reference No: 632761084472" (same reference).
        Layout(Regex("INR $AMT has been debited from your account ending [xX*]*(\\d{4}) on (\\d{2}-\\d{2}-\\d{2}) and credited to the account ending [xX*]*(\\d{3,6}) via (IMPS|NEFT|RTGS)\\.? (?:\\w+ )?Reference No:? ?(\\w+)", I)) { m ->
            ParsedSms(Template.HDFC_IMPS_SENT, Direction.DEBIT, paise(m[1]), acct("HDFC", m[2]), PayeeBook.label(m[4]), Dates.parse(m[3]), m[6], m[5].uppercase())
        },
        // PAYMENT ALERT! INR 9000.00 deducted from HDFC Bank A/C No 1234 towards Indian Clearing Corporation Lt UMRN: ...
        Layout(Regex("^PAYMENT ALERT! INR $AMT deducted from HDFC Bank A/C No (\\d{4}) towards (.+?) UMRN", I)) { m ->
            ParsedSms(Template.HDFC_ACH_ALERT, Direction.DEBIT, paise(m[1]), acct("HDFC", m[2]), m[3].trim(), null, null, m[3].trim())
        },
        // INR 5000.00 debited to HDFC Bank A/C No XXXXXXXXXX1234 towards Indian Clearing Corporation Ltd / 0075433023 with UMRN ...
        // (the 2024 wording of PAYMENT ALERT: the same debit as its UPDATE SMS)
        Layout(Regex("^INR $AMT debited to HDFC Bank A/C No X*(\\d{4}) towards (.+?)(?: / \\d+)? with UMRN", I)) { m ->
            ParsedSms(Template.HDFC_ACH_ALERT, Direction.DEBIT, paise(m[1]), acct("HDFC", m[2]), m[3].trim(), null, null, m[3].trim())
        },
        // HDFC email: Rs.1.00 is debited from your account ending 1234 towards VPA ****@slc (Groww) on 12-11-26. UPI transaction reference no.: 100000000001
        // (same reference as the SMS, so the two are read once)
        Layout(Regex("Rs\\.?\\s?$AMT is debited from your account ending (\\d{4}) towards VPA \\S+ \\((.+?)\\) on (\\d{2}-\\d{2}-\\d{2})\\. UPI transaction reference no\\.?:? ?(\\d+)", I)) { m ->
            ParsedSms(Template.HDFC_UPI_SENT, Direction.DEBIT, paise(m[1]), acct("HDFC", m[2]), m[3], Dates.parse(m[4]), m[5], null)
        },
        // Spent Rs.585 On HDFC Bank Card 4321 At ..PVR LIMITED_ On 2026-08-19:00:16:16.
        Layout(Regex("^Spent Rs\\.?$AMT On HDFC Bank Card (\\d{4}) At (.+?) On (\\d{4}-\\d{2}-\\d{2})", I)) { m ->
            ParsedSms(Template.HDFC_CARD_SPENT, Direction.DEBIT, paise(m[1]), card("HDFC", m[2]), cleanMerchant(m[3]), Dates.parse(m[4]), null, null)
        },
        // Rs.649 without OTP/PIN HDFC Bank Card x4321 At NETFLIX On 2026-08-25:21:56:18.  (recurring card charge)
        Layout(Regex("^Rs\\.?$AMT without OTP/PIN HDFC Bank Card x(\\d{4}) At (.+?) On (\\d{4}-\\d{2}-\\d{2})", I)) { m ->
            ParsedSms(Template.HDFC_CARD_SPENT, Direction.DEBIT, paise(m[1]), card("HDFC", m[2]), cleanMerchant(m[3]), Dates.parse(m[4]), null, null)
        },
        // Amount Spent: Rs.649 with HDFC Bank Credit Card 4321 at NETFLIX on 2026-10-25:23:17:51
        Layout(Regex("^Amount Spent: Rs\\.?$AMT with HDFC Bank Credit Card (\\d{4}) at (.+?) on (\\d{4}-\\d{2}-\\d{2})", I)) { m ->
            ParsedSms(Template.HDFC_CARD_AMOUNT_SPENT, Direction.DEBIT, paise(m[1]), card("HDFC", m[2]), cleanMerchant(m[3]), Dates.parse(m[4]), null, null)
        },
        // AutoPay (E-mandate) Success! For NETFLIX Txn Amt:INR649.00 Dt:25/10/2026 Via:HDFC Bank CC 4321
        Layout(Regex("^AutoPay \\(E-mandate\\) Success! For (.+?) Txn Amt:INR ?$AMT Dt:(\\d{2}/\\d{2}/\\d{4}) Via:HDFC Bank CC (\\d{4})", I)) { m ->
            ParsedSms(Template.HDFC_AUTOPAY_SUCCESS, Direction.DEBIT, paise(m[2]), card("HDFC", m[4]), cleanMerchant(m[1]), Dates.parse(m[3]), null, null)
        },
        // DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 6000.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 4321 ON 23-9-2026.
        Layout(Regex("PAYMENT OF Rs\\.? ?$AMT RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH (\\d{4}) ON (\\d{1,2}-\\d{1,2}-\\d{4})", I)) { m ->
            ParsedSms(Template.HDFC_CARD_PAYMENT_RECEIVED, Direction.CREDIT, paise(m[1]), card("HDFC", m[2]), null, Dates.parse(m[3]), null, null)
        },
        // HDFC Bank Cardmember, Payment of Rs 3000.00 was credited to your card ending 4321 on 30/JUL/2026.
        Layout(Regex("Payment of Rs\\.? ?$AMT was credited to your card ending (\\d{4}) on (\\d{2}/[A-Z]{3}/\\d{4})", I)) { m ->
            ParsedSms(Template.HDFC_CARD_PAYMENT_CREDITED, Direction.CREDIT, paise(m[1]), card("HDFC", m[2]), null, Dates.parse(m[3]), null, null)
        },
        // Credit Alert! Rs.5000.00 credited to HDFC Bank A/c XX1234 on 10-09-26 from VPA someone@oksbi (UPI 100000000001)
        Layout(Regex("^Credit Alert! Rs\\.?$AMT credited to HDFC Bank A/c XX(\\d{4}) on (\\d{2}-\\d{2}-\\d{2}) from VPA (\\S+) \\(UPI (\\d+)\\)", I)) { m ->
            ParsedSms(Template.HDFC_UPI_CREDIT, Direction.CREDIT, paise(m[1]), acct("HDFC", m[2]), m[4], Dates.parse(m[3]), m[5], null)
        },
        // Update! INR 1,00,000.00 deposited in HDFC Bank A/c XX1234 on 07-AUG-26 for NEFT Cr-...-SALARY PAYMENT-....Avl bal INR ...
        Layout(Regex("^Update! INR $AMT deposited in HDFC Bank A/c XX(\\d{4}) on (\\d{2}-[A-Z]{3}-\\d{2}) for (.+?)\\.?Avl bal", I)) { m ->
            ParsedSms(Template.HDFC_DEPOSIT, Direction.CREDIT, paise(m[1]), acct("HDFC", m[2]), null, Dates.parse(m[3]), null, m[4].trim())
        },
        // Received! INR 50,000.00 in HDFC Bank A/c xx1234 On 15-09-26 For IMPS -GROWW INVEST TECH PR- 100000000001 Avl bal INR ...
        Layout(Regex("^Received! INR $AMT in HDFC Bank A/c xx(\\d{4}) On (\\d{2}-\\d{2}-\\d{2}) For (.+?) Avl bal", I)) { m ->
            ParsedSms(Template.HDFC_IMPS_RECEIVED, Direction.CREDIT, paise(m[1]), acct("HDFC", m[2]), null, Dates.parse(m[3]), null, m[4].trim())
        },
        // Dear UPI user A/C X5678 debited by 70.00 on date 24Oct26 trf to KRISHNA STORES Refno 100000000001
        Layout(Regex("^Dear UPI user A/C X(\\d{4}) debited by $AMT on date (\\d{1,2}[A-Z]{3}\\d{2}) trf to (.+?) Refno (\\d+)", I)) { m ->
            ParsedSms(Template.SBI_UPI_DEBIT, Direction.DEBIT, paise(m[2]), acct("SBI", m[1]), m[4].trim(), Dates.parse(m[3]), m[5], null)
        },
        // Dear SBI User, your A/c X5678-credited by Rs.1286 on 18Aug26 transfer from FRIENDNAMEKS Ref No 100000000001 -SBI
        Layout(Regex("^Dear SBI User, your A/c X(\\d{4})-credited by Rs\\.?$AMT on (\\d{1,2}[A-Z]{3}\\d{2}) transfer from (.+?) Ref No (\\d+)", I)) { m ->
            ParsedSms(Template.SBI_CREDIT, Direction.CREDIT, paise(m[2]), acct("SBI", m[1]), m[4].trim(), Dates.parse(m[3]), m[5], null)
        },
        // Rs.723.08 spent on your SBI Credit Card ending 1111 at ZOMATO on 03/08/26.
        Layout(Regex("^Rs\\.?$AMT spent on your SBI Credit Card ending (\\d{4}) at (.+?) on (\\d{2}/\\d{2}/\\d{2})", I)) { m ->
            ParsedSms(Template.SBI_CARD_SPENT, Direction.DEBIT, paise(m[1]), card("SBI", m[2]), cleanMerchant(m[3]), Dates.parse(m[4]), null, null)
        },
        // Truecaller's SBI Card transaction card rebuilt without the card's digits (see TxnCard).
        Layout(Regex("^Rs\\.?$AMT spent on your SBI Credit Card at (.+?) on (\\d{2}/\\d{2}/\\d{2})", I)) { m ->
            ParsedSms(Template.SBI_CARD_SPENT, Direction.DEBIT, paise(m[1]), Source("SBI", UNASSIGNED, SourceType.CARD), cleanMerchant(m[2]), Dates.parse(m[3]), null, null)
        },
        // Dear SBI Cardholder, payment of Rs. 27951.76 for your SBI Credit Card has been successfully processed. ref no : EKT53GV1Z4WTSX.
        Layout(Regex("payment of Rs\\.? ?$AMT for your SBI Credit Card has been successfully processed\\.?(?: ref no ?: ?(\\w+))?", I)) { m ->
            ParsedSms(Template.SBI_CARD_PAYMENT, Direction.CREDIT, paise(m[1]), Source("SBI", "*", SourceType.CARD), null, null, m[2].ifEmpty { null }, null)
        },
        // DCB Bank Alert - A/c no. *7777 is credited by INR 30. Avail Bal is INR 10000.00 on 17-oct-2026 02:15 PM.
        Layout(Regex("^DCB Bank Alert - A/c no\\. \\*(\\d{4}) is credited by INR $AMT\\. .*? on (\\d{2}-(?:[A-Z]{3}|\\d{2})-\\d{4})", I)) { m ->
            ParsedSms(Template.DCB_CREDIT, Direction.CREDIT, paise(m[2]), acct("DCB", m[1]), null, Dates.parse(m[3]), null, null)
        },
        // INR 1000.00 credited to your DCB Bank a/c 7777 from UPI ID someone@okaxis. UPI ref. 100000000001. Available balance ...
        Layout(Regex("^INR $AMT credited to your DCB Bank a/c (\\d{4}) from UPI ID (\\S+?)\\.? UPI ref\\. (\\d+)", I)) { m ->
            ParsedSms(Template.DCB_UPI_CREDIT, Direction.CREDIT, paise(m[1]), acct("DCB", m[2]), m[3], null, m[4], null)
        },
        // INR 2000.00 debited DCB a/c 7777; to SOME NAME; UPI 100000000001. Not you? ...
        Layout(Regex("^INR $AMT debited DCB a/c (\\d{4}); to (.+?); UPI (\\d+)", I)) { m ->
            ParsedSms(Template.DCB_UPI_DEBIT, Direction.DEBIT, paise(m[1]), acct("DCB", m[2]), m[3].trim(), null, m[4], null)
        },
        // INR 1014.1 debited DCB Bank a/c*7777 POS/Ecom txn to some shop on 31-08-2026 03:34 AM.
        Layout(Regex("^INR $AMT debited DCB Bank a/c\\*(\\d{4}) POS/Ecom txn to (.+?) on (\\d{2}-\\d{2}-\\d{4})", I)) { m ->
            ParsedSms(Template.DCB_CARD_SPENT, Direction.DEBIT, paise(m[1]), acct("DCB", m[2]), cleanMerchant(m[3]), Dates.parse(m[4]), null, null)
        },
        // Both ICICI card-spend wordings: "INR .. spent using .. on MERCHANT. Avl Limit" and "Rs .. spent on .. at MERCHANT. Avl Lmt".
        Layout(Regex("^(?:Rs\\.?|INR)\\s?$AMT spent (?:on|using) ICICI Bank Card XX(\\d{4}) on (\\d{1,2}-[A-Za-z]{3}-\\d{2}) (?:on|at) (.+?)\\.?\\s*Avl\\s*L(?:imi|m)t", I)) { m ->
            ParsedSms(Template.ICICI_CARD_SPENT, Direction.DEBIT, paise(m[1]), card("ICICI", m[2]), cleanMerchant(m[4]), Dates.parse(m[3]), null, null)
        },
        // AMAZON PAY INDIA PRIVA refund of Rs 659.00 credited to ICICI Bank Credit Card XX4001 on 17-OCT-25.
        Layout(Regex("refund of (?:Rs\\.?|INR)\\s?$AMT credited to ICICI Bank Credit Card XX(\\d{4}) on (\\d{1,2}-[A-Za-z]{3}-\\d{2})", I)) { m ->
            ParsedSms(Template.GENERIC_CARD_REFUND, Direction.CREDIT, paise(m[1]), card("ICICI", m[2]), null, Dates.parse(m[3]), null, null)
        },
        // Dear Customer, payment of INR 2,000.00 towards your ICICI Bank Credit Card XX9998 has been received through Click to Pay on 03-SEP-26.
        Layout(Regex("payment of INR $AMT towards your ICICI Bank Credit Card XX(\\d{4}) has been received.*? on (\\d{2}-[A-Z]{3}-\\d{2})", I)) { m ->
            ParsedSms(Template.ICICI_CARD_PAYMENT, Direction.CREDIT, paise(m[1]), card("ICICI", m[2]), null, Dates.parse(m[3]), null, null)
        },
        // Rs.5000 withdrawn from HDFC Bank Card x4321 at +P H ROAD BRANCH on 2026-08-14:17:32:20.
        Layout(Regex("^Rs\\.?$AMT withdrawn from HDFC Bank Card x(\\d{4}) at (.+?) on (\\d{4}-\\d{2}-\\d{2})", I)) { m ->
            ParsedSms(Template.HDFC_CARD_WITHDRAWAL, Direction.DEBIT, paise(m[1]), card("HDFC", m[2]), cleanMerchant(m[3]), Dates.parse(m[4]), null, null)
        },
        // Bill Paid: VILPOSTPAID Bill 99XXXXXXXX of Rs. 532.19 paid on 07-Aug-2026 from HDFC Bank Credit Card xx4321 via SmartPay. Ref:...
        Layout(Regex("^Bill Paid: (\\S+) Bill \\S+ of Rs\\.? ?$AMT paid on (\\d{2}-[A-Z]{3}-\\d{4}) from HDFC Bank Credit Card xx(\\d{4})", I)) { m ->
            ParsedSms(Template.HDFC_SMARTPAY_BILL, Direction.DEBIT, paise(m[2]), card("HDFC", m[4]), m[1], Dates.parse(m[3]), null, "Bill")
        },
    )

    fun parse(text: String): ParsedSms? {
        for (layout in layouts) {
            val m = layout.regex.find(text) ?: continue
            return layout.build(m) ?: continue
        }
        return null
    }

    private operator fun MatchResult.get(i: Int): String = groupValues[i]

    private fun paise(raw: String): Long {
        val clean = raw.replace(",", "")
        val parts = clean.split('.')
        val rupees = parts[0].toLong()
        val frac = parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLong() ?: 0L
        return rupees * 100 + frac
    }

    private fun acct(bank: String, last4: String) = Source(bank, last4, SourceType.ACCOUNT)
    private fun card(bank: String, last4: String) = Source(bank, last4, SourceType.CARD)

    /** "..PVR LIMITED_" -> "PVR LIMITED" */
    private fun cleanMerchant(raw: String): String = raw.trim().trim('.', '_', ' ')

    /**
     * "ACH D- GROWW INVEST TECH PR-AIETEPGNRN9T" -> "GROWW INVEST TECH PR";
     * "RFX 161126BTT16719 USD2000.0@94.45" (an outward remittance) -> "Foreign remittance USD 2000".
     */
    private fun achPayee(info: String): String {
        Remittance.payee(info)?.let { return it }
        return info.removePrefix("ACH D-").trim().substringBeforeLast('-').trim()
    }
}

internal object Dates {
    private fun f(pattern: String): DateTimeFormatter =
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(Locale.ENGLISH)

    private val formats = listOf(
        Regex("^\\d{2}/\\d{2}/\\d{2}$") to f("dd/MM/yy"),
        Regex("^\\d{2}/\\d{2}/\\d{4}$") to f("dd/MM/yyyy"),
        Regex("^\\d{2}-\\d{2}-\\d{2}$") to f("dd-MM-yy"),
        Regex("^\\d{1,2}-\\d{1,2}-\\d{4}$") to f("d-M-yyyy"),
        Regex("^\\d{4}-\\d{2}-\\d{2}$") to f("yyyy-MM-dd"),
        Regex("^\\d{2}-[A-Za-z]{3}-\\d{2}$") to f("dd-MMM-yy"),
        Regex("^\\d{2}-[A-Za-z]{3}-\\d{4}$") to f("dd-MMM-yyyy"),
        Regex("^\\d{2}/[A-Za-z]{3}/\\d{4}$") to f("dd/MMM/yyyy"),
        Regex("^\\d{1,2}[A-Za-z]{3}\\d{2}$") to f("dMMMyy"),
        // Looser shapes other banks use: single-digit day or month, 2- or 4-digit year.
        Regex("^\\d{1,2}/\\d{1,2}/\\d{4}$") to f("d/M/yyyy"),
        Regex("^\\d{1,2}/\\d{1,2}/\\d{2}$") to f("d/M/yy"),
        Regex("^\\d{1,2}-\\d{1,2}-\\d{2}$") to f("d-M-yy"),
        Regex("^\\d{1,2}-[A-Za-z]{3}-\\d{4}$") to f("d-MMM-yyyy"),
        Regex("^\\d{1,2}-[A-Za-z]{3}-\\d{2}$") to f("d-MMM-yy"),
        Regex("^\\d{1,2}/[A-Za-z]{3}/\\d{4}$") to f("d/MMM/yyyy"),
        Regex("^\\d{1,2} [A-Za-z]{3} \\d{4}$") to f("d MMM yyyy"),
    )

    fun parse(raw: String): LocalDate? {
        val s = raw.trim()
        for ((shape, fmt) in formats) {
            if (shape.matches(s)) return runCatching { LocalDate.parse(s, fmt) }.getOrNull()
        }
        return null
    }
}

/**
 * Banks without an exact layout. Indian bank SMS share a handful of phrasings ("INR 500 debited from A/c XX1234 ...
 * to NAME", "spent on ... Card X3349 at SHOP", "credited ... by a/c linked to VPA x@y"), so one set of rules reads
 * the amount, direction, account or card, the other side and the date. Anything it is unsure of returns null and
 * lands in "SMS I couldn't read" instead of being guessed. Checked against a few hundred real SMS shapes from
 * other open-source parsers' test suites (kept outside this repo).
 */
internal object Generic {

    private const val AMT = "([\\d,]*\\d(?:\\.\\d{1,2})?)"
    private val I = RegexOption.IGNORE_CASE

    private val amount = Regex("(?:rs\\.?|inr|₹)\\s*(?:rs\\.?\\s*)?$AMT", I)
    // An amount right after one of these is a balance or limit, never the transaction.
    private val notTheAmount = Regex("(?:bal(?:ance)?|limit|lmt|avlbl amt|avl amt|available|avl|avbl)\\b[^0-9]{0,22}$", I)

    /** Messages that mention money but move none: OTPs, requests, reminders, set-ups, failures. Never counted. */
    private val noise = Regex(
        "\\b(?:otp|one time password|payment request|collect request|requested|request of|is due|due on|due by|due date|" +
            "will be|declined|failed|unsuccessful|not processed|insufficient|mandate (?:created|registered)|has been created|" +
            "successfully created|activated|auto ?pay facility|for processing|revoked|statement|minimum amount|min amt|" +
            "reminder|bill generated|emi conversion|update your bank details|refund initiated)\\b",
        I,
    )
    private val debitWord = Regex(
        "(?<![a-z])(?:debited|debit(?!\\s?card)|dr\\.?(?=\\s|$)|spent|sent|paid|withdrawn|transferred|deducted|purchase|" +
            "payment successful|processed successfully|txn of|transaction of|used at|for using|thank you for using|done at)(?![a-z])",
        I,
    )
    private val creditWord = Regex("(?<![a-z])(?:credited|credit(?!\\s?card)|cr\\.?(?=\\s|$)|received|deposited|refunded|refund|reversed|reversal)(?![a-z])", I)
    private val interest = Regex("\\binterest\\b.{0,40}\\b(?:paid|credited)\\b", I)
    /** "X has received Rs 21 from your A/c" is money going out to X. */
    private val theyReceived = Regex("^(.{2,60}?) has received (?:rs\\.?|inr|₹)\\s?[\\d,.]+ from your a/?c", I)
    /** "Cashback of Rs.50 has been sent to your A/c" is money coming in. */
    private val toYou = Regex("(?:sent|transferred|paid|credited) to your (?:a/?c|account|card|kotak|[a-z]+ bank)", I)
    private val cardBillPaid = Regex(
        "payment.{0,80}(?:received|credited|successful|processed).{0,80}(?:credit ?card|card ending|bobcard)|" +
            "credit ?card.{0,60}payment.{0,60}(?:received|credited|successful)|" +
            "(?:received|credited).{0,40}(?:your )?payment.{0,60}(?:credit ?card|card)",
        I,
    )
    private val creditCardWords = Regex("credit ?card|creditcard|(?:avl|avbl|available)\\.? ?(?:credit )?(?:lmt|limit)|\\bcc\\b|bobcard", I)
    private val debitCard = Regex("debit ?card", I)
    private val anyCard = Regex("\\bcard\\b", I)
    private val number = Regex(
        "(a/?c|acct|acc|account|card)(?:\\s*(?:no\\.?|number|ending(?:\\s*with)?|num))?\\s*[:.\\-]?\\s*([xX*.\\d]*\\d{2,})",
        I,
    )
    /** A masked number with no keyword before it ("from XXXXXX9722", "Deposit No 300***123456"). */
    private val masked = Regex("[xX*]{2,}\\s?(\\d{3,6})\\b")
    private val dateToken = Regex(
        "\\b(\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[-/][A-Za-z]{3}[-/]\\d{2,4}|\\d{1,2}[-/]\\d{1,2}[-/]\\d{2,4}|\\d{1,2}[A-Za-z]{3}\\d{2})\\b",
    )
    private val vpa = Regex("(?:to|from|by|towards|at)\\s+(?:a/c linked to\\s+)?(?:vpa\\s+)?([\\w.\\-]+@[\\w.\\-]*\\w)", I)
    private val upiInfo = Regex("UPI/(?:DR/|CR/|P2[AM]/)?(?:[A-Z]{2,4}/)?[A-Z]?\\d{6,}/\\s*([^/.;]+?)(?:/|\\s+Value\\b|\\s+on\\s|\\.|;|$)", I)
    private val upiDash = Regex("UPI-\\d{6,}-([A-Z0-9][A-Z0-9 &'-]{1,30})", I)
    private val yesUpi = Regex("@UPI_(.+?)\\s+\\d{1,2}-\\d{1,2}-\\d{2,4}", I)
    /** "payment of INR 199.00 for Netflix via e-mandate". */
    private val paymentFor = Regex("payment of (?:rs\\.?|inr|₹)\\s?[\\d,.]+ for ([A-Za-z][\\w &'.-]{1,30}?)\\s+(?:via|using|on)\\b", I)
    private const val END = "(?:\\s+on\\s|\\s+\\d{1,2}[-/]|\\s+thru\\b|\\s+through\\b|\\s+via\\b|\\s+ref\\b|\\s+upi\\b|\\s+rrn\\b|\\s+has\\b|\\s+is\\b|" +
        "\\s+was\\b|\\s+for\\b|\\s+from\\b|\\s+refunded\\b|\\s+credited\\b|\\s+avl|\\s+total|\\.\\s|\\.(?=[A-Za-z]{2,})|\\.$|;|,|/(?![cC]\\b)|\\(|$)"
    // HDFC cards print the shop as "at ..ADYAR ANANDA BHA_ on": the leading dots are not part of the name.
    private val atPlace = Regex("\\bat\\s+\\.*([^.;]+?)$END", I)
    private val toWhom = Regex("\\b(?:towards|trf to|to)\\b\\s*:?\\s*([^.;(]+?)$END", I)
    private val fromWhom = Regex("\\b(?:from|by)\\s+([^.;(]+?)$END", I)
    /** Axis prints the shop after the time: "05-10-25 09:43:27 IST Swiggy Limi Avl Limit". */
    private val afterTime = Regex("\\d{1,2}:\\d{2}(?::\\d{2})?\\s*(?:IST|am|pm)?\\s+([A-Za-z][A-Za-z0-9 &.'*\\-]{1,30}?)\\s+(?:Avl|Avbl|Available|Bal)", I)
    private val onMerchant = Regex("\\bon\\s+([A-Z][A-Z0-9 &'*\\-]{2,}?)\\s+\\d{2}-\\d{2}-\\d{4}")
    private val creditedMerchant = Regex(";\\s*([A-Z0-9][A-Z0-9 &.\\-]{2,}?)\\s+credited")
    private val ref = Regex("(?:ref(?:erence)?\\.?(?:\\s*no)?|rrn|utr)\\s*[:.\\-]?\\s*(\\w{6,})", I)
    private val notAName = Regex(
        "^(?:a/?c|your|account|mobile|you|the|imps|neft|rtgs|upi|atm|card|ac|acct|rs|inr|an?|dispute|call|report|not you|" +
            "debit card purchase|purchase|transfer|bill payment|self|cash|ist|am|pm|manage|visit)\\b|\\ba/?c\\b|\\bupi\\b|linked to|\\d{6,}",
        I,
    )

    /** OTPs, payment requests, reminders and the like: the reader files these as informational, never as unread. */
    fun isNoise(text: String) = noise.containsMatchIn(text)

    fun parse(text: String, bank: String): ParsedSms? {
        if (isNoise(text)) return null
        val amt = amount.findAll(text).firstOrNull { !notTheAmount.containsMatchIn(text.substring(maxOf(0, it.range.first - 26), it.range.first)) }
            ?: return null
        val paise = toPaise(amt.groupValues[1]) ?: return null
        if (paise <= 0) return null

        val theyGot = theyReceived.find(text)
        val d = debitWord.find(text)
        val c = creditWord.find(text)
        val isCardBill = cardBillPaid.containsMatchIn(text)
        val direction = when {
            theyGot != null -> Direction.DEBIT
            isCardBill || interest.containsMatchIn(text) || toYou.containsMatchIn(text) -> Direction.CREDIT
            d != null && (c == null || d.range.first < c.range.first) -> Direction.DEBIT
            c != null -> Direction.CREDIT
            else -> return null
        }
        // The first numbered thing names the source: "A/c XX1234 ... thru card XX9239" is the account, not the card.
        val first = number.find(text)
        val digits = first?.groupValues?.get(2)?.filter(Char::isDigit)?.takeIf { it.length >= 2 }
            ?: masked.find(text)?.groupValues?.get(1)
        val isCard = !debitCard.containsMatchIn(text) &&
            (creditCardWords.containsMatchIn(text) || first?.groupValues?.get(1)?.lowercase() == "card" || (digits == null && anyCard.containsMatchIn(text)))
        // No number at all: "?" is resolved to the owner's only account (or card) at this bank, if there is one.
        val source = Source(bank, digits?.takeLast(4) ?: "?", if (isCard) SourceType.CARD else SourceType.ACCOUNT)
        val date = dateToken.findAll(text).firstNotNullOfOrNull { Dates.parse(it.groupValues[1]) }
        val reference = ref.find(text)?.groupValues?.get(1)

        val template = when {
            isCard && isCardBill -> Template.GENERIC_CARD_PAYMENT
            isCard && direction == Direction.DEBIT -> Template.GENERIC_CARD_SPENT
            isCard -> Template.GENERIC_CARD_REFUND
            direction == Direction.DEBIT -> Template.GENERIC_DEBIT
            else -> Template.GENERIC_CREDIT
        }
        val other = when {
            isCardBill -> null
            theyGot != null -> clean(theyGot.groupValues[1])
            else -> counterparty(text, direction)
        }
        // The whole SMS is kept as narration so salary, interest, cashback and ATM wording can be recognised.
        return ParsedSms(template, direction, paise, source, other, date, reference, text)
    }

    /** The other side: a UPI ID if there is one, else a shop or a name from the usual phrasings. */
    fun counterparty(text: String, direction: Direction): String? {
        // A UPI ID runs into the next word when the bank leaves out a space ("john@okbank.Ref No").
        vpa.find(text)?.let { return it.groupValues[1].replace(Regex("\\.(?:ref|rrn|upi|avl|bal|not)\\w*$", I), "").trimEnd('.') }
        val candidates = buildList {
            add(upiInfo); add(upiDash); add(yesUpi); add(paymentFor)
            if (direction == Direction.DEBIT) { add(atPlace); add(onMerchant); add(afterTime); add(creditedMerchant); add(toWhom) } else add(fromWhom)
        }
        for (re in candidates) {
            val name = re.find(text)?.groupValues?.get(1)?.let(::clean) ?: continue
            return name
        }
        return null
    }

    private fun clean(raw: String): String? {
        val name = raw.trim().trim('.', '_', ' ', ':', '-', ',').replace(Regex("\\s+"), " ")
        return if (name.length < 2 || notAName.containsMatchIn(name)) null else name.take(40)
    }

    private fun toPaise(raw: String): Long? {
        val clean = raw.replace(",", "").trimEnd('.')
        if (clean.isEmpty()) return null
        val parts = clean.split('.')
        val rupees = parts[0].toLongOrNull() ?: return null
        val frac = parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLongOrNull() ?: 0L
        return rupees * 100 + frac
    }
}
