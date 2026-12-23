package com.girish.expensetracker.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.LocalDate
import java.time.ZoneId
import kotlin.concurrent.thread

/** Resets "Today" just after midnight (and rolls the month on salary day) without any background polling. */
class MidnightReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        thread(name = "midnight") {
            try {
                // Bank SMS the receiver missed (the phone stopped it) are read now.
                runCatching { com.girish.expensetracker.sms.Importer.catchUp(context) }
                // Each step on its own: a failure in one must not stop the backup or tomorrow's alarm.
                runCatching { Notifier.refresh(context) }
                // Nightly encrypted backup (for the phone's Google backup, and the owner's file if one is set), riding on this same wake-up.
                runCatching { com.girish.expensetracker.data.AutoBackup.runIfDue(context, (context.applicationContext as com.girish.expensetracker.SpendApp).repo.store) }
            } finally {
                schedule(context)
                pending.finish()
            }
        }
    }

    companion object {
        fun schedule(context: Context) {
            val zone = ZoneId.systemDefault()
            // One minute past midnight; inexact is fine (a few minutes late at most) and needs no exact-alarm permission.
            val at = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).plusMinutes(1).toInstant().toEpochMilli()
            val pi = PendingIntent.getBroadcast(
                context, 0, Intent(context, MidnightReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC, at, pi)
        }
    }
}
