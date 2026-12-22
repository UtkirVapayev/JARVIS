package uz.jarvis.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import uz.jarvis.core.Brain
import uz.jarvis.core.Ctc
import uz.jarvis.core.ModelException
import uz.jarvis.core.Repair
import uz.jarvis.core.Speech
import uz.jarvis.core.Wav
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URL
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

/**
 * O'zbekcha nutqni telefonning o'zida matnga aylantiradi (Meta Omnilingual ASR, Apache-2.0).
 * Model bir marta yuklanadi. Fayl izi (SHA-256) dasturga yozilgan: almashtirilgan fayl qabul qilinmaydi.
 */
object SpeechPack {
    const val SIZE = 365_352_120L
    private const val SHA = "e7c4e54ee4c4c47829cc6667d5d00ed8ea7bef1dcfeef0fce766f77752a2726c"
    private const val SOURCE = "https://huggingface.co/csukuangfj/sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-int8-2025-11-12/" +
        "resolve/6abf1ece20cd2308bdb7d13cd78ec1c44fa4c094/model.int8.onnx"

    /** 0..100: yuklanmoqda; null: yuklanmayapti. */
    @Volatile var progress: Int? = null
        private set
    @Volatile var problem: String? = null
        private set
    @Volatile private var stop = false

    private var session: OrtSession? = null
    private var ctc: Ctc? = null

    private fun dir(c: Context) = File(c.noBackupFilesDir, "nutq").apply { mkdirs() }
    private fun file(c: Context) = File(dir(c), "model.onnx")

    fun ready(c: Context) = file(c).length() == SIZE

    @Synchronized
    fun delete(c: Context) {
        stop = true
        release()
        dir(c).listFiles()?.forEach { it.delete() }
    }

    fun download(context: Context) {
        if (progress != null || ready(context)) return
        val c = context.applicationContext
        progress = 0
        problem = null
        stop = false
        thread(name = "nutq modeli") {
            try {
                val part = File(dir(c), "model.part")
                if (dir(c).usableSpace < SIZE - part.length() + 200_000_000) throw ModelException("Telefonda joy yetmaydi: kamida 600 MB kerak.")
                var tries = 0
                // Aloqa uzilsa, kelgan joyidan davom etadi.
                while (part.length() < SIZE) try {
                    fetch(part)
                } catch (e: IOException) {
                    if (stop || ++tries > 6) throw ModelException("Yuklash uzildi. Internetni tekshirib, qayta bosing: kelgan joyidan davom etadi.")
                    Thread.sleep(2000L * tries)
                }
                if (sha(part) != SHA) {
                    part.delete()
                    throw ModelException("Fayl buzilgan yoki almashtirilgan, o'chirildi. Qayta yuklang.")
                }
                if (!part.renameTo(file(c))) throw ModelException("Faylni saqlab bo'lmadi.")
            } catch (e: ModelException) {
                problem = e.message
            } catch (e: Exception) {
                problem = "Yuklab bo'lmadi (${e.javaClass.simpleName})."
            } finally {
                progress = null
            }
        }
    }

    private fun fetch(part: File) {
        var url = URL(SOURCE)
        for (hop in 0..5) {
            // Yo'naltirish faqat shu saytning o'z serverlariga.
            if (url.protocol != "https" || !(url.host == "huggingface.co" || url.host.endsWith(".hf.co") || url.host.endsWith(".huggingface.co"))) throw ModelException("Yuklash manzili kutilganidek emas.")
            val h = url.openConnection() as HttpsURLConnection
            try {
                h.instanceFollowRedirects = false
                h.connectTimeout = 15_000
                h.readTimeout = 30_000
                val have = part.length()
                if (have > 0) h.setRequestProperty("Range", "bytes=$have-")
                val code = h.responseCode
                if (code in 301..308) {
                    url = URL(url, h.getHeaderField("Location") ?: throw IOException())
                    continue
                }
                if (code != 200 && code != 206) throw IOException("HTTP $code")
                RandomAccessFile(part, "rw").use { f ->
                    if (code == 200) f.setLength(0) else f.seek(have)
                    h.inputStream.use { s ->
                        val b = ByteArray(65_536)
                        while (true) {
                            if (stop) throw IOException("to'xtatildi")
                            val n = s.read(b)
                            if (n < 0) break
                            f.write(b, 0, n)
                            if (f.filePointer > SIZE) throw ModelException("Fayl kutilganidan katta.")
                            progress = (f.filePointer * 100 / SIZE).toInt()
                        }
                    }
                }
                return
            } finally {
                h.disconnect()
            }
        }
        throw IOException("yo'naltirish ko'p")
    }

