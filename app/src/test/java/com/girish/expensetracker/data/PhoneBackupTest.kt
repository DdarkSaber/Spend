package com.girish.expensetracker.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneBackupTest {

    private val c = ApplicationProvider.getApplicationContext<Context>()
    private val store = Store(c)
    private val copy get() = PhoneBackup.file(c)

    private fun reinstalled(): Store { store.close(); c.deleteDatabase("spend.db"); return Store(c) }

    @Test fun aReinstalledAppGetsItsDataBack() {
        store.insertSms("AD-BANKXX", "a message", 1_000L)
        store.setSetting("k", "v")
        PhoneBackup.runIfDue(c, store)
        assertEquals(Backup.Lock.KEY, Backup.lockOf(copy.readBytes()))
        val fresh = reinstalled()
        PhoneBackup.bringBack(c, fresh)
        assertEquals(PhoneBackup.Back.RESTORED, PhoneBackup.back)
        assertEquals(1L, fresh.smsCount())
        assertEquals("v", fresh.setting("k"))
    }

    @Test fun anEmptyAppNeverReplacesOrMakesACopy() {
        PhoneBackup.runIfDue(c, store)
        assertFalse(copy.exists())
        copy.parentFile!!.mkdirs()
        copy.writeText("yesterday")
        copy.setLastModified(1_000L)
        PhoneBackup.runIfDue(c, store)
        assertEquals("yesterday", copy.readText())
    }

    @Test fun anAppWithDataIsNeverReplacedByTheCopy() {
        store.insertSms("AD-BANKXX", "old", 1_000L)
        PhoneBackup.runIfDue(c, store)
        store.insertSms("AD-BANKXX", "new", 2_000L)
        PhoneBackup.bringBack(c, store)
        assertEquals(2L, store.smsCount())
    }

    @Test fun aCopyThatCantBeOpenedIsKept() {
        store.insertSms("AD-BANKXX", "a message", 1_000L)
        PhoneBackup.runIfDue(c, store)
        val bytes = copy.readBytes()
        File(c.filesDir, "backup_key").deleteRecursively()
        val fresh = reinstalled()
        PhoneBackup.bringBack(c, fresh)
        assertEquals(PhoneBackup.Back.UNREADABLE, PhoneBackup.back)
        fresh.insertSms("AD-BANKXX", "later", 2_000L)
        PhoneBackup.runIfDue(c, fresh)
        assertTrue(copy.parentFile!!.listFiles()!!.any { it.name.startsWith("unopened-") && it.readBytes().contentEquals(bytes) })
    }

    @Test fun turningItOffRemovesTheCopy() {
        store.insertSms("AD-BANKXX", "a message", 1_000L)
        PhoneBackup.setOn(c, store, true)
        assertTrue(copy.exists())
        PhoneBackup.collected(c)
        assertTrue(PhoneBackup.fresh(c))
        PhoneBackup.setOn(c, store, false)
        PhoneBackup.runIfDue(c, store)
        assertFalse(copy.exists())
        assertFalse(PhoneBackup.state(c).let { it.on || it.collected > 0 })
    }
}
