package com.girish.expensetracker.core

import java.time.LocalDateTime

/** Turns a parsed SMS into a ledger entry: what kind of money movement it is, who the other side is, and a category guess. */
object Classifier {

    private val cardBillPayees = listOf("SBI CARD", "SBICARD", "ICICI BANK CREDIT", "HDFC BANK CREDIT", "CRED", "HDFC CREDIT CARD", "ICICI CREDIT CARD", "CREDIT CARD")
    private val investmentPayees = listOf("GROWW", "GR0WW", "INDIAN CLEARING", "INDIANCLEARING", "ZERODHA", "UPSTOX", "BSE", "NSE CLEARING", "MUTUAL FUND", "ICCL",
        // Groww's company, HDFC Securities, digital gold.
        "NEXT BILLION", "HSL SEC", "HDFC SEC", "AURAGOLD", "AURA GOLD", "SAFEGOLD")
    /** A jewellery chit paid monthly: money the family keeps for the owner. */
    private val chitPayees = listOf("GRT JEW", "THANGA MALI", "THANGAMALIGA", "THANGAMAYIL", "G~R~THANGA", "G R THANGA")
    private val refundWords = listOf("REFUND", "PLAYSTORE", "GOOGLE", "AMAZON", "FLIPKART", "PAYTM", "RAZORPAY", "BILLDESK")
    /** A purchase given back by the bank ("DEBIT CARD PUR ADJ", "REVERSAL", a chargeback): it undoes a spend, so it is a refund. */
    private val reversal = Regex("\\bPUR(?:CHASE)?\\.? ?ADJ|\\bREVERS(?:AL|ED)\\b|CHARGE ?BACK", RegexOption.IGNORE_CASE)

