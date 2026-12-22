package uz.jarvis.app

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Yiqilish joyini telefonning o'zida saqlaydi, hech qayerga yubormaydi.
 * Xato matni yozilmaydi: unda shaxsiy so'zlar bo'lishi mumkin. Faqat tur va kod qatorlari.
 */
object Crash {
    private var installed = false

    private fun file(c: Context) = File(c.noBackupFilesDir, "xato.txt")

    fun watch(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { file(app).writeText(describe(app, e)) }
            next?.uncaughtException(t, e)
        }
    }

    fun last(c: Context): String? = runCatching { file(c).takeIf { it.exists() }?.readText() }.getOrNull()

    fun clear(c: Context) = file(c).delete()

    private fun describe(c: Context, e: Throwable) = buildString {
        val v = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull()
        append("Jarvis $v, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}\n")
        var x: Throwable? = e
        var depth = 0
        while (x != null && depth++ < 4) {
            append(x.javaClass.name).append('\n')
            x.stackTrace.take(14).forEach { append("  ").append(it).append('\n') }
            x = x.cause
        }
    }
}
