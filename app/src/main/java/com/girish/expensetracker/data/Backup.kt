package com.girish.expensetracker.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted backup of everything the app stores (bank SMS, retags, cash entries, settings), written to a file the
 * owner picks. AES-256-GCM, with either the app's own key ([BackupKey], automatic backups) or a key derived from a
 * password (PBKDF2-SHA256, 600k rounds, copies the owner makes). Without it the file is unreadable. Nothing is sent
 * anywhere; the app still has no internet permission.
 */
object Backup {

    class WrongPassword : Exception("Wrong password, or not a Spend backup")

    /** What a picked file needs to open. */
    enum class Lock { KEY, PASSWORD, NOT_A_BACKUP }

    /** The first 8 bytes say how the key was made. Backups up to 2.1 (SPENDBK1) used fewer rounds and still open. */
    private val MAGIC = "SPENDBK2".toByteArray()
    private val MAGIC_V1 = "SPENDBK1".toByteArray()
    /** Locked with [BackupKey]: the key's id, then the nonce, then the data. */
    private val MAGIC_KEY = "SPENDBK3".toByteArray()
    private const val HEAD_KEY = 8 + 8 + 12
    private const val ROUNDS = 600_000
    private const val ROUNDS_V1 = 210_000

    fun write(store: Store, password: CharArray, out: OutputStream) {
        val plain = pack(store)
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt, ROUNDS), GCMParameterSpec(128, iv)) }
        out.write(MAGIC)
        out.write(salt)
        out.write(iv)
        out.write(cipher.doFinal(plain))
        out.flush()
    }

    private fun pack(store: Store): ByteArray =
        ByteArrayOutputStream().also { buf -> GZIPOutputStream(buf).use { it.write(store.dump().toString().toByteArray()) } }.toByteArray()

    private fun unpack(store: Store, plain: ByteArray) =
        store.restore(org.json.JSONObject(GZIPInputStream(ByteArrayInputStream(plain)).use { String(it.readBytes()) }))

    fun lockOf(file: ByteArray): Lock = when {
        file.size < MAGIC.size + 28 -> Lock.NOT_A_BACKUP
        file.copyOf(8).contentEquals(MAGIC_KEY) -> Lock.KEY
        file.copyOf(8).contentEquals(MAGIC) || file.copyOf(8).contentEquals(MAGIC_V1) -> Lock.PASSWORD
        else -> Lock.NOT_A_BACKUP
    }

    /** Which key opens this file ([BackupKey.id]). */
    fun keyId(file: ByteArray): ByteArray = file.copyOfRange(8, 16)

    fun writeWithKey(store: Store, secret: ByteArray): ByteArray {
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val head = MAGIC_KEY + BackupKey.id(secret) + iv
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(BackupKey.aes(secret), "AES"), GCMParameterSpec(128, iv))
            updateAAD(head)
        }
        return head + cipher.doFinal(pack(store))
    }

    fun readWithKey(store: Store, secret: ByteArray, file: ByteArray) {
        if (lockOf(file) != Lock.KEY) throw WrongPassword()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(BackupKey.aes(secret), "AES"), GCMParameterSpec(128, file, 16, 12))
            updateAAD(file, 0, HEAD_KEY)
        }
        val plain = try {
            cipher.doFinal(file, HEAD_KEY, file.size - HEAD_KEY)
        } catch (e: AEADBadTagException) {
            throw WrongPassword()
        }
        unpack(store, plain)
    }

    fun read(store: Store, password: CharArray, input: InputStream) {
        val all = input.readBytes()
        if (all.size < MAGIC.size + 28) throw WrongPassword()
        val magic = all.copyOfRange(0, MAGIC.size)
        val rounds = if (magic.contentEquals(MAGIC)) ROUNDS else if (magic.contentEquals(MAGIC_V1)) ROUNDS_V1 else throw WrongPassword()
        val salt = all.copyOfRange(MAGIC.size, MAGIC.size + 16)
        val iv = all.copyOfRange(MAGIC.size + 16, MAGIC.size + 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, salt, rounds), GCMParameterSpec(128, iv)) }
        val plain = try {
            cipher.doFinal(all, MAGIC.size + 28, all.size - MAGIC.size - 28)
        } catch (e: AEADBadTagException) {
            throw WrongPassword()
        }
        unpack(store, plain)
    }

    private fun key(password: CharArray, salt: ByteArray, rounds: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, rounds, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }
}
