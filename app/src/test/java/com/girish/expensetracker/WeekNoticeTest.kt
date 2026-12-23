package com.girish.expensetracker

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.girish.expensetracker.notify.Digest
import com.girish.expensetracker.notify.Notifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WeekNoticeTest {

    private val c = ApplicationProvider.getApplicationContext<Context>()
    private val alarms = shadowOf(c.getSystemService(AlarmManager::class.java))
    private fun next() = Instant.ofEpochMilli(alarms.scheduledAlarms.single().triggerAtMs).atZone(ZoneId.systemDefault())

    @Test fun wakesOnSundayOnlyUnlessTheEveningSummaryIsOn() {
        assertTrue("on by default", Digest.weekEnabled(c))
        Digest.schedule(c)
        assertEquals(DayOfWeek.SUNDAY, next().dayOfWeek)
        assertEquals(21, next().hour)
        Digest.setEnabled(c, true)
        assertTrue("tonight or tomorrow", next().toInstant() <= Instant.now().plusSeconds(25 * 3600))
        Digest.setEnabled(c, false)
        assertEquals(DayOfWeek.SUNDAY, next().dayOfWeek)
        Digest.setWeekEnabled(c, false)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun aWeekWithNothingSpentSaysNothing() {
        Digest.postWeek(c)
        assertEquals(0, shadowOf(c.getSystemService(NotificationManager::class.java)).size())
    }

    @Test fun saysTheWeekAndOpensIt() {
        (c as SpendApp).repo.store.addManual(java.time.LocalDate.now(), 450_00, "Tea", "Food")
        Digest.postWeek(c)
        val n = shadowOf(c.getSystemService(NotificationManager::class.java)).allNotifications.single()
        assertEquals("Your week ₹450", n.extras.getString(android.app.Notification.EXTRA_TITLE))
        assertTrue(shadowOf(n.contentIntent).savedIntent.getBooleanExtra(Digest.EXTRA_WEEK, false))
    }

    @Test fun aNewUsersNotificationHasNoSecondLine() {
        Notifier.refresh(c)
        val n = shadowOf(c.getSystemService(NotificationManager::class.java)).getNotification(Notifier.ID)
        assertFalse(n.extras.containsKey(android.app.Notification.EXTRA_BIG_TEXT))
    }
}