    fun classify(p: ParsedSms, receivedAt: LocalDateTime, profile: Profile, payeeRules: PayeeRules = PayeeRules.EMPTY): Txn {
        val name = p.counterparty.orEmpty()
        val upper = name.uppercase()
        val narration = p.narration.orEmpty().uppercase()
        // For a UPI ID only the handle counts: "ravi@paytm" is a person, the "@paytm" is just their bank app.
        val payer = upper.substringBefore('@')

        fun txn(kind: Kind, type: PayeeType? = null, category: String = kind.defaultCategory(), salary: Boolean = false) =
            Txn(p, kind, type, category, receivedAt, salary)

        return when (p.template) {
            Template.HDFC_UPI_SENT, Template.SBI_UPI_DEBIT, Template.DCB_UPI_DEBIT, Template.HDFC_IMPS_SENT -> when {
                profile.isSelfName(name) || profile.isSelfVpa(name) -> txn(Kind.TRANSFER)
                cardBillPayees.any { upper.startsWith(it) } || upper == "ICICI BANK" -> txn(Kind.TRANSFER, category = "Card bill")
                investmentPayees.any { it in upper } -> txn(Kind.INVESTMENT_LUMPSUM, PayeeType.MERCHANT)
                else -> spend(p, receivedAt, payeeRules)
            }

            Template.HDFC_UPI_MANDATE, Template.HDFC_AUTOPAY_SUCCESS ->
                txn(Kind.SUBSCRIPTION, PayeeType.MERCHANT)

            Template.HDFC_ACH_UPDATE, Template.HDFC_ACH_ALERT ->
                // Money sent abroad by bank transfer (foreign stocks under LRS): an investment unless the owner files it
                // otherwise ("Abroad" spend, family). Foreign card spends (AI credits, travel) are card spends, not this.
                if (Remittance.isRemittance(narration)) payeeRules.lookup(name)?.let { r -> Txn(p, kindFor(r.category), r.type, r.category, receivedAt) }
                    ?: txn(Kind.INVESTMENT_LUMPSUM, PayeeType.MERCHANT, INVESTMENT)
                else if (investmentPayees.any { it in narration || it in upper }) txn(Kind.INVESTMENT_SIP, PayeeType.MERCHANT)
                else txn(Kind.SPEND, PayeeType.MERCHANT, "Bills & EMI")

            Template.HDFC_CARD_SPENT, Template.HDFC_CARD_AMOUNT_SPENT, Template.SBI_CARD_SPENT,
            Template.ICICI_CARD_SPENT, Template.DCB_CARD_SPENT ->
                spend(p, receivedAt, payeeRules)

            Template.HDFC_CARD_WITHDRAWAL -> txn(Kind.SPEND, PayeeType.MERCHANT, "Cash")

            Template.HDFC_SMARTPAY_BILL -> txn(Kind.SPEND, PayeeType.MERCHANT, "Bills")

            Template.HDFC_CARD_PAYMENT_RECEIVED, Template.HDFC_CARD_PAYMENT_CREDITED, Template.SBI_CARD_PAYMENT,
            Template.ICICI_CARD_PAYMENT ->
                txn(Kind.TRANSFER, category = "Card bill")

            Template.HDFC_UPI_CREDIT, Template.DCB_UPI_CREDIT, Template.SBI_CREDIT -> when {
                profile.isSelfVpa(name) || profile.isSelfName(name) -> txn(Kind.TRANSFER)
                payeeRules.lookup(name)?.type == PayeeType.MERCHANT -> txn(Kind.REFUND, PayeeType.MERCHANT, "Refund")
                // Money back from an investment platform is a payout, not a friend repaying you.
                investmentPayees.any { it in payer } -> txn(Kind.INCOME, category = "Money in")
                // Refunds and merchant credits (GPay refund, Play Store, a shop) reduce spend but are not people.
                // Cashback is a reward, not money back for a purchase: it never lowers spend (owner's rule).
                "CASHBACK" in payer || "CASHBACK" in narration -> txn(Kind.INCOME, category = "Cashback")
                refundWords.any { it in payer } || PayeeGuess.isMerchantLike(payer) -> txn(Kind.REFUND, PayeeType.MERCHANT, "Refund")
                else -> txn(Kind.PERSON_CREDIT, PayeeType.PERSON)
            }

            Template.HDFC_DEPOSIT ->
                if (reversal.containsMatchIn(narration)) txn(Kind.REFUND, PayeeType.MERCHANT, "Refund")
                else txn(Kind.INCOME, category = if ("SALARY" in narration) "Salary" else "Money in", salary = "SALARY" in narration)

            Template.HDFC_IMPS_RECEIVED, Template.DCB_CREDIT ->
                if (reversal.containsMatchIn(narration)) txn(Kind.REFUND, PayeeType.MERCHANT, "Refund")
                else txn(Kind.INCOME, category = "Money in")

            // Other banks (generic rules) and imported statement rows: same decisions as the exact layouts above.
            Template.GENERIC_DEBIT, Template.STATEMENT_DEBIT -> when {
                // Paying a card from net banking ("IB BILLPAY DR-HDFC94-500000XXXXXX4321"): the card's bill.
                // A family member's add-on card on the owner's statement: on the card's bill, but not the owner's own spend.
                chitPayees.any { it in narration.uppercase() || it in upper } -> txn(Kind.SPEND, PayeeType.MERCHANT, Ledger.SAVED_FOR_ME)
                StatementText.ADDON_MARK.uppercase() in narration -> txn(Kind.SPEND, PayeeType.MERCHANT, ADDON_CARD)
                cardBillNarration.containsMatchIn(narration) -> txn(Kind.TRANSFER, category = "Card bill")
                // GST on a remittance or transfer, SMS alert fees, IMPS charges: the bank's own charges.
                bankCharge.containsMatchIn(narration) -> txn(Kind.SPEND, PayeeType.MERCHANT, BANK_CHARGES)
                name.isBlank() -> txn(Kind.SPEND, PayeeType.MERCHANT, if (atm.containsMatchIn(narration)) "Cash" else "Uncategorised")
                atm.containsMatchIn(narration) || upper == "ATM" -> txn(Kind.SPEND, PayeeType.MERCHANT, "Cash")
                profile.isSelfName(name) || profile.isSelfVpa(name) -> txn(Kind.TRANSFER)
                cardBillPayees.any { upper.startsWith(it) } || upper == "ICICI BANK" -> txn(Kind.TRANSFER, category = "Card bill")
                investmentPayees.any { it in upper } -> txn(Kind.INVESTMENT_LUMPSUM, PayeeType.MERCHANT)
                else -> spend(p, receivedAt, payeeRules)
            }

            Template.GENERIC_CARD_SPENT -> spend(p, receivedAt, payeeRules)
            Template.GENERIC_CARD_PAYMENT -> txn(Kind.TRANSFER, category = "Card bill")
            Template.GENERIC_CARD_REFUND -> txn(Kind.REFUND, PayeeType.MERCHANT, "Refund")

            Template.GENERIC_CREDIT, Template.STATEMENT_CREDIT -> when {
                "SALARY" in narration || "SALARY" in upper -> txn(Kind.INCOME, category = "Salary", salary = true)
                reversal.containsMatchIn(narration) -> txn(Kind.REFUND, PayeeType.MERCHANT, "Refund")
                // Money in on a card is never a friend: a bill payment, or a shop's refund (cashback stays a reward).
                p.source.type == SourceType.CARD && "CASHBACK" !in upper && "CASHBACK" !in narration ->
                    if (cardPaymentWords.containsMatchIn(narration) || cardPaymentWords.containsMatchIn(upper) || isExportPlaceholder(name)) txn(Kind.TRANSFER, category = "Card bill")
                    else txn(Kind.REFUND, PayeeType.MERCHANT, "Refund")
                // A row brought back from Spend's own export lost its payer: money in, not a person.
                isExportPlaceholder(name) -> txn(Kind.INCOME, category = "Money in")
                // A company paying in (salary from "ACME INDIA PVT LTD", SBI's "NEFT*bank*ref*ACME"): income, not a refund.
                companyPayer.containsMatchIn(upper) && refundWords.none { it in payer } -> txn(Kind.INCOME, category = "Money in")
                interestWord.containsMatchIn(narration) -> txn(Kind.INCOME, category = "Money in")
                // Dividends and other company payouts (ACH credits): income, never a refund or a friend paying back.
                dividend.containsMatchIn(narration) -> txn(Kind.INCOME, category = "Money in")
                name.isBlank() -> txn(Kind.INCOME, category = "Money in")
                profile.isSelfVpa(name) || profile.isSelfName(name) -> txn(Kind.TRANSFER)
                payeeRules.lookup(name)?.type == PayeeType.MERCHANT -> txn(Kind.REFUND, PayeeType.MERCHANT, "Refund")
                investmentPayees.any { it in payer } -> txn(Kind.INCOME, category = "Money in")
                // Cashback is a reward, not money back for a purchase: it never lowers spend (owner's rule).
                "CASHBACK" in payer || "CASHBACK" in narration -> txn(Kind.INCOME, category = "Cashback")
                refundWords.any { it in payer } || PayeeGuess.isMerchantLike(payer) -> txn(Kind.REFUND, PayeeType.MERCHANT, "Refund")
                // A statement credit with a name could be anything (a salary, a sale): kept out of spend unless it's a person.
                p.template == Template.STATEMENT_CREDIT && PayeeGuess.type(name) != PayeeType.PERSON -> txn(Kind.INCOME, category = "Money in")
                else -> txn(Kind.PERSON_CREDIT, PayeeType.PERSON)
            }

            // Hand-entered cash: the category is stored in the narration.
            Template.MANUAL ->
                txn(Kind.SPEND, PayeeType.MERCHANT, p.narration ?: "Uncategorised")
        }
    }