    private fun sha(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val b = ByteArray(1 shl 20)
            while (true) {
                val n = s.read(b)
                if (n < 0) break
                d.update(b, 0, n)
            }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    @Synchronized
    fun transcribe(c: Context, pcm: ShortArray): String {
        val env = OrtEnvironment.getEnvironment()
        val s = session ?: env.createSession(
            file(c).path,
            OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) },
        ).also { session = it }
        val t = ctc ?: Ctc(c.assets.open("voice/tokens.txt").use { String(it.readBytes(), Charsets.UTF_8) }).also { ctc = it }
        val x = Ctc.normalize(pcm)
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(x), longArrayOf(1, x.size.toLong())).use { i ->
            s.run(mapOf(s.inputNames.first() to i)).use { r ->
                val b = (r.get(0) as OnnxTensor).floatBuffer
                t.decode(FloatArray(b.remaining()).also(b::get))
            }
        }
    }

    /** Model xotirada 400 MB gacha joy oladi: Jarvis qulflanganda bo'shatiladi. */
    @Synchronized
    fun release() {
        runCatching { session?.close() }
        session = null
    }
}

/** Gapni matnga aylantirish: avval telefonning o'zida, kerak bo'lsa Gemini'da. */
object Hear {
    /** Nutq topilmasa: null. */
    fun text(c: Context, pcm: ShortArray, client: GeminiHttp?, model: String): String? {
        val local = if (SpeechPack.ready(c)) runCatching { SpeechPack.transcribe(c, pcm) }.getOrNull()?.ifBlank { null } else null
        if (local != null) {
            val now = LocalDateTime.now()
            if (Brain.understand(local, now) != null) return local
            val fixed = Repair.fix(local)
            if (Brain.understand(fixed, now) != null) return fixed
        }
        if (client == null) {
            if (SpeechPack.ready(c)) return local
            throw ModelException("Ovozni tushunish uchun Sozlash'da oflayn nutq modelini yuklang yoki Gemini kalitini kiriting. Yozma buyruqlar hozir ham ishlaydi.")
        }
        return try {
            Speech.parseTranscript(client.send(model, Speech.transcribeRequest(Wav.encode(Voice.bytes(pcm), Recorder.RATE))))
        } catch (e: ModelException) {
            local ?: throw e
        }
    }
}

/** Telefonning o'z ovozi. O'zbek ovozi bo'lmasa, turk ovozi o'zbekcha matnga moslab o'qiydi. */
class LocalVoice(context: Context) {
    private val ready = CountDownLatch(1)
    @Volatile private var ok = false
    @Volatile private var done = CountDownLatch(0)
    private val tts = TextToSpeech(context.applicationContext) {
        ok = it == TextToSpeech.SUCCESS
        ready.countDown()
    }

    /** Tugaguncha kutadi. false: telefonda mos ovoz yo'q. */
    fun speak(text: String): Boolean {
        if (!ready.await(8, TimeUnit.SECONDS) || !ok) return false
        val uz = Locale.forLanguageTag("uz-UZ")
        val tr = Locale.forLanguageTag("tr-TR")
        val own = tts.isLanguageAvailable(uz) >= TextToSpeech.LANG_AVAILABLE
        if (!own && tts.isLanguageAvailable(tr) < TextToSpeech.LANG_AVAILABLE) return false
        tts.language = if (own) uz else tr
        tts.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        val said = Speech.spoken(text)
        val d = CountDownLatch(1)
        done = d
        var failed = false
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = d.countDown()

            @Deprecated("Android talab qiladi")
            override fun onError(id: String?) {
                failed = true
                d.countDown()
            }

            override fun onStop(id: String?, interrupted: Boolean) = d.countDown()
        })
        if (tts.speak(if (own) said else Brain.turkish(said), TextToSpeech.QUEUE_FLUSH, Bundle(), "jarvis") != TextToSpeech.SUCCESS) return false
        d.await(120, TimeUnit.SECONDS)
        return !failed
    }

    fun stop() {
        runCatching { tts.stop() }
        done.countDown()
    }

    fun close() {
        stop()
        runCatching { tts.shutdown() }
    }
}
