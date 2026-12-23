package com.girish.expensetracker.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The optional extra to [PhoneBackup]: a nightly encrypted backup to a file the owner picked once (Google Drive, OneDrive, or the phone). The app still has
 * no internet permission: it writes through Android's document provider and the Drive app uploads. Locked with the
 * app's own key ([BackupKey]). Backups set up in 2.1 or older keep their password, which is stored encrypted by a key
 * in the Android Keystore, until it is stopped and set up again.
 */
object AutoBackup {

    private const val PREFS = "autobackup"
    private const val ALIAS = "spend_auto_backup"
    /** Just under a day, as the midnight alarm can be a little early or late. */
    private const val NIGHT = 20L * 60 * 60 * 1000

    /** [password]: still locked with a typed password. [codeSaved]: the owner said the recovery code is written down. */
    data class State(val on: Boolean, val lastMillis: Long, val lastError: String?, val password: Boolean = false, val codeSaved: Boolean = false)

    /** The picked file holds a backup already: writing would lose it. */
    class HoldsBackup : Exception("That file is already a Spend backup. Restore it, or pick a new name.")

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun state(c: Context) = prefs(c).let { State(it.getString("uri", null) != null, it.getLong("last", 0L), it.getString("error", null), it.getString("pw", null) != null, it.getBoolean("codeSaved", false)) }

    /** Where the backup file is. [onPhone]: in the phone's own storage, so it is lost with the phone. */
    data class Place(val name: String, val onPhone: Boolean)

    fun place(c: Context): Place? {
        val uri = prefs(c).getString("uri", null)?.let(Uri::parse) ?: return null
        val a = uri.authority.orEmpty()
        return when {
            uri.scheme == "file" || a.startsWith("com.android.providers.") || a == "com.android.externalstorage.documents" -> Place("this phone", true)
            a.startsWith("com.google.android.apps.docs") -> Place("Google Drive", false)
            a.startsWith("com.microsoft.skydrive") -> Place("OneDrive", false)
            else -> Place(runCatching { c.packageManager.resolveContentProvider(a, 0)!!.loadLabel(c.packageManager).toString() }.getOrDefault("another app"), false)
        }
    }

    /**
     * Back up to the new file right away and, only if that worked, remember it for every night. Also used to move the
     * backup: the old place and its password stay in use when the new one can't be written.
     */
    fun enable(c: Context, store: Store, uri: Uri): Result<Unit> = runCatching {
        // A new, empty install must never replace a good backup.
        val head = runCatching { c.contentResolver.openInputStream(uri)?.use { i -> ByteArray(64).let { b -> b.copyOf(i.read(b).coerceAtLeast(0)) } } }.getOrNull()
        if (head != null && Backup.lockOf(head) != Backup.Lock.NOT_A_BACKUP) throw HoldsBackup()
        val p = prefs(c)
        val old = listOf("uri", "pw", "error").associateWith { p.getString(it, null) }
        val last = p.getLong("last", 0L)
        try {
            remember(c, uri)
            write(c, store, uri)
        } catch (e: Exception) {
            p.edit().apply { old.forEach { (k, v) -> putString(k, v) } }.putLong("last", last).apply()
            release(c, uri)
            throw e
        }
        old["uri"]?.let(Uri::parse)?.takeIf { it != uri }?.let { release(c, it) }
    }

    /** After a restore: carry on in the same file, as the app now holds what is in it. False when Android gives no write access. */
    fun continueIn(c: Context, uri: Uri): Boolean = runCatching {
        remember(c, uri)
        prefs(c).edit().putLong("last", System.currentTimeMillis()).apply()
    }.isSuccess

    private fun remember(c: Context, uri: Uri) {
        c.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        BackupKey.current(c)
        prefs(c).edit().putString("uri", uri.toString()).remove("pw").remove("last").remove("error").apply()
    }

    fun codeSaved(c: Context) = prefs(c).edit().putBoolean("codeSaved", true).apply()

    fun disable(c: Context) {
        prefs(c).getString("uri", null)?.let { release(c, Uri.parse(it)) }
        prefs(c).edit().remove("uri").remove("pw").remove("last").remove("error").apply()
    }

    private fun release(c: Context, uri: Uri) {
        runCatching { c.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
    }

    /** Called from the midnight alarm, and when the app opens in case that night was missed. A failure is kept for the More screen and tried again the next night. */
    @Synchronized
    fun runIfDue(c: Context, store: Store) {
        PhoneBackup.runIfDue(c, store)
        if (System.currentTimeMillis() - prefs(c).getLong("last", 0L) >= NIGHT) runNow(c, store)
    }

    fun runNow(c: Context, store: Store) {
        val p = prefs(c)
        val uri = p.getString("uri", null) ?: return
        runCatching { write(c, store, Uri.parse(uri)) }.onFailure { p.edit().putString("error", it.message ?: it.javaClass.simpleName).apply() }
    }

    /** Copies kept on the phone (app storage, already encrypted) besides the owner's file. */
    private const val KEEP = 3
    private const val STALE_DAYS = 3L

    /** The backup is on but no good one was written for three days, nor collected by Google: shown on Home. */
    fun warning(c: Context): String? {
        val s = state(c)
        if (!s.on || PhoneBackup.fresh(c)) return null
        val ageDays = (System.currentTimeMillis() - s.lastMillis) / (24L * 60 * 60 * 1000)
        return when {
            s.lastMillis == 0L -> "No backup has been written yet" + (s.lastError?.let { " · $it" } ?: "")
            ageDays >= STALE_DAYS -> "Last good backup was $ageDays days ago" + (s.lastError?.let { " · $it" } ?: "")
            else -> null
        }
    }

    private fun write(c: Context, store: Store, uri: Uri) {
        // The whole backup is built first, so a failure part-way never truncates the last good file.
        val sealed = prefs(c).getString("pw", null)
        val bytes = if (sealed == null) Backup.writeWithKey(store, BackupKey.current(c)) else {
            val pw = open(sealed) ?: error("The saved password can't be read. Turn automatic backup off and on again.")
            java.io.ByteArrayOutputStream().also { Backup.write(store, pw, it) }.toByteArray().also { pw.fill(' ') }
        }
        // "wt": truncate, so the file always holds exactly the latest backup.
        c.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
        runCatching { keepLocal(c, bytes) }
        prefs(c).edit().putLong("last", System.currentTimeMillis()).remove("error").apply()
    }

    /** The last [KEEP] backups also stay in app storage, so one bad write to the shared file is never the only copy. */
    private fun keepLocal(c: Context, bytes: ByteArray) {
        val dir = java.io.File(c.filesDir, "backups").apply { mkdirs() }
        java.io.File(dir, "spend-${System.currentTimeMillis()}.spendbak").writeBytes(bytes)
        dir.listFiles { f -> f.name.endsWith(".spendbak") }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
    }

    private fun key(): SecretKey? = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null) as? SecretKey

    private fun open(sealed: String): CharArray? = runCatching {
        val all = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12)) }
        String(cipher.doFinal(all, 12, all.size - 12)).toCharArray()
    }.getOrNull()
}