    private val atm = Regex("\\bATM\\b|WITHDRAWN|CASH WDL", RegexOption.IGNORE_CASE)
    private val interestWord = Regex("\\bINTEREST\\b", RegexOption.IGNORE_CASE)
    private val dividend = Regex("^ACH C-|\\bF?(?:NL|INT|FINAL|INTERIM)?\\s?DIV(?:IDEND)?\\b|FNLDIV|INTDIV|FINL DIV", RegexOption.IGNORE_CASE)
    private val cardBillNarration = Regex("BILLPAY|\\b\\d{4,6}X{4,8}\\d{4}\\b|CREDIT ?CARD|_CC\\b|\\bCC ?PAYMENT|CARD ?BILL", RegexOption.IGNORE_CASE)
    private val bankCharge = Regex("\\b[CSI]GST\\b|ALERTCHG|\\bCHGS?\\b|\\bCHRGS?\\b|CHARGES|^IMPS P2P \\d+#", RegexOption.IGNORE_CASE)

    private val cardPaymentWords = Regex("PAYMENT|\\bPYMT\\b|THANK YOU|BILLPAY|\\bNEFT\\b|\\bIMPS\\b|\\bUPI\\b|AUTOPAY|AUTO DEBIT", RegexOption.IGNORE_CASE)
    private val companyPayer = Regex("PVT\\.?\\s*LTD\\b|PRIVATE\\s*LI|\\bLIMITED\\b|\\bLTD\\b|TECHNOLOG|^NEFT\\*|^INW\\b")

