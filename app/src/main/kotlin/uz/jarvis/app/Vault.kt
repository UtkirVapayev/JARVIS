package uz.jarvis.app

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.AtomicFile
import uz.jarvis.core.Sealed
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Ekran qulfi olib tashlangan yoki kalit yo'qolgan: eski ma'lumotni hech kim ocha olmaydi. */
class VaultLost : Exception()

/**
 * Shifrlangan ombor.
 *
 * Ma'lumot kaliti (DEK) tasodifiy. U Android Keystore ichidagi kalit (KEK) bilan o'raladi.
 * KEK telefondan chiqmaydi va faqat barmoq izi yoki ekran qulfidan keyin 30 soniya ishlaydi:
 * buni ilova emas, tizimning o'zi majburlaydi. Qulflanganda DEK xotiradan o'chiriladi.
 */
class Vault(context: Context) {
    private val dir = File(context.noBackupFilesDir, "vault").apply { mkdirs() }
    private var dek: ByteArray? = null

    val open: Boolean @Synchronized get() = dek != null

    /** Muvaffaqiyatli autentifikatsiyadan keyin darhol chaqiriladi. */
    @Synchronized
    fun unlock() {
        if (dek != null) return
        val f = AtomicFile(File(dir, "key"))
        try {
            if (f.baseFile.exists()) {
                val kek = kek() ?: throw VaultLost()
                val b = f.readFully()
                if (b.size != IV + 32 + 16) throw VaultLost()
                val c = Cipher.getInstance(AES)
                c.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(128, b, 0, IV))
                dek = c.doFinal(b, IV, b.size - IV)
            } else {
                val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val c = Cipher.getInstance(AES)
                c.init(Cipher.ENCRYPT_MODE, newKek())
                put(f, c.iv + c.doFinal(fresh))
                dek = fresh
            }
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw VaultLost()
        }
    }

    @Synchronized
    fun lock() {
        dek?.fill(0)
        dek = null
    }

    @Synchronized
    fun read(name: String): String? {
        val f = file(name)
        if (!f.baseFile.exists()) return null
        return String(Sealed.open(key(), name, f.readFully()), Charsets.UTF_8)
    }

    @Synchronized
    fun write(name: String, value: String) = put(file(name), Sealed.seal(key(), name, value.toByteArray(Charsets.UTF_8)))

    @Synchronized
    fun delete(name: String) = file(name).delete()

    /** Hammasini o'chiradi. Kalit o'chgach, qolgan nusxalar ham ochilmaydi. */
    @Synchronized
    fun wipe() {
        lock()
        store().deleteEntry(ALIAS)
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun key(): SecretKey = SecretKeySpec(dek ?: throw GeneralSecurityException("qulflangan"), "AES")

    private fun file(name: String): AtomicFile {
        require(name.matches(Regex("[a-z]{1,20}")))
        return AtomicFile(File(dir, "$name.bin"))
    }

    private fun put(f: AtomicFile, data: ByteArray) {
        val o = f.startWrite()
        try {
            o.write(data)
            f.finishWrite(o)
        } catch (e: Exception) {
            f.failWrite(o)
            throw e
        }
    }

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun kek(): SecretKey? = store().getKey(ALIAS, null) as? SecretKey

    private fun newKek(): SecretKey {
        // Alohida xavfsizlik chipi (StrongBox) bo'lsa, kalit o'sha yerda yaratiladi.
        return try {
            generate(true)
        } catch (e: StrongBoxUnavailableException) {
            generate(false)
        }
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val b = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(30, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
            .setIsStrongBoxBacked(strongBox)
        // Android 15 dan oldin bu sozlama ayrim telefonlarda ishonchsiz ishlaydi.
        if (Build.VERSION.SDK_INT >= 35) b.setUnlockedDeviceRequired(true)
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(b.build())
        return g.generateKey()
    }

    private companion object {
        const val ALIAS = "jarvis.kek.v1"
        const val AES = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
