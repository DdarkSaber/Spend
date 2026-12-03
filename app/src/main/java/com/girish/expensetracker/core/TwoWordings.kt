package com.girish.expensetracker.core

/**
 * Dedupe level 1b: some banks send two differently worded alerts for one payment on the same channel (DCB's "Bank
 * Alert - A/c no. *1234 is debited by INR 500" and "Dear Customer, Your Account XX1234 has been debited"). Level 1
 * only joins known layout families, and level 2 only joins different channels, so both copies used to count.
 *
 * Two alerts are one payment when they share the channel kind, account or card, direction, amount and day (alerts
 * that carry a real time must also be within [TIMED_MINUTES]), are worded differently, and at least one of them
 * names nobody: the copy that names the payee is kept. Two alerts that both name someone, or are worded alike, are
 * two payments (two metro taps). O(n) with a hash map.
 */
object TwoWordings {

    const val TIMED_MINUTES = 30L

    private val digits = Regex("\\d")
    private val spaces = Regex("\\s+")

    /** The wording without its numbers: two alerts of one layout share it. */
    fun shape(body: String): String = body.lowercase().replace(digits, "#").replace(spaces, " ").trim().take(24)

    private fun timed(channel: String) = channel == "sms" || channel.startsWith("notif:")

    private data class Key(val channelKind: String, val bank: String, val last4: String, val direction: Direction, val amount: Long, val day: java.time.LocalDate)

    fun <T> apply(items: List<T>, txn: (T) -> Txn, channel: (T) -> String, body: (T) -> String): List<T> {
        val dropped = BooleanArray(items.size)
        val byKey = HashMap<Key, MutableList<Int>>()
        items.forEachIndexed { i, item ->
            val t = txn(item)
            val ch = channel(item)
            val s = t.parsed.source
            if (s.bank == "CASH" || ch == "stmt" || ch == "cash") return@forEachIndexed
            val kind = if (timed(ch)) "timed" else ch.substringBefore(':')
            val key = Key(kind, s.bank, s.last4, t.parsed.direction, t.amountPaise, t.day)
            val list = byKey.getOrPut(key) { mutableListOf() }
            val shape = shape(body(item))
            val named = !t.parsed.counterparty.isNullOrBlank()
            val other = list.firstOrNull { j ->
                val o = txn(items[j])
                !dropped[j] && shape(body(items[j])) != shape &&
                    (!named || o.parsed.counterparty.isNullOrBlank()) &&
                    (!timed(ch) || kotlin.math.abs(java.time.Duration.between(o.receivedAt, t.receivedAt).toMinutes()) <= TIMED_MINUTES)
            }
            if (other == null) { list += i; return@forEachIndexed }
            // Keep the copy that names the payee; with neither named, the earlier one.
            if (named && txn(items[other]).parsed.counterparty.isNullOrBlank()) {
                dropped[other] = true; list.remove(other); list += i
            } else dropped[i] = true
        }
        return items.filterIndexed { i, _ -> !dropped[i] }
    }
}