    /** The payee Spend gives a row restored from its own Export CSV without one. */
    const val EXPORT_PLACEHOLDER = "Restored from export"
    fun isExportPlaceholder(name: String): Boolean = name == EXPORT_PLACEHOLDER || name.equals("export", ignoreCase = true)

    /** Fees and taxes the bank takes (GST on a remittance, SMS alert charges): a spend of their own. */
    const val BANK_CHARGES = "Bank charges"
    const val ADDON_CARD = "Add-on card"

    private fun spend(p: ParsedSms, receivedAt: LocalDateTime, rules: PayeeRules): Txn {
        val name = p.counterparty.orEmpty()
        // Spend's own export lost the payee: no rule or keyword can know it ("Restored" is not a store).
        if (isExportPlaceholder(name)) return Txn(p, Kind.SPEND, PayeeType.MERCHANT, "Uncategorised", receivedAt)
        // A retag by the user always wins over the keyword guess ("Lent" makes it a loan, not spend).
        rules.lookup(name)?.let { return Txn(p, kindFor(it.category), it.type, it.category, receivedAt) }
        // Card swipes (credit, or a debit card at a shop) always pay a merchant; UPI can pay either.
        val type = if (p.source.type == SourceType.CARD || p.template == Template.DCB_CARD_SPENT) PayeeType.MERCHANT else PayeeGuess.type(name)
        val category = PayeeGuess.category(name) ?: if (type == PayeeType.PERSON) "People" else "Uncategorised"
        return Txn(p, Kind.SPEND, type, category, receivedAt)
    }

    private fun Kind.defaultCategory(): String = when (this) {
        Kind.SPEND -> "Uncategorised"
        Kind.SUBSCRIPTION -> "Subscriptions"
        Kind.INVESTMENT_SIP, Kind.INVESTMENT_LUMPSUM -> "Investment"
        Kind.TRANSFER -> "Transfer"
        Kind.INCOME -> "Money in"
        Kind.PERSON_CREDIT -> "Paid back"
        Kind.REFUND -> "Refund"
        Kind.LENT -> LENT
        Kind.REPAID -> "Repaid"
    }

    /** The category that turns a payment to a person into a loan they will pay back. */
    const val LENT = "Lent"

    /** Filed by the owner as an investment (stocks, remittance to a broker): counted in the month, not in daily spend. */
    const val INVESTMENT = "Investment"

    /** Filed by the owner as their own money moved (to their other account, a deposit): never spend. */
    const val TRANSFER = "Transfer"

    /** The categories a payment can be filed under that change what kind of money movement it is. */
    val KIND_CATEGORIES = listOf(LENT, INVESTMENT, TRANSFER)

    /** What kind a payment the owner filed under [category] is: a loan, an investment, a transfer, or else a spend. */
    fun kindFor(category: String): Kind = when (category) {
        LENT -> Kind.LENT
        INVESTMENT -> Kind.INVESTMENT_LUMPSUM
        TRANSFER -> Kind.TRANSFER
        else -> Kind.SPEND
    }
}

/** Remembered retags: payee name -> (type, category). */
class PayeeRules(private val rules: Map<String, Rule>) {
    data class Rule(val type: PayeeType, val category: String)

    fun lookup(name: String): Rule? = rules[ruleKey(name)]

    /** These rules plus [defaults] for names that have no rule of their own (the owner's own retags always win). */
    fun withDefaults(defaults: Map<String, Rule>): PayeeRules =
        if (defaults.isEmpty()) this else PayeeRules(defaults.mapKeys { ruleKey(it.key) } + rules)

    companion object {
        val EMPTY = PayeeRules(emptyMap())
        fun of(vararg pairs: Pair<String, Rule>) = PayeeRules(pairs.associate { ruleKey(it.first) to it.second })
    }
}

/** Merchant-or-person guess from the payee name alone, plus a category guess. */
object PayeeGuess {

    private val companyWords = listOf("PVT", "PRIVATE", "LTD", "LIMITED", "TECHNOLOGIES", "TECHNO", "CORP", "CORPORATION", "LLP", "INDIA", "SERVICES", "ENTERPRISES",
        // Shops that name themselves by trade rather than goods.
        "AGENCY", "AGENCIES", "INDUSTRIES", "TRADERS", "TRADING", "CO", "COUNTER", "SHOP", "BANK", "SOLAR", "POWER", "DOTPE",
        // Places and card terminals ("ASHA SWEET CENTER", "ISMDPL 2W POS 1"): no person is called this.
        "CENTER", "CENTRE", "POS", "OUTLET", "EMPORIUM", "DEPOT", "SHOPPE", "GALLERY")

