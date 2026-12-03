package com.girish.expensetracker.data

import android.content.Context
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor

/**
 * The text of a PDF on the phone, with Android's own PDF reader (Android 15+): no library, no internet.
 * A password-protected statement is opened with the password the owner types; the password is used for this one
 * call and never stored, and the PDF itself is not copied anywhere — only the rows read from it are kept.
 */
object PdfText {

    sealed interface Result {
        data class Text(val lines: List<String>) : Result
        data object NeedsPassword : Result
        data object WrongPassword : Result
        data object TooOld : Result
        data class Failed(val message: String) : Result
    }

    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    fun read(context: Context, uri: Uri, password: CharArray?): Result {
        try {
            if (!supported()) return Result.TooOld
            // Opening the file is kept apart from opening the PDF: losing access to a shared file (the share expired,
            // the app that shared it took it back) is a SecurityException too, and must not read as "wrong password".
            val fd: ParcelFileDescriptor = try {
                context.contentResolver.openFileDescriptor(uri, "r") ?: return Result.Failed("Couldn't open the file")
            } catch (e: SecurityException) {
                return Result.Failed("Spend can't open this file any more. Share or pick the statement again.")
            } catch (e: Exception) {
                return Result.Failed(e.message ?: e.javaClass.simpleName)
            }
            return fd.use { pfd ->
                try {
                    val renderer = if (password == null) PdfRenderer(pfd)
                        // LoadParams takes a String: it lives only for this call.
                        else PdfRenderer(pfd, LoadParams.Builder().setPassword(String(password)).build())
                    renderer.use { r ->
                        val lines = ArrayList<String>()
                        for (i in 0 until r.pageCount) {
                            r.openPage(i).use { page -> page.textContents.forEach { c -> lines += c.text.split('\n', '\r') } }
                        }
                        Result.Text(lines)
                    }
                } catch (e: SecurityException) {
                    // From the PDF reader: the document is encrypted and the password is missing or wrong.
                    if (password == null) Result.NeedsPassword else Result.WrongPassword
                } catch (e: Exception) {
                    Result.Failed(e.message ?: e.javaClass.simpleName)
                }
            }
        } finally {
            password?.fill(' ')
        }
    }
}
