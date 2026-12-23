package com.girish.expensetracker.ui

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.girish.expensetracker.core.CardHealth
import com.girish.expensetracker.core.StatementCsv
import com.girish.expensetracker.data.AutoBackup
import com.girish.expensetracker.data.Backup
import com.girish.expensetracker.data.BackupKey
import com.girish.expensetracker.data.Repo
import com.girish.expensetracker.data.Row
import com.girish.expensetracker.data.UnparsedSms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The one bottom sheet that can be open at a time. Adding a sheet means adding a case here and in [SheetHost]. */
internal sealed interface Sheet {
    data class Payment(val row: Row) : Sheet
    /** [payAll]: "Paid for a friend": the people on it pay back the whole amount. */
    data class Split(val row: Row, val payAll: Boolean = false) : Sheet
    data class StatementPassword(val uri: android.net.Uri, val wrong: Boolean, val name: String = "") : Sheet
    data class ImportPdf(val parsed: com.girish.expensetracker.core.StatementText.Parsed, val name: String = "") : Sheet
    data class OtpMissed(val attempt: com.girish.expensetracker.core.OtpAttempt) : Sheet
    /** [preselect]: cards to start with ticked, from the "group your cards?" suggestion. */
    data class CardSettings(val card: CardHealth, val preselect: List<com.girish.expensetracker.core.Source>? = null) : Sheet
    data object Budgets : Sheet
    /** A password for a copy the owner saves by hand. */
    /** A picked backup [file]. [keyHere]: this phone has the key that opens it. */
    class Restore(val uri: android.net.Uri, val file: ByteArray, val lock: com.girish.expensetracker.data.Backup.Lock, val keyHere: Boolean, val problem: String? = null) : Sheet
    data object RecoveryCode : Sheet
    data class ImportCsv(val result: StatementCsv.Result) : Sheet
    data object Owner : Sheet
    data object Cash : Sheet
    data object NewTrip : Sheet
    data object AutoBackup : Sheet
    data class Teach(val sms: UnparsedSms) : Sheet
    data object Streak : Sheet
    data class Group(val group: com.girish.expensetracker.data.FriendGroup?) : Sheet
    data class SourceSettings(val source: com.girish.expensetracker.core.Source) : Sheet
    data class OlderSources(val result: Repo.ArchiveResult) : Sheet
    data object AlertApps : Sheet
    data object Imports : Sheet
    data object PayeeReview : Sheet
    data object Hidden : Sheet
    data object Transfers : Sheet
    data object DebugBundle : Sheet
    data class Foreign(val charge: com.girish.expensetracker.core.Unusual) : Sheet
    data class TheyPaid(val personKey: String? = null) : Sheet
    data class AssignCredit(val row: Row) : Sheet
    /** "Who was it to?" for a payment out with no name (or one the owner named before). */
    data class NameDebit(val row: Row) : Sheet
    data class BulkTag(val rows: List<Row>) : Sheet
    data class BulkFile(val rows: List<Row>) : Sheet
    data class TripAdd(val trip: TripView) : Sheet
    /** "Settled in GPay or Splitwise", started from [personKey]'s page or from People. */
    data class SettleUp(val personKey: String? = null) : Sheet
}

/** Full-screen pages that sit above the tabs (back returns to the tab). */
internal sealed interface Page {
    data object Search : Page
    data object Trips : Page
    data object Habits : Page
    /** What is left to spend this month, and what is coming up. */
    data object Left : Page
    data object Week : Page
    /** "Your year", or one part of it opened straight from Month. */
    data class Year(val at: Look? = null) : Page
    data object Sources : Page
    data class Person(val key: String) : Page
    data class SalaryPeriod(val start: java.time.LocalDate) : Page
    data class Shop(val key: String) : Page
}

/**
 * Runs the app's actions: database work off the main thread, then a short message and a reload. Screens and sheets
 * only describe what to do ([act]); how it's done and reported lives here.
 */
