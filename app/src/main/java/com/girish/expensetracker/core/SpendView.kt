package com.girish.expensetracker.core

/**
 * How spending is looked at on "Your year", a category's page and Family: the owner's own spend and money for family
 * kept apart, each split into a few plain lines. Pure: works on transactions and their tags only.
 */
object SpendView {

    /** Money for family that the owner counts as spend (the older "Family" purposes stay out of own spend). */
    const val FOR_FAMILY = "For family"
    const val OTHERS = "Others"
    const val HOME = "Home"
    const val JEWELLERY_LINE = "Jewellery"

    fun isFamily(t: Txn): Boolean = t.category == FOR_FAMILY || Ledger.isFamily(t)

    /**
     * The owner's own spend, without anything for family. Every comparison, average and forecast uses this: money sent
     * home or a gift is still counted in the totals, but it says nothing about spending more or less than before.
     */
    fun mine(t: Txn): Long = if (isFamily(t)) 0 else Ledger.ownAmount(t)

    /** What went to family; money they keep for the owner is savings, so it stays out. */
    fun family(t: Txn): Long = if (isFamily(t) && t.category != Ledger.SAVED_FOR_ME) t.ownPaise else 0

    /** Where a family payment belongs: whose block, and the line inside it. */
    data class Place(val group: String, val line: String)

    /** People who get a block of their own when a tag names them; parents and the house itself are Home. */
    private val people = listOf("brother", "sister", "wife", "husband", "son", "daughter", "partner", "kids")
    private val parents = setOf("mom", "dad", "mother", "father", "mum", "amma", "appa", "parents")

    /** Read from the tag's words ("family-jewellery", "brother-card"), else from an older Family purpose. */
    fun place(t: Txn, tag: String?): Place {
        val words = tag.orEmpty().lowercase().split('-', ' ', '_').filter { it.isNotEmpty() }
        val card = "card" in words
        // Someone outside the usual list: "for-<name>", then what it was for.
        if (words.size >= 2 && words[0] == "for") return Place(words[1].replaceFirstChar(Char::uppercase), when (val what = words.drop(2).joinToString("-")) {
            "" -> "Sent"
            "gift" -> "Gifts"
            else -> tagLabel(what)
        })
        people.firstOrNull { it in words }?.let { who ->
            val rest = words.filter { it != who && it != "family" && it != "for" }
            return Place(who.replaceFirstChar(Char::uppercase), when {
                card -> "Card"
                "college" in words -> "College"
                rest.isEmpty() -> "Sent"
                words.takeLast(2) == listOf("for", who) -> "Gifts"
                else -> tagLabel(rest.joinToString("-"))
            })
        }
        return Place(HOME, when {
            words.any { it.startsWith("jewel") || it == "gold" } -> JEWELLERY_LINE
            card || t.category == "Add-on card" -> "Shopping card"
            words.any { it in parents } -> "Sent home"
            "home" in words -> "Home things"
            t.category.startsWith("Family ·") -> t.category.substringAfter("· ")
            words.isEmpty() || words == listOf("family") -> "Sent home"
            else -> tagLabel(words.filter { it != "family" }.joinToString("-"))
        })
    }

    /** Offered in "Who is it for?" before anyone has been used; any other name can be typed. */
    val usualPeople = listOf("Brother", "Sister", "Wife", "Husband", "Son", "Daughter")
    val homeLines = listOf("Sent home", "Home things", JEWELLERY_LINE, "Card")
    val personLines = listOf("Sent", "Card", "College", "Gifts")

    /** The tag that files a family payment under [who] and [what]; [place] reads it back. */
    fun familyTag(who: String, what: String?): String {
        if (who == HOME) return when (what) {
            "Home things" -> "family-home"
            JEWELLERY_LINE -> "family-jewellery"
            "Card", "Shopping card" -> "parents-card"
            else -> "family-parents"
        }
        val name = who.lowercase().filter { !it.isWhitespace() && it != '-' && it != '_' }
        if (name !in people) return "for-$name" + when (what) { null, "Sent" -> ""; "Gifts" -> "-gift"; else -> "-" + what.lowercase().replace(' ', '-') }
        return when (what) {
            null, "Sent" -> "family-$name"
            "Gifts" -> "gift-for-$name"
            else -> "$name-" + what.lowercase().replace(' ', '-')
        }
    }

    /** The order inside Family is fixed, so it never reads as who cost the most. */
    private val lineOrder = listOf("Sent home", "College", "Sent", "Home things", "Shopping card", "Card", "Gifts", JEWELLERY_LINE)
    val groups: Comparator<String> = compareBy({ if (it == HOME) 0 else 1 }, { it })
    val lines: Comparator<String> = compareBy({ lineOrder.indexOf(it).let { i -> if (i < 0) 99 else i } }, { it })

    /** A tag in plain words: "food-delivery" reads "Food delivery". */
    fun tagLabel(tag: String?): String = tag?.trim()?.replace('-', ' ')?.replaceFirstChar(Char::uppercase)?.ifEmpty { null } ?: "No tag"

    /**
     * The biggest [keep] parts and one "Others" that brings the list to [total]: paybacks and small parts sit in it, so
     * the lines always add up to the big number above them.
     */
    fun top(parts: Map<String, Long>, total: Long, keep: Int = 5): List<Pair<String, Long>> {
        val shown = parts.filter { it.value > 0 && it.key != OTHERS }.toList().sortedByDescending { it.second }
        val head = if (shown.size == keep + 1 && shown.sumOf { it.second } == total) shown else shown.take(keep)
        val rest = total - head.sumOf { it.second }
        return if (rest != 0L) head + (OTHERS to rest) else head
    }
}
