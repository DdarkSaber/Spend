package com.girish.expensetracker.data

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupTest {

    private val store = Store(ApplicationProvider.getApplicationContext())
    private val pw = "made-up-pass".toCharArray()

    private fun backup() = ByteArrayOutputStream().also { Backup.write(store, pw, it) }.toByteArray()

    @Test fun comesBackWithTheRightPasswordOnly() {
        store.setSetting("k", "before")
        val file = backup()
        store.setSetting("k", "after")
        assertThrows(Backup.WrongPassword::class.java) { Backup.read(store, "another-pass".toCharArray(), ByteArrayInputStream(file)) }
        assertEquals("a wrong password changes nothing", "after", store.setting("k"))
        Backup.read(store, pw, ByteArrayInputStream(file))
        assertEquals("before", store.setting("k"))
    }

    @Test fun aChangedOrForeignFileIsRefused() {
        store.setSetting("k", "secret-value")
        val file = backup()
        assertFalse("nothing readable in the file", String(file, Charsets.ISO_8859_1).contains("secret-value"))
        file[file.size - 20] = (file[file.size - 20] + 1).toByte()
        assertThrows(Backup.WrongPassword::class.java) { Backup.read(store, pw, ByteArrayInputStream(file)) }
        assertThrows(Backup.WrongPassword::class.java) { Backup.read(store, pw, ByteArrayInputStream("not a backup".toByteArray())) }
    }

    /** Backups made by 2.1 and older (SPENDBK1, 210k rounds) must keep opening. */
    @Test fun olderBackupsStillOpen() {
        store.setSetting("k", "old")
        val plain = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(store.dump().toString().toByteArray()) } }.toByteArray()
        val salt = ByteArray(16) { it.toByte() }
        val iv = ByteArray(12) { it.toByte() }
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pw, salt, 210_000, 256)).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }
        store.setSetting("k", "new")
        Backup.read(store, pw, ByteArrayInputStream("SPENDBK1".toByteArray() + salt + iv + cipher.doFinal(plain)))
        assertEquals("old", store.setting("k"))
    }
}