internal class AppController(val context: Context, val repo: Repo, private val scope: CoroutineScope, val snackbar: SnackbarHostState) {

    var sheet by mutableStateOf<Sheet?>(null)
    var page by mutableStateOf<Page?>(null)
    var reloads by mutableIntStateOf(0)
        private set

    fun reload() { reloads++ }

    /** Payments ticked in the lists, for tagging or filing together. */
    val selection = Selection()

    /** A payment (alert id, or minus a statement row id) to open again once the next snapshot is in. */
    var reopenId by mutableStateOf<Long?>(null)
    /** Statements picked together, opened one after another as each is imported or skipped. */
    val statementQueue = ArrayDeque<android.net.Uri>()

    /** What is being imported, items done and total, while an import runs; null otherwise. */
    var importing by mutableStateOf<Triple<String, Int, Int>?>(null)
        private set

    /** Called from the import thread after each chunk. */
    fun importProgress(done: Int, total: Int) = importProgress("Importing SMS history", done, total)

    fun importProgress(what: String, done: Int, total: Int) { scope.launch { importing = Triple(what, done, total) } }

    fun importDone() { scope.launch { importing = null } }

    fun say(message: String) { scope.launch { snackbar.showSnackbar(message) } }

    /**
     * Do [work] on a background thread; show the message it returns (if any), close the sheet and reload. With [undo],
     * the message offers "Undo", which runs it (also off the main thread) and reloads again.
     */
    fun act(closeSheet: Boolean = true, undo: (suspend Repo.() -> Unit)? = null, then: (() -> Unit)? = null, work: suspend Repo.() -> String?) {
        scope.launch {
            var failed = false
            val message = runCatching { withContext(Dispatchers.IO) { repo.work() } }.getOrElse { failed = true; "Something went wrong: ${it.message}" }
            if (closeSheet) sheet = null
            reload()
            then?.invoke()
            if (message == null) return@launch
            if (undo == null || failed) { say(message); return@launch }
            val r = snackbar.showSnackbar(message, actionLabel = "Undo", duration = androidx.compose.material3.SnackbarDuration.Long)
            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                runCatching { withContext(Dispatchers.IO) { repo.undo() } }
                reload()
            }
        }
    }

    /**
     * Restores a picked backup. A wrong password or code changes nothing and asks again. A backup made by the app's own
     * key carries on in the same file, unless automatic backup already runs elsewhere.
     */
    fun restore(s: Sheet.Restore, typed: String) {
        var next: Sheet? = null
        act(then = { sheet = next }) {
            fun again(why: String): String? { next = Sheet.Restore(s.uri, s.file, s.lock, s.keyHere, why); return null }
            try {
                if (s.lock == Backup.Lock.PASSWORD) {
                    Backup.read(store, typed.toCharArray(), s.file.inputStream())
                    return@act "Backup restored"
                }
                val id = Backup.keyId(s.file)
                val here = BackupKey.find(context, id)
                val secret = here ?: BackupKey.fromCode(typed) ?: return@act again("That code isn't complete or has a wrong letter. Check it and try again.")
                if (!BackupKey.id(secret).contentEquals(id)) return@act again("That code is for a different backup.")
                Backup.readWithKey(store, secret, s.file)
                BackupKey.adopt(context, secret)
                if (here == null) AutoBackup.codeSaved(context) // They just typed it.
                when {
                    AutoBackup.state(context).on -> "Backup restored"
                    AutoBackup.continueIn(context, s.uri) -> "Backup restored. The file is kept up to date every night."
                    else -> "Backup restored"
                }
            } catch (e: Backup.WrongPassword) {
                if (s.lock == Backup.Lock.PASSWORD) again("Wrong password. Try again.") else again("This file is damaged. Nothing was changed.")
            }
        }
    }

    /** Background work whose result feeds the UI (e.g. a picked file), without a reload. */
    fun <T> load(work: suspend () -> T, then: (T) -> Unit) {
        scope.launch { then(withContext(Dispatchers.IO) { work() }) }
    }
}
