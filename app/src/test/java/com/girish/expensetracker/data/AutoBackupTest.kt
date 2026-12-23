package com.girish.expensetracker.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.SecureRandom

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoBackupTest {

    private val c = ApplicationProvider.getApplicationContext<Context>()
    private val store = Store(c)
    private val file = File(c.cacheDir, "auto.spendbackup").apply { delete() }

    private fun forgetKeys() { File(c.filesDir, "backup_key").deleteRecursively() }

    @Test fun codeGivesTheSameKeyBack() {
        repeat(300) {
            val secret = ByteArray(16).also(SecureRandom()::nextBytes).also { b -> if (it % 3 == 0) b[0] = 0 }
            val code = BackupKey.code(secret)
            assertEquals(39, code.length)
            assertArrayEquals(secret, BackupKey.fromCode(code.lowercase().replace('-', ' ')))
        }
        assertArrayEquals(ByteArray(16), BackupKey.fromCode(BackupKey.code(ByteArray(16))))
    }

    @Test fun aMistypedCodeIsNoticed() {
        val code = BackupKey.code(ByteArray(16) { (it * 7).toByte() })
        for (i in code.indices) if (code[i] != '-') {
            val wrong = code.replaceRange(i, i + 1, if (code[i] == 'A') "B" else "A")
            assertNull(wrong, BackupKey.fromCode(wrong))
        }
        assertNull(BackupKey.fromCode(code.dropLast(1)))
        assertNull(BackupKey.fromCode(""))
    }

    @Test fun opensWithItsKeyOnlyAndRefusesAChangedFile() {
        val secret = BackupKey.current(c)
        store.setSetting("k", "secret-value")
        val b = Backup.writeWithKey(store, secret)
        assertEquals(Backup.Lock.KEY, Backup.lockOf(b))
        assertFalse(String(b, Charsets.ISO_8859_1).contains("secret-value"))
        store.setSetting("k", "after")
        assertThrows(Backup.WrongPassword::class.java) { Backup.readWithKey(store, ByteArray(16), b) }
        for (at in listOf(10, 20, b.size - 5)) {
            val bad = b.copyOf().also { it[at] = (it[at] + 1).toByte() }
            assertThrows(Backup.WrongPassword::class.java) { Backup.readWithKey(store, secret, bad) }
        }
        assertEquals("a refused file changes nothing", "after", store.setting("k"))
        Backup.readWithKey(store, secret, b)
        assertEquals("secret-value", store.setting("k"))
    }

    @Test fun anOlderKeyStillOpensItsBackups() {
        val old = BackupKey.current(c)
        val b = Backup.writeWithKey(store, old)
        val typed = ByteArray(16) { 9 }
        BackupKey.adopt(c, typed)
        assertArrayEquals(typed, BackupKey.current(c))
        assertArrayEquals(old, BackupKey.find(c, Backup.keyId(b)))
        forgetKeys()
        assertNull("a new phone without the key has to ask", BackupKey.find(c, Backup.keyId(b)))
        assertNotEquals(BackupKey.code(old), BackupKey.code(BackupKey.current(c)))
    }

    @Test fun aNewInstallNeverWritesOverABackup() {
        file.writeBytes(Backup.writeWithKey(store, BackupKey.current(c)))
        val before = file.readBytes()
        val r = AutoBackup.enable(c, store, Uri.fromFile(file))
        assertTrue(r.exceptionOrNull() is AutoBackup.HoldsBackup)
        assertArrayEquals(before, file.readBytes())
        assertFalse(AutoBackup.state(c).on)
    }

    @Test fun aFailedMoveKeepsTheOldBackupRunning() {
        val p = c.getSharedPreferences("autobackup", Context.MODE_PRIVATE)
        p.edit().putString("uri", "content://com.android.providers.downloads.documents/document/1").putString("pw", "sealed").putLong("last", 5L).commit()
        assertTrue(AutoBackup.enable(c, store, Uri.parse("content://nobody.at.home/document/1")).isFailure)
        assertTrue(AutoBackup.state(c).let { it.on && it.password && it.lastMillis == 5L })
        assertTrue("Downloads is lost with the phone", AutoBackup.place(c)!!.onPhone)
        p.edit().putString("uri", "content://com.google.android.apps.docs.storage/document/1").commit()
        assertEquals(AutoBackup.Place("Google Drive", false), AutoBackup.place(c))
    }

    @Test fun aFailedNightKeepsTheLastGoodDateAndTriesAgain() {
        val p = c.getSharedPreferences("autobackup", Context.MODE_PRIVATE)
        val twoDays = System.currentTimeMillis() - 2 * 86_400_000L
        p.edit().putString("uri", "file:///nowhere/at/all").putLong("last", twoDays).commit()
        AutoBackup.runIfDue(c, store)
        assertEquals(twoDays, AutoBackup.state(c).lastMillis)
        assertNotNull(AutoBackup.state(c).lastError)
        assertNull("two days is not worth a warning yet", AutoBackup.warning(c))
        p.edit().putLong("last", twoDays - 2 * 86_400_000L).commit()
        assertNotNull(AutoBackup.warning(c))
        p.edit().putString("uri", Uri.fromFile(file).toString()).commit()
        AutoBackup.runIfDue(c, store)
        assertNull(AutoBackup.state(c).lastError)
        assertNull(AutoBackup.warning(c))
        assertEquals(Backup.Lock.KEY, Backup.lockOf(file.readBytes()))
    }
}