    // keyword -> category; first match wins, so brands come before generic words.
    // Words of 5+ letters match inside a name ("ETERNALLIMITED"); shorter ones must be whole words ("TEA" not "TEAM").
    private fun group(category: String, vararg words: String) = words.map { it to category }

    private val categoryWords: List<Pair<String, String>> =
        // --- food delivery & chains (Zomato's company is now Eternal)
        group("Food", "SWIGGY", "ZOMATO", "ETERNAL", "DOMINO", "DOMINOS", "PIZZA HUT", "PIZZA", "MCDONALD", "KFC", "BURGER KING",
            "SUBWAY", "STARBUCKS", "CHAAYOS", "THIRD WAVE", "BLUE TOKAI", "HALDIRAM", "BEHROUZ", "FAASOS", "BOX8", "EATSURE",
            "REBEL FOODS", "WOW MOMO", "THEOBROMA", "CAFE COFFEE DAY", "CCD", "BASKIN", "KRISPY", "NATURALS ICE", "THICKSHAKE",
            "EATFIT", "LICIOUS", "FRESHMENU", "MAGICPIN", "EAZYDINER", "DINEOUT", "HUNGERBOX", "ISTHARA", "ADYAR ANANDA", "A2B") +
        // --- quick commerce & grocery
        group("Groceries", "BLINKIT", "GROFERS", "ZEPTO", "KIRANAKART", "INSTAMART", "BIGBASKET", "BB DAILY", "DMART", "AVENUE SUPERMARTS",
            "MORE RETAIL", "RELIANCE FRESH", "RELIANCE SMART", "SMART BAZAAR", "JIOMART", "NATURES BASKET", "RATNADEEP", "SPENCERS",
            "STAR BAZAAR", "COUNTRY DELIGHT", "AKSHAYAKALPA", "NANDINI MILK", "NANDINI PARLOUR", "HERITAGE FOODS", "MILKBASKET", "MUNCHMART", "SWISH",
            "SUPERMARKET", "SUPER MARKET", "SUPER MARKE", "SUPERMART", "PROVISION", "KIRANA", "DAIRY", "VEGETABLE", "HOME NEEDS") +
        // --- getting around
        group("Transport", "UBER", "OLA", "RAPIDO", "NAMMA YATRI", "BLUSMART", "BMRCL", "METRO", "BMTC", "IRCTC", "REDBUS", "ABHIBUS",
            "YULU", "BOUNCE", "FASTAG", "PARKING", "TOLL", "BIAL") +
        group("Travel", "INDIGO", "INTERGLOBE", "AIR INDIA", "VISTARA", "AKASA", "SPICEJET", "MAKEMYTRIP", "GOIBIBO", "CLEARTRIP",
            "YATRA", "IXIGO", "AGODA", "BOOKING.COM", "OYO", "AIRBNB", "TREEBO", "FABHOTEL", "ZOSTEL") +
        group("Fuel", "HPCL", "HINDUSTAN PETROLEUM", "IOCL", "INDIAN OIL", "BPCL", "BHARAT PETROLEUM", "SHELL", "NAYARA", "JIO-BP", "JIO BP",
            "FUELS", "FUEL", "PETROL", "PETROLEUM", "FILLING STATION", "SERVICE STATION") +
        // --- health & care
        group("Medical", "LENSKART", "TITAN EYE", "JOHN JACOBS", "VISION EXPRESS", "SPECSMAKERS", "OPTICAL", "OPTICIAN", "EYE CARE",
            "EYE HOSPITAL", "NETRADHAMA", "APOLLO", "MEDPLUS", "NETMEDS", "TATA 1MG", "1MG", "PHARMEASY", "TRUEMEDS", "PHARMACY", "PHARMA",
            "CHEMIST", "DRUG", "HOSPITAL", "NARAYANA HEALTH", "NARAYANA HRUDAYALAYA", "MANIPAL HOSP", "FORTIS HEALTH", "ASTER CMI", "ASTER DM",
            "CLOUDNINE", "MOTHERHOOD HOSP", "SAKRA WORLD", "PRACTO",
            "THYROCARE", "DR LAL", "LAL PATH", "METROPOLIS", "HEALTHIANS", "PATHOLOGY", "LABS", "CLINIC", "DIAGNOSTIC", "DENTAL",
            "MEDICAL", "FERTILITY", "HEALTHCARE", "PHYSIO", "CULTFIT", "CULT.FIT", "CROSSFIT", "FITNESS", "GYM") +
        group("Personal care", "SALON", "SPA", "NATURALS", "TONI&GUY", "BARBER", "GROOMING", "UNISEX", "SKIN", "HAIR") +
        // --- fun & subscriptions
        group("Entertainment", "BOOKMYSHOW", "BOOK MY SHOW", "PVR", "INOX", "CINEPOLIS", "DISTRICT", "PAYTM INSIDER", "HOYOVERSE",
            "STEAM", "PLAYSTATION", "XBOX", "NINTENDO", "EPIC GAMES", "RIOT", "VALVE", "GAMES", "THEATRES", "THEATRE", "THEATER", "CINEMAS",
            "CINEMA", "ENTERTAINMENT", "BIGTREE", "BIG TREE") +
        group("Subscriptions", "NETFLIX", "SPOTIFY", "YOUTUBE", "GOOGLE PLAY", "GOOGLEPLAY", "GOOGLE", "APPLE.COM", "ICLOUD", "PRIME VIDEO",
            "JIOHOTSTAR", "HOTSTAR", "DISNEY", "SONYLIV", "ZEE5", "AHA", "OPENAI", "CHATGPT", "ANTHROPIC", "CLAUDE", "NOTION",
            "MICROSOFT", "ADOBE", "PATREON", "LINKEDIN") +
        // --- bills & home
        group("Bills", "AIRTEL", "JIO", "VODAFONE", "VILPOSTPAID", "BSNL", "ACT FIBERNET", "HATHWAY", "TATA PLAY", "BESCOM", "TANGEDCO",
            "ELECTRICITY", "BWSSB", "WATER", "INDANE", "BHARATGAS", "HP GAS", "GAS", "BROADBAND", "POSTPAID", "RECHARGE", "BBPS") +
        group("Bills & EMI", "INSURANCE", "POLICYBAZAAR", "LIC", "ACKO", "GO DIGIT", "HDFC ERGO", "ICICI LOMBARD", "NIVA BUPA", "EMI", "LOAN") +
        group("Household", "URBANCLAP", "URBAN COMPANY", "HOUSEJOY", "LAUNDRY", "DRY CLEAN", "MAINTENANCE", "SOCIETY", "MYGATE", "NOBROKERHOOD") +
        group("Rent", "NOBROKER", "RENT") +
        group("Education", "UDEMY", "COURSERA", "BYJU", "UNACADEMY", "SCALER", "LEETCODE", "SCHOOL", "COLLEGE", "UNIVERSITY") +
        group("Vehicle", "ROYAL ENFIELD", "AUTO SERVICE", "SERVICE CENTER", "MOTORS", "TYRE", "GARAGE") +
        // --- shopping brands
        group("Shopping", "AMAZON", "FLIPKART", "MYNTRA", "AJIO", "NYKAA", "MEESHO", "TATA CLIQ", "CROMA", "RELIANCE DIGITAL", "VIJAY SALES",
            "DECATHLON", "IKEA", "UNIQLO", "H&M", "ZARA", "WESTSIDE", "PANTALOONS", "LIFESTYLE", "MAX FASHION", "TRENDS", "RARE RABBIT",
            "HOUSE OF RARE", "SNITCH", "BEWAKOOF", "TITAN", "TANISHQ", "APPLE INDIA", "SAMSUNG", "ONEPLUS", "BOAT", "PUMA",
            "NIKE", "ADIDAS", "MIDAS", "DIGITAL", "HENNES", "MALL", "RETAIL", "ELECTRONICS", "COMPUTERS", "JEWELLERS", "JEWELLERY", "AURAGOLD") +
        // --- generic food words last (after brands like OYO / hotels in Travel)
        group("Food", "RESTAURANT", "HOTEL", "DHABA", "BAKERY", "BAKE", "BREAD", "CAFE", "KITCHEN", "FOODS", "FOOD", "SWEETS", "JUICE",
            "FRUIT", "TEA", "COFFEE", "CHAI", "MESS", "CANTEEN", "EATERY", "GRILL", "BISTRO", "BREW", "BAR", "PUB", "MOMO", "MOMOS",
            "DOSA", "TIFFIN", "BHAVAN", "DARSHINI", "BIRYANI", "BBQ", "BARBEQUE", "PALACE", "SZECHUAN", "DRAGON", "CHINESE",
            "PIZZERIA", "BURGER", "SHAKE", "ICE CREAM", "CREAMERY", "CATERING", "CATERERS", "CATRING", "BHAWAN",
            // "SWEET" alone is also a name (Sweety): only with the shop word.
            "SWEET CENTER", "SWEET CENTRE", "SWEET STALL", "SWEET SHOP", "SWEET HOUSE") +
        group("Groceries", "STORES", "STORE", "MART", "SUPER", "FRESH")

