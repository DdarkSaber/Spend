package com.girish.expensetracker.core

/**
 * "Settle up": friends split a trip in GPay or Splitwise, where everyone adds what they paid. Spend only sees the
 * owner's own payments, so its balance says a friend owes money when their side of the trip already covered it.
 * From the balance here and how things ended there, this works out what the friends paid for the owner. Adding that as
 * "They paid for me" makes both sides cancel, and the owner's spend holds their real share of the trip.
 */
object SettleUp {

    /** One friend's balance in Spend: positive when they owe the owner, negative when the owner owes them. */
    data class Friend(val name: String, val label: String?, val netPaise: Long)

    /** How it ended with one friend, in the other app. */
    sealed interface End {
        /** Nothing left to pay either way. */
        data object Square : End
        /** The owner's transfer that closed it, already in Spend; [uncountedPaise]: the part that settled nothing here yet. */
        data class Paid(val uncountedPaise: Long) : End
        /** The friend's transfer that closed it, already in Spend (it has already lowered their balance). */
        data object GotPaid : End
        /** Still to be paid by the owner. */
        data class ToPay(val paise: Long) : End
        /** Still to come from the friend. */
        data class ToGet(val paise: Long) : End
    }

    data class Part(val name: String, val label: String?, val paise: Long)

    sealed interface Result {
        /** What each friend paid for the owner that Spend never saw. */
        data class Add(val parts: List<Part>) : Result { val totalPaise: Long get() = parts.sumOf { it.paise } }
        /** Both sides already agree. */
        data object Agrees : Result
        /** The friend owes more than Spend knows: some of the owner's payments aren't split yet. */
        data class MissingSplits(val name: String, val paise: Long) : Result
    }

    /** [closing] is the friend the final transfer is with; the others end square. */
    fun work(friends: List<Friend>, closing: Int, end: End): Result {
        val parts = friends.mapIndexed { i, f ->
            val paise = f.netPaise + if (i != closing) 0 else when (end) {
                End.Square, End.GotPaid -> 0
                is End.Paid -> end.uncountedPaise
                is End.ToPay -> end.paise
                is End.ToGet -> -end.paise
            }
            Part(f.name, f.label, paise)
        }
        parts.firstOrNull { it.paise < 0 }?.let { return Result.MissingSplits(it.name, -it.paise) }
        return parts.filter { it.paise > 0 }.let { if (it.isEmpty()) Result.Agrees else Result.Add(it) }
    }
}
