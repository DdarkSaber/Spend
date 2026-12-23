package com.girish.expensetracker.data

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The key that locks automatic backups, made by the app so there is no password to type. Kept in one small file that
 * Android's own phone backup copies along with the nightly backup ([PhoneBackup]), so it is back in place after a
 * reinstall. The owner can also write it down as a recovery code. The newest key is first; older ones stay, so
 * backups made with them still open.
 */
object BackupKey {

    private const val DIR = "backup_key"
    private const val BYTES = 16
    /** No 0/O, 1/I/L or U: the code can be read aloud and typed without mistakes. */
    private const val LETTERS = "ABCDEFGHJKMNPQRSTVWXYZ2345679"
    private const val CODE_LENGTH = 32

    private fun file(c: Context) = File(File(c.filesDir, DIR), "key")

    private fun all(c: Context): List<ByteArray> =
        runCatching { file(c).readLines() }.getOrDefault(emptyList()).mapNotNull(::unhex).filter { it.size == BYTES }

    fun exists(c: Context) = all(c).isNotEmpty()

    @Synchronized
    fun current(c: Context): ByteArray = all(c).firstOrNull() ?: ByteArray(BYTES).also { SecureRandom().nextBytes(it); adopt(c, it) }

    fun find(c: Context, id: ByteArray): ByteArray? = all(c).firstOrNull { id(it).contentEquals(id) }

    /** Makes [secret] the key for new backups (after a recovery code was typed), keeping the others. */
    @Synchronized
    fun adopt(c: Context, secret: ByteArray) {
        val keys = listOf(secret) + all(c).filter { !it.contentEquals(secret) }
        val to = file(c).apply { parentFile!!.mkdirs() }
        val part = File(to.path + ".part")
        part.writeText(keys.joinToString("\n", transform = ::hex))
        Files.move(part.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** Names a key without giving it away: written in the backup, to tell which key opens it. */
    fun id(secret: ByteArray): ByteArray = sha("spend-backup-id", secret).copyOf(8)

    /** The AES-256 key. The secret is 128 random bits, so no slow password hashing is needed. */
    fun aes(secret: ByteArray): ByteArray = sha("spend-backup-key", secret)

    /** The secret plus three check bytes as eight groups of four letters. */
    fun code(secret: ByteArray): String {
        var n = java.math.BigInteger(1, secret + sha("spend-backup-check", secret).copyOf(3))
        val base = LETTERS.length.toBigInteger()
        return buildString { repeat(CODE_LENGTH) { append(LETTERS[n.mod(base).toInt()]); n /= base } }.reversed().chunked(4).joinToString("-")
    }

    /** Reads a typed code: spaces, dashes and small letters are fine. Null when a letter is wrong or missing. */
    fun fromCode(typed: String): ByteArray? {
        val s = typed.uppercase(java.util.Locale.ROOT).filter { !it.isWhitespace() && it != '-' }
        if (s.length != CODE_LENGTH || s.any { it !in LETTERS }) return null
        val base = LETTERS.length.toBigInteger()
        val n = s.fold(java.math.BigInteger.ZERO) { a, ch -> a * base + LETTERS.indexOf(ch).toBigInteger() }
        if (n.bitLength() > (BYTES + 3) * 8) return null
        val raw = n.toByteArray().let { b -> ByteArray((BYTES + 3 - b.size).coerceAtLeast(0)) + b }.takeLast(BYTES + 3).toByteArray()
        val secret = raw.copyOf(BYTES)
        return secret.takeIf { sha("spend-backup-check", it).copyOf(3).contentEquals(raw.copyOfRange(BYTES, BYTES + 3)) }
    }

    private fun sha(label: String, secret: ByteArray) = MessageDigest.getInstance("SHA-256").run { update(label.toByteArray()); digest(secret) }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String): ByteArray? = runCatching { s.trim().chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull()
}
