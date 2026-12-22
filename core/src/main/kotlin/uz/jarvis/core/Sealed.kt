package uz.jarvis.core

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-256-GCM. Yozuv nomi autentifikatsiyaga kiradi: fayllarni almashtirib qo'yib bo'lmaydi. */
object Sealed {
    private const val VERSION: Byte = 1
    private const val IV = 12
    private const val TAG = 16
    private val rnd = SecureRandom()

    fun seal(key: SecretKey, name: String, plain: ByteArray): ByteArray {
        val iv = ByteArray(IV).also(rnd::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG * 8, iv))
        c.updateAAD(aad(name))
        return byteArrayOf(VERSION) + iv + c.doFinal(plain)
    }

    fun open(key: SecretKey, name: String, blob: ByteArray): ByteArray {
        if (blob.size < 1 + IV + TAG || blob[0] != VERSION) throw AEADBadTagException("yozuv buzilgan")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG * 8, blob, 1, IV))
        c.updateAAD(aad(name))
        try {
            return c.doFinal(blob, 1 + IV, blob.size - 1 - IV)
        } catch (e: AEADBadTagException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw AEADBadTagException("yozuv buzilgan")
        }
    }

    private fun aad(name: String) = "jarvis|$VERSION|$name".toByteArray(Charsets.UTF_8)
}
