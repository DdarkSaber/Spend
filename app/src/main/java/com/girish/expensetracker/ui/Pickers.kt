package com.girish.expensetracker.ui

import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.girish.expensetracker.data.AutoBackup
import com.girish.expensetracker.data.Backup
import com.girish.expensetracker.data.BackupKey

/**
 * Android's own pickers (contacts, files). The app needs no storage or contacts permission: the owner picks one
 * file or contact and the app gets access to just that.
 */
internal class Pickers(
    val pickContact: () -> Unit,
    val contactName: () -> String?,
    val contactUsed: () -> Unit,
    /** Pick a backup; the sheet that opens asks for a password or code only if the file needs one. */
    val restoreBackup: () -> Unit,
    /** Ask for a file once, remember it, and back up there every night. */
    val startAutoBackup: () -> Unit,
    val openCsv: () -> Unit,
    /** Pick the one-time history file (.jsonl) and import it. */
    val openArchive: () -> Unit,
    val matchContacts: () -> Unit = {},
)

@Composable
internal fun rememberPickers(ctl: AppController): Pickers {
    var contact by remember { mutableStateOf<String?>(null) }
    val contactLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri: Uri? ->
        if (uri != null) ctl.load({
            runCatching {
                ctl.context.contentResolver.query(uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
        }) { contact = it }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ctl.load({ runCatching { ctl.context.contentResolver.openInputStream(uri)!!.use { it.readBytes() } } }) { r ->
            val file = r.getOrElse { ctl.say("Couldn't open that file: ${it.message}"); return@load }
            when (val lock = Backup.lockOf(file)) {
                Backup.Lock.NOT_A_BACKUP -> ctl.say("That isn't a Spend backup")
                else -> ctl.sheet = Sheet.Restore(uri, file, lock, keyHere = lock == Backup.Lock.KEY && BackupKey.find(ctl.context, Backup.keyId(file)) != null)
            }
        }
    }
    val autoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ctl.act(then = { AutoBackup.state(ctl.context).let { if (it.on) ctl.sheet = Sheet.RecoveryCode } }) {
            AutoBackup.enable(ctl.context, store, uri).fold(
                { "Saved to the file now, then every night" },
                { if (it is AutoBackup.HoldsBackup) it.message else "Couldn't save to that file: ${it.message}" },
            )
        }
    }
    // A statement: PDF (password asked when it has one), CSV, or Spend's own Export CSV (restores the ledger).
    // Several can be picked at once (seven monthly card PDFs): they open one after another.
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        ctl.statementQueue.clear()
        ctl.statementQueue.addAll(uris.drop(1))
        uris.firstOrNull()?.let { openStatementFile(ctl, it) }
    }

    // Contacts: asked only from More → Match with contacts; matched on the phone, only the matches are kept.
    val contactsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) { ctl.say("Contacts not allowed, so nothing was matched"); return@rememberLauncherForActivityResult }
        ctl.act {
            val contacts = com.girish.expensetracker.data.Contacts.read(ctl.context)
            // UPI and account payments only: a card spend is always at a shop.
            val labels = snapshot().rows.filter { it.txn.parsed.source.type != com.girish.expensetracker.core.SourceType.CARD }
                .mapNotNull { it.txn.parsed.counterparty?.takeIf(String::isNotBlank) }
            val m = com.girish.expensetracker.core.ContactMatch.matchAll(labels, contacts)
            saveContactMatches(m)
            "Matched ${m.size} payee names to ${m.values.distinct().size} contacts"
        }
    }
    val archiveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ctl.act {
            val file = runCatching {
                ctl.context.contentResolver.openInputStream(uri)!!.bufferedReader().use { com.girish.expensetracker.core.Archive.parse(it.readLines()) }
            }.getOrElse { return@act "Couldn't read that file: ${it.message}" }
            file.problem?.let { return@act it }
            val result = try {
                importArchive(file) { done, total -> ctl.importProgress("Importing history file", done, total) }
            } finally {
                ctl.importDone()
            }
            ctl.sheet = Sheet.OlderSources(result)
            null
        }
    }

    return remember {
        Pickers(
            pickContact = { contactLauncher.launch(null) },
            contactName = { contact },
            contactUsed = { contact = null },
            restoreBackup = { restoreLauncher.launch(arrayOf("*/*")) },
            startAutoBackup = { autoLauncher.launch("spend-auto-backup.spendbackup") },
            openCsv = { csvLauncher.launch(arrayOf("application/pdf", "text/*", "application/vnd.ms-excel", "application/octet-stream")) },
            openArchive = { archiveLauncher.launch(arrayOf("*/*")) },
            matchContacts = { contactsPermission.launch(android.Manifest.permission.READ_CONTACTS) },
        )
    }
}
