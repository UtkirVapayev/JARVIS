package uz.jarvis.app

import uz.jarvis.core.Cancelled
import uz.jarvis.core.Gemini
import uz.jarvis.core.HttpFailure
import uz.jarvis.core.ModelException
import uz.jarvis.core.Router
import uz.jarvis.core.Speech
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

/** Ilovaning yagona tarmoq nuqtasi: bitta manzil, faqat HTTPS, yo'naltirishlarsiz. */
class GeminiHttp(private val apiKey: String, private val waiting: () -> Unit = {}) {
    @Volatile private var current: HttpsURLConnection? = null
    @Volatile private var stopped = false

    fun cancel() {
        stopped = true
        // Asosiy oqimda tarmoqqa tegish istisno berishi va qulflashni yarimda to'xtatishi mumkin.
        val c = current ?: return
        thread(name = "uzish") { runCatching { c.disconnect() } }
    }

    fun send(model: String, requestJson: String): String = try {
        (if (model == Speech.TTS_MODEL) Router.speech else Router.text).run(model, requestJson, {
            if (stopped) throw Cancelled()
            waiting()
        }, ::once)
    } catch (e: HttpFailure) {
        throw ModelException(Router.explain(e, model))
    }

    /** Har bir modelni alohida, qayta urinishsiz tekshiradi: muammo qayerdaligini ko'rsatadi. */
    fun probe(chosen: String): String = (listOf(chosen) + Router.text.models).distinct().joinToString("\n") { m ->
        val t = System.nanoTime()
        val r = try {
            once(m, Gemini.request("Bir so'z bilan javob ber.", listOf(Gemini.userText("Salom")), emptyList()))
            "ishlayapti"
        } catch (e: HttpFailure) {
            "xato ${e.code}${e.reason?.let { " $it" } ?: ""}"
        } catch (e: ModelException) {
            "aloqa yo'q"
        }
        "$m: $r (${(System.nanoTime() - t) / 1_000_000} ms)"
    }

    private fun once(model: String, requestJson: String): String {
        if (!Gemini.validModel(model)) throw ModelException("Model nomi noto'g'ri.")
        val c = URL("https://$HOST/v1beta/models/$model:generateContent").openConnection() as HttpsURLConnection
        current = c
        try {
            if (stopped) throw IOException("to'xtatildi")
            c.requestMethod = "POST"
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 90_000
            c.useCaches = false
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            // Kalit URL'da emas, sarlavhada: manzillar jurnallarga tushishi mumkin.
            c.setRequestProperty("x-goog-api-key", apiKey)
            val body = requestJson.toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            if (code != 200) throw HttpFailure(code, c.errorStream?.use { runCatching { Router.reason(readLimited(it)) }.getOrNull() })
            return c.inputStream.use(::readLimited)
        } catch (e: IOException) {
            throw ModelException("Internetga ulanib bo'lmadi. Aloqani tekshirib, qayta urinib ko'ring.")
        } finally {
            current = null
            c.disconnect()
        }
    }

    private fun readLimited(s: InputStream): String {
        val o = ByteArrayOutputStream()
        val b = ByteArray(16_384)
        while (true) {
            val n = s.read(b)
            if (n < 0) return String(o.toByteArray(), Charsets.UTF_8)
            o.write(b, 0, n)
            if (o.size() > MAX) throw ModelException("Server javobi juda katta.")
        }
    }

    private companion object {
        const val HOST = "generativelanguage.googleapis.com"
        const val MAX = 16_000_000 // bir-ikki daqiqalik ovoz ham sig'adi
    }
}