    private val honorific = Regex("^(MR|MRS|MS|DR|SMT|SHRI)\\.?\\s", RegexOption.IGNORE_CASE)

    // Short words must be whole words ("TEA" must not match "TEAM"); long words may sit inside a name
    // ("FUELS" in "VRIDDHIIFUELS"); "MART" also matches as a suffix ("DMART", "MUNCHMART").
    private val categoryMatchers: List<Pair<Regex, String>> = categoryWords.map { (word, cat) ->
        val w = Regex.escape(word)
        val pattern = when {
            word == "MART" -> "MART\\b"
            word.length >= 5 -> w
            else -> "\\b$w\\b"
        }
        Regex(pattern) to cat
    }

    // Whole payee names that are brands but too short to match as words.
    private val exactNames = mapOf("VI" to "Bills", "A2B" to "Food")

    fun category(name: String): String? {
        val upper = name.uppercase()
        exactNames[upper.trim()]?.let { return it }
        categoryMatchers.firstOrNull { (re, _) -> re.containsMatchIn(upper) }?.let { return it.second }
        val tail = cutTail(upper) ?: return null
        return categoryWords.firstOrNull { (word, _) -> completes(tail, word) }?.second
    }

    // Banks cut payee names at about 15 letters ("ZEESHAN RESTAURA", "SRI SAKTHI AGENC", "CHALLENGER COMPU"). In a name
    // that long, a last word of 4+ letters that starts a known single-word keyword counts as that keyword.
    private fun cutTail(upper: String): String? {
        if (upper.trim().length < 14) return null
        val last = upper.trim().split(Regex("[\\s.]+")).lastOrNull { it.isNotBlank() } ?: return null
        return last.takeIf { it.length >= 4 && it.all(Char::isLetter) }
    }

