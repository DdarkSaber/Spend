package com.girish.expensetracker.data

import android.app.KeyguardManager
import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The backup with nothing to pick: every night an encrypted copy is put in one small file that Android's own backup
 * collects into the owner's Google account (res/xml/data_extraction_rules.xml), together with the key that opens it
 * ([BackupKey]). Android encrypts both with the screen lock, and skips them when it can't. When the app is installed
 * again the file is back before the first start, and [bringBack] reads it. The app itself still has no internet.
 */
object PhoneBackup {

    private const val PREFS = "phonebackup"
    private const val NIGHT = 20L * 60 * 60 * 1000
    /** Google collected a copy this recently: nothing to warn about. */
    private const val FRESH = 7L * 24 * 60 * 60 * 1000

    /**
     * [collected]: when Android last took the copy for the cloud, 0 when it hasn't yet. Whether Google backup is on in
     * the phone's settings can't be asked: apps are told 0 either way. A copy gone [late] is the sign.
     */
    data class State(val on: Boolean, val collected: Long, val noScreenLock: Boolean = false) {
        val late get() = collected > 0 && System.currentTimeMillis() - collected >= FRESH
        /** Needs a look. */
        val stuck get() = on && (noScreenLock || late)
    }

    enum class Back { NOTHING, RESTORED, UNREADABLE }

    /** What the first start found. Shown on the setup screen. */
    @Volatile var back = Back.NOTHING
        private set

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    internal fun file(c: Context) = File(File(c.filesDir, "phone_backup"), "spend.spendbak")
    private fun collectedFile(c: Context) = File(c.noBackupFilesDir, "phone_backup_at")

    fun on(c: Context) = prefs(c).getBoolean("on", true)

    fun state(c: Context) = State(
        on(c), collectedFile(c).lastModified(),
        noScreenLock = c.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == false,
    )

    fun fresh(c: Context) = on(c) && System.currentTimeMillis() - collectedFile(c).lastModified() < FRESH

    /** Off removes the copy, so the next phone backup no longer holds the payments. */
    fun setOn(c: Context, store: Store, on: Boolean) {
        prefs(c).edit().putBoolean("on", on).commit()
        if (on) write(c, store) else { file(c).delete(); collectedFile(c).delete() }
    }

    fun runIfDue(c: Context, store: Store) {
        if (on(c) && System.currentTimeMillis() - file(c).lastModified() >= NIGHT) runCatching { write(c, store) }
    }

    @Synchronized
    private fun write(c: Context, store: Store) {
        // An empty app must never replace a good copy.
        if (empty(store)) return
        val bytes = Backup.writeWithKey(store, BackupKey.current(c))
        val to = file(c).apply { parentFile!!.mkdirs() }
        // Built aside and moved in whole: Android may collect the file at any moment.
        val part = File(c.noBackupFilesDir, "phone_backup.part").apply { writeBytes(bytes) }
        Files.move(part.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun empty(store: Store) = store.smsCount() == 0L && store.manualSince(java.time.LocalDate.of(1970, 1, 1)).isEmpty()

    /** On start: an empty app that finds a copy was just installed again, so the copy is read. */
    fun bringBack(c: Context, store: Store) {
        val f = file(c)
        if (!f.exists() || !empty(store)) return
        back = runCatching {
            val bytes = f.readBytes()
            Backup.readWithKey(store, BackupKey.find(c, Backup.keyId(bytes)) ?: error("no key"), bytes)
        }.fold({ Back.RESTORED }, {
            // Kept under another name, so tonight's copy doesn't replace it.
            runCatching { Files.move(f.toPath(), File(f.parentFile, "unopened-${System.currentTimeMillis()}.spendbak").toPath()) }
            Back.UNREADABLE
        })
    }

    internal fun collected(c: Context) {
        if (file(c).exists()) collectedFile(c).writeText("${System.currentTimeMillis()}")
    }
}

/** Android's own file backup, unchanged; it only notes when a copy was taken for the cloud. */
class PhoneBackupAgent : BackupAgent() {

    override fun onFullBackup(data: FullBackupDataOutput) {
        super.onFullBackup(data)
        val cloud = data.transportFlags and FLAG_DEVICE_TO_DEVICE_TRANSFER == 0 && data.transportFlags and FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED != 0
        if (cloud) runCatching { PhoneBackup.collected(this) }
    }

    // Only for the older key-value kind of backup, which the app doesn't use.
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput?, newState: ParcelFileDescriptor?) = Unit
    override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) = Unit
}
