package uz.jarvis.core

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupException(message: String) : Exception(message)

/**
 * Parol bilan shifrlangan zaxira. Telefon kalitiga bog'liq emas: boshqa telefonda ham ochiladi.
 * Tuzilishi: belgi | takrorlar soni | tuz | IV | AES-256-GCM. Sarlavha ham himoyalangan.
 */
object Backup {
    private val MAGIC = "JARVISBK1".toByteArray()
    private const val SALT = 16
    private const val IV = 12
    private val HEAD = MAGIC.size + 4 + SALT + IV
    const val ITERATIONS = 600_000
    const val MIN_PASSWORD = 12
    const val MAX_SIZE = 20_000_000
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val rnd = SecureRandom()

    fun newPassword(): String = (1..5).joinToString("-") { (1..5).map { ALPHABET[rnd.nextInt(ALPHABET.length)] }.joinToString("") }

    fun seal(password: CharArray, plain: String, iterations: Int = ITERATIONS): ByteArray {
        require(password.size >= MIN_PASSWORD) { "parol qisqa" }
        val salt = ByteArray(SALT).also(rnd::nextBytes)
        val iv = ByteArray(IV).also(rnd::nextBytes)
        val head = ByteBuffer.allocate(HEAD).put(MAGIC).putInt(iterations).put(salt).put(iv).array()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, iv))
        c.updateAAD(head)
        return head + c.doFinal(plain.toByteArray(Charsets.UTF_8))
    }

    fun open(password: CharArray, blob: ByteArray): String {
        if (blob.size < HEAD + 16 || !blob.copyOf(MAGIC.size).contentEquals(MAGIC)) throw BackupException("Bu Jarvis zaxira fayli emas.")
        val iterations = ByteBuffer.wrap(blob, MAGIC.size, 4).int
        // Begona fayl telefonni soatlab band qilib qo'ymasin.
        if (iterations !in 1_000..5_000_000) throw BackupException("Zaxira fayli buzilgan.")
        val salt = blob.copyOfRange(MAGIC.size + 4, MAGIC.size + 4 + SALT)
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, blob, HEAD - IV, IV))
            c.updateAAD(blob, 0, HEAD)
            return String(c.doFinal(blob, HEAD, blob.size - HEAD), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            throw BackupException("Parol noto'g'ri yoki fayl buzilgan.")
        }
    }

    private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    /** Gemini kaliti zaxiraga ataylab kirmaydi: uni qayta olish oson, tarqalishi esa xavfli. */
    fun pack(notes: List<String>, chat: String?, lines: String?): String =
        Json.write(mapOf("v" to 1L, "notes" to notes, "chat" to chat, "lines" to lines))

    class Content(val notes: List<String>, val chat: String?, val lines: String?)

    fun unpack(s: String): Content = try {
        val m = Json.parseObject(s)
        if (m["v"] != 1L) throw BackupException("Zaxira yangiroq versiyada yaratilgan. Avval Jarvis'ni yangilang.")
        val chat = m["chat"] as String?
        if (chat != null) Conversation.fromJson(chat)
        Content((m["notes"] as List<*>).map { it as String }, chat, m["lines"] as String?)
    } catch (e: JsonException) {
        throw BackupException("Zaxira fayli buzilgan.")
    } catch (e: ClassCastException) {
        throw BackupException("Zaxira fayli buzilgan.")
    } catch (e: NullPointerException) {
        throw BackupException("Zaxira fayli buzilgan.")
    }
}