    private fun completes(tail: String, word: String) = ' ' !in word && word.length > tail.length && word.startsWith(tail)

    fun type(name: String): PayeeType {
        val upper = name.uppercase().trim()
        if (honorific.containsMatchIn(upper)) return PayeeType.PERSON
        // Default (user decision): anything not recognisably a business is treated as a person until retagged.
        return if (isMerchantLike(upper)) PayeeType.MERCHANT else PayeeType.PERSON
    }

    // Truncated company suffixes as banks print them: "Pte.L", "PVT L", "Limi", "PRI".
    private val companyPrefixes = listOf("PTE", "PVT", "LTD", "LIMI", "PRIV", "INC", "LLC", "LLP", "CORP", "TECHNOLOG")

    /** Business, brand or merchant UPI handle (as opposed to a person's name). */
    fun isMerchantLike(name: String): Boolean {
        val upper = name.uppercase().trim()
        if (upper.isEmpty() || honorific.containsMatchIn(upper)) return false
        // Bank SMS that print a link or an unfilled template ("{PAYEENAME}") instead of a name are not a person.
        if (upper.startsWith("HTTP") || '{' in upper) return true
        if (category(upper) != null) return true
        // Long company words inside a run-together name ("INDIANCLEARINGCORPORATION").
        if (companyWords.any { it.length >= 8 && it in upper }) return true
        cutTail(upper)?.let { tail -> if (companyWords.any { completes(tail, it) }) return true }
        if (upper.startsWith("THE ") || " & " in upper) return true
        val words = upper.split(Regex("[\\s.]+")).filter { it.isNotBlank() }
        if (words.any { w -> w in companyWords || companyPrefixes.any { w.startsWith(it) } }) return true
        return false
    }
}
