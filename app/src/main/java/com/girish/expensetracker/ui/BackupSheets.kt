@file:OptIn(ExperimentalMaterial3Api::class)

package com.girish.expensetracker.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.girish.expensetracker.data.AutoBackup
import com.girish.expensetracker.data.Backup
import com.girish.expensetracker.data.BackupKey
import com.girish.expensetracker.data.PhoneBackup
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val whenFormat = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH)

@Composable
private fun BackupSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val t = LocalTones.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.panel) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = t.ink)
            content()
        }
    }
}

@Composable
private fun Words(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, color = LocalTones.current.ink2)

private fun at(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(whenFormat)

/** One line on how it is going and two switches: the Google backup, and an extra copy in a file. */
@Composable
internal fun AutoBackupSheet(phone: PhoneBackup.State, file: AutoBackup.State, onDismiss: () -> Unit, onPhone: (Boolean) -> Unit, onFile: (Boolean) -> Unit) {
    val t = LocalTones.current
    var on by remember { mutableStateOf(phone.on) }
    BackupSheet("Automatic backup", onDismiss) {
        Text(
            when {
                !on -> "Off"
                phone.noScreenLock -> "Set a screen lock on your phone to start"
                phone.late -> "Last backup ${at(phone.collected)}. Check Google backup in your phone's settings."
                phone.collected > 0 && phone.on -> "Last backup ${at(phone.collected)}"
                else -> "First backup: tonight, on Wi-Fi"
            },
            style = MaterialTheme.typography.bodyLarge, color = if (on && phone.stuck) t.warn else t.ink2,
        )
        val set = { want: Boolean -> on = want; onPhone(want) }
        ListRow("Back up every night", "To your Google account, encrypted", trailing = { SpendSwitch(on, "Back up every night", set) }, onClick = { set(!on) })
        Hairline()
        ListRow(
            "Extra copy in a file",
            when { !file.on -> "In a folder you pick"; file.lastError != null -> "Last try failed"; file.lastMillis > 0 -> "Last ${at(file.lastMillis)}"; else -> "On" },
            trailing = { SpendSwitch(file.on, "Extra copy in a file", onFile) }, onClick = { onFile(!file.on) },
        )
    }
}

/** The spare key, to be kept outside this phone. */
@Composable
internal fun RecoveryCodeSheet(onDismiss: () -> Unit, onSaved: () -> Unit) {
    val t = LocalTones.current
    val context = LocalContext.current
    val code = remember { BackupKey.code(BackupKey.current(context)) }
    var copied by remember { mutableStateOf(false) }
    BackupSheet("Your recovery code", onDismiss) {
        Words("Opens your backup file on another phone. Keep it somewhere safe, not on this phone.")
        Text(
            code.split("-").chunked(2).joinToString("\n") { it.joinToString("  ") },
            style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace), color = t.ink, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().background(t.raised, RoundedCornerShape(12.dp)).padding(vertical = 18.dp),
        )
        SecondaryButton(if (copied) "Copied" else "Copy", { copySecret(context, code); copied = true }, Modifier.fillMaxWidth())
        PrimaryButton("I've saved it", onSaved)
    }
}

/** Marked sensitive, so Android doesn't show it in the clipboard preview. */
private fun copySecret(c: Context, text: String) {
    val clip = ClipData.newPlainText("Spend recovery code", text)
    // The same key as ClipDescription.EXTRA_IS_SENSITIVE, which older Androids don't have but some keyboards read.
    clip.description.extras = PersistableBundle().apply { putBoolean(if (android.os.Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
    c.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

/** A backup file was picked: confirm, asking for its password or the recovery code only when it needs one. */
@Composable
internal fun RestoreSheet(sheet: Sheet.Restore, hasData: Boolean, onDismiss: () -> Unit, onRestore: (String) -> Unit) {
    val t = LocalTones.current
    var typed by remember { mutableStateOf("") }
    val password = sheet.lock == Backup.Lock.PASSWORD
    val asks = password || !sheet.keyHere
    BackupSheet("Restore backup", onDismiss) {
        Words(if (hasData) "Everything in the app now is replaced by this backup." else "Brings back your payments, tags and settings.")
        if (asks) {
            Words(if (password) "This backup is locked with a password." else "Type the recovery code you saved for this backup.")
            OutlinedTextField(
                typed, { typed = it }, label = { Text(if (password) "Its password" else "Recovery code") }, singleLine = password,
                visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = if (password) KeyboardOptions(keyboardType = KeyboardType.Password)
                    else KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                colors = fieldColors(), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth(), isError = sheet.problem != null,
            )
        }
        sheet.problem?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = t.warn) }
        PrimaryButton("Restore", { onRestore(typed) }, enabled = !asks || typed.isNotBlank())
    }
}
