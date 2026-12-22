package uz.jarvis.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Barmoq izisiz ochiladigan kichik ombor: faqat qo'lsiz rejim yoqilganda to'ladi.
 * Kalit baribir telefon chipidan chiqmaydi, fayl nusxasi boshqa joyda ochilmaydi. Lekin himoyasi
 * [Vault] nikidan kuchsiz: shuning uchun eslatma va suhbat bu yerga yozilmaydi.
 */
class Quick(context: Context) {
    private val dir = File(context.noBackupFilesDir, "quick").apply { mkdirs() }

    @Synchronized
    fun read(name: String): ByteArray? = runCatching {
        val f = file(name)
        if (!f.baseFile.exists()) return null
        open(f.readFully(), name)
    }.getOrNull()

    fun text(name: String): String? = read(name)?.let { String(it, Charsets.UTF_8) }

    @Synchronized
    fun write(name: String, value: ByteArray) {
        val c = Cipher.getInstance(AES)
        c.init(Cipher.ENCRYPT_MODE, key() ?: create())
        c.updateAAD(name.toByteArray())
        val f = file(name)
        val o = f.startWrite()
        try {
            o.write(c.iv + c.doFinal(value))
            f.finishWrite(o)
        } catch (e: Exception) {
            f.failWrite(o)
            throw e
        }
    }

    fun write(name: String, value: String) = write(name, value.toByteArray(Charsets.UTF_8))

    @Synchronized
    fun delete(name: String) = file(name).delete()

    @Synchronized
    fun wipe() {
        runCatching { store().deleteEntry(ALIAS) }
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun open(b: ByteArray, name: String): ByteArray {
        val c = Cipher.getInstance(AES)
        c.init(Cipher.DECRYPT_MODE, key()!!, GCMParameterSpec(128, b, 0, 12))
        c.updateAAD(name.toByteArray())
        return c.doFinal(b, 12, b.size - 12)
    }

    private fun file(name: String): AtomicFile {
        require(name.matches(Regex("[a-z]{1,20}")))
        return AtomicFile(File(dir, "$name.bin"))
    }

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key() = store().getKey(ALIAS, null) as? SecretKey

    private fun create(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
        init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
    }.generateKey()

    private companion object {
        const val ALIAS = "jarvis.quick.v1"
        const val AES = "AES/GCM/NoPadding"
    }
}
