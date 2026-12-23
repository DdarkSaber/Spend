package com.girish.expensetracker.notify

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.girish.expensetracker.R
import com.girish.expensetracker.SpendApp
import com.girish.expensetracker.ui.MainActivity
import com.girish.expensetracker.ui.count
import com.girish.expensetracker.ui.plainRupees
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.concurrent.thread

/**
 * Opt-in evening summary at 9 pm: today's spend, how many payments, the biggest category, and the month so far.
 * One inexact alarm a day, only while the digest is switched on.
 */
class DigestReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        thread(name = "digest") {
            try {
                val sunday = java.time.LocalDate.now().dayOfWeek == java.time.DayOfWeek.SUNDAY
                // One notification an evening: on Sunday the week's says today's spend too.
                runCatching { if (sunday && Digest.weekEnabled(context)) Digest.postWeek(context) else if (Digest.enabled(context)) Digest.post(context) }
            } finally {
                Digest.schedule(context)
                pending.finish()
            }
        }
    }
}

object Digest {

    private const val PREFS = "ui"
    private const val KEY = "digest"
    private const val KEY_WEEK = "week_recap"
    const val EXTRA_WEEK = "week"
    private const val CHANNEL = "digest"
    private const val ID = 3

    fun enabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
        reschedule(context)
    }

    /** Sunday's recap; on unless switched off. */
    fun weekEnabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_WEEK, true)

    fun setWeekEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_WEEK, on).apply()
        reschedule(context)
    }

    private fun reschedule(context: Context) {
        if (enabled(context) || weekEnabled(context)) schedule(context) else context.getSystemService(AlarmManager::class.java).cancel(intent(context))
    }

    private fun intent(context: Context) = PendingIntent.getBroadcast(
        context, 3, Intent(context, DigestReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Next 9 pm; inexact, so Android can batch it with other wake-ups. */
    fun schedule(context: Context) {
        if (!enabled(context) && !weekEnabled(context)) return
        val zone = ZoneId.systemDefault()
        var at = ZonedDateTime.now(zone).with(LocalTime.of(21, 0))
        if (!at.isAfter(ZonedDateTime.now(zone))) at = at.plusDays(1)
        // Only the recap is on: no need to wake up on other evenings.
        if (!enabled(context)) at = at.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY))
        context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC, at.toInstant().toEpochMilli(), intent(context))
    }

    fun post(context: Context) {
        val snap = (context.applicationContext as SpendApp).repo.snapshot(days = 40)
        val today = snap.rows.filter { it.txn.day == snap.today && com.girish.expensetracker.core.SpendView.mine(it.txn) > 0 }
        val top = today.groupBy { it.txn.category }.mapValues { (_, r) -> r.sumOf { com.girish.expensetracker.core.SpendView.mine(it.txn) } }.maxByOrNull { it.value }
        val title = if (today.isEmpty()) "No spending today" else "Today ${plainRupees(snap.todayTotal)} · ${count(today.size, "payment")}"
        val budget = snap.budgets.firstOrNull { it.category == null }?.let { " · ${(it.share * 100).toInt()}% of budget" }.orEmpty()
        val text = listOfNotNull(top?.let { "Most on ${it.key} ${plainRupees(it.value)}" }, "Month ${plainRupees(snap.monthTotal)}$budget").joinToString(" · ")

        show(context, title, text, Intent(context, MainActivity::class.java), 4)
    }

    /** "Your week ₹8,450", with last week beside it; opens the recap. Quiet weeks with no payments say nothing. */
    fun postWeek(context: Context) {
        val snap = (context.applicationContext as SpendApp).repo.snapshot()
        val w = com.girish.expensetracker.core.WeekRecaps.of(snap.txns, com.girish.expensetracker.core.WeekRecaps.monday(snap.today), snap.today, snap.fixedCosts)
        if (w.total <= 0) return
        val vs = w.before?.takeIf { it != w.total }?.let { "${plainRupees(kotlin.math.abs(w.total - it))} ${if (w.total < it) "less" else "more"} than last week" }
        val top = w.byCategory.firstOrNull()?.let { "Most on ${it.first} ${plainRupees(it.second)}" }
        val text = listOfNotNull(vs, top, "Today ${plainRupees(snap.todayTotal)}").joinToString(" · ")
        show(context, "Your week ${plainRupees(w.total)}", text, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_WEEK, true), 5)
    }

    private fun show(context: Context, title: String, text: String, target: Intent, request: Int) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Evening summary", NotificationManager.IMPORTANCE_LOW).apply { description = "Today's spend at 9 pm" })
        }
        if (!nm.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(context, request, target, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(
            ID,
            Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_spend).setContentTitle(title).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build(),
        )
    }
}
