package uz.jarvis.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import uz.jarvis.core.Agent
import uz.jarvis.core.BasicTools
import uz.jarvis.core.Brain
import uz.jarvis.core.Cancelled
import uz.jarvis.core.Conversation
import uz.jarvis.core.EndOfSpeech
import uz.jarvis.core.HandsFree
import uz.jarvis.core.Model
import uz.jarvis.core.ModelException
import uz.jarvis.core.Notes
import uz.jarvis.core.PhoneTools
import uz.jarvis.core.Prompt
import uz.jarvis.core.Refused
import uz.jarvis.core.Risk
import uz.jarvis.core.Speech
import uz.jarvis.core.Tool
import uz.jarvis.core.ToolCall
import uz.jarvis.core.ToolRegistry
import uz.jarvis.core.TurnResult
import uz.jarvis.core.Understood
import uz.jarvis.core.VoicePrint
import uz.jarvis.core.WakeDetector
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

/** Ilova oynasi va tinglovchi xizmat orasidagi ko'prik. Ikkalasi bitta jarayonda. */
object Ears {
    /** Jarvis ochiq turganda chaqiruv shu yerga keladi: to'liq imkoniyat bilan. Asosiy oqimda. */
    @Volatile var front: ((ShortArray) -> Unit)? = null

    /** Oyna o'zi yozayotganda xizmat mikrofonni bo'shatadi. */
    @Volatile var hold = false

    /** Faqat FULL rejimda: egasining ovozi tanilgach, oyna shu vaqtgacha barmoq izisiz ochiladi. */
    @Volatile var trustedUntil = 0L

    /** Ekranda davom ettiriladigan savol. */
    @Volatile var carry: String? = null

    @Volatile var running = false

    /** Oxirgi holat: sozlamalarda ko'rsatiladi. */
    @Volatile var status = ""

    fun trusted() = SystemClock.elapsedRealtime() < trustedUntil
}

class WakeService : Service() {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var alive = false
    private var worker: Thread? = null
    @Volatile private var player: Player? = null
    @Volatile private var http: GeminiHttp? = null

    /** Qisqa suhbat faqat xotirada: "keyin-chi?" kabi davomli savollar uchun. */
    private var talk = Conversation()
    private var talkAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (intent?.action == STOP) {
            Quick(this).write("mode", HandsFree.OFF.id)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            channels()
            startForeground(1, listening(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: RuntimeException) {
            // Tizim fonda mikrofonga ruxsat bermadi: ilova ochilganda qayta boshlanadi.
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker == null) {
            alive = true
            Ears.running = true
            worker = thread(name = "chaqiruv", block = ::loop)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        alive = false
        Ears.running = false
        player?.stop()
        http?.cancel()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- tinglash

    @SuppressLint("MissingPermission")
    private fun loop() {
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:tinglash")
        var rec: AudioRecord? = null
        var voice: Voice? = null
        try {
            val quick = Quick(this)
            val owner = quick.read("print")?.let(Voice::unpack) ?: return
            voice = Voice(this)
            val wake = voice.detector
            wake.threshold = quick.text("wake")?.toFloatOrNull() ?: Voice.WAKE
            val strict = quick.text("strict") == "1"
            lock.acquire()
            val chunk = ShortArray(WakeDetector.CHUNK)
            // Chaqiruvdan oldingi 1,3 soniya: ovoz izi uchun kerak.
            val recent = ArrayDeque<ShortArray>()
            while (alive) {
                if (Ears.hold) {
                    rec?.release()
                    rec = null
                    wake.reset()
                    recent.clear()
                    Thread.sleep(150)
                    continue
                }
                val r = rec ?: microphone().also { rec = it }
                if (!fill(r, chunk)) {
                    // Qo'ng'iroq yoki boshqa ilova mikrofonni oldi: birozdan keyin qayta urinamiz.
                    r.release()
                    rec = null
                    Thread.sleep(2000)
                    continue
                }
                recent.addLast(chunk.copyOf())
                if (recent.size > 16) recent.removeFirst()
                if (!wake.push(chunk)) continue

                val head = recent.toList()
                recent.clear()
                // Birinchi elak: chaqiruvning o'zi juda boshqa ovoz bo'lsa, signal ham bermaymiz.
                if (VoicePrint.likeness(owner, voice.print.of(join(head))) < EARLY) {
                    Ears.status = "Begona ovoz chaqirdi"
                    continue
                }
                beep(ToneGenerator.TONE_PROP_BEEP)
                val end = EndOfSpeech(wake.noise)
                val body = ArrayList<ShortArray>()
                while (alive && !Ears.hold) {
                    if (!fill(r, chunk)) break
                    body += chunk.copyOf()
                    if (end.push(chunk)) break
                }
                if (!end.spoke || Ears.hold) {
                    Ears.status = "Chaqirildi, lekin buyruq eshitilmadi"
                    continue
                }
                // Ikkinchi, asosiy elak: chaqiruv va buyruq birga, ovoz ko'p bo'lgani uchun aniqroq.
                val like = VoicePrint.likeness(owner, voice.print.of(join(head.takeLast(12) + body)))
                if (like < if (strict) VoicePrint.STRICT else VoicePrint.NORMAL) {
                    Ears.status = "Begona ovoz: e'tiborsiz qoldirildi (%.2f)".format(like)
                    beep(ToneGenerator.TONE_PROP_NACK)
                    continue
                }
                Ears.status = "Ovozingiz tanildi (%.2f)".format(like)
                val mode = HandsFree.of(quick.text("mode"))
                if (mode == HandsFree.OFF) break
                if (mode == HandsFree.FULL) Ears.trustedUntil = SystemClock.elapsedRealtime() + 60_000
                val pcm = join(body)
                val front = Ears.front
                if (front != null) {
                    r.release()
                    rec = null
                    main.post { front(pcm) }
                    // Oyna javob berayotganda o'z ovozini chaqiruv deb o'ylamasin.
                    Thread.sleep(1500)
                } else {
                    r.release()
                    rec = null
                    answer(quick, mode, pcm)
                }
                wake.reset()
            }
        } catch (e: InterruptedException) {
            // to'xtatildi
        } catch (e: Throwable) {
            Ears.status = "Tinglash to'xtadi: ${e.javaClass.simpleName}"
        } finally {
            rec?.release()
            voice?.close()
            if (lock.isHeld) lock.release()
            Ears.running = false
            main.post(::stopSelf)
        }
    }

    @SuppressLint("MissingPermission")
    private fun microphone(): AudioRecord {
        val min = AudioRecord.getMinBufferSize(WakeDetector.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, WakeDetector.RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, WakeDetector.RATE * 2),
        )
        if (r.state == AudioRecord.STATE_INITIALIZED) r.startRecording()
        return r
    }

    private fun fill(r: AudioRecord, b: ShortArray): Boolean {
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) return false
        var at = 0
        while (at < b.size && alive) {
            val n = r.read(b, at, b.size - at)
            if (n <= 0) return false
            at += n
        }
        return at == b.size
    }

    private fun join(l: List<ShortArray>): ShortArray {
        val o = ShortArray(l.sumOf { it.size })
        var at = 0
        for (c in l) {
            c.copyInto(o, at)
            at += c.size
        }
        return o
    }

    private fun beep(tone: Int) {
        runCatching {
            val t = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60)
            t.startTone(tone, 120)
            Thread.sleep(150)
            t.release()
        }
    }

    // ---------------------------------------------------------------- qulflangan holatda javob

    private fun answer(quick: Quick, mode: HandsFree, pcm: ShortArray) {
        val client = quick.text("apikey")?.let { GeminiHttp(it) }
        val model = quick.text("model") ?: ""
        http = client
        val vault = Vault(this)
        try {
            val heard = Hear.text(this, pcm, client, model)
            if (heard == null) {
                beep(ToneGenerator.TONE_PROP_NACK)
                return
            }
            if (mode == HandsFree.FULL) vault.unlockByVoice(quick)
            val full = mode == HandsFree.FULL && vault.open
            val phone = AndroidPhone(this, object : AndroidPhone.Host {
                override fun contactsAllowed() = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
                override fun choose(title: String, options: List<String>): Int = throw Refused("bir nechta moslik bor; ekranda tanlash kerak. continue_on_screen ishlat.")
            })
            var toScreen = false
            val all = PhoneTools.all(phone) { LocalDateTime.now() } +
                if (full) BasicTools.notes(Notes({ vault.read("notes") }, { vault.write("notes", it) })) else emptyList()
            val tools = (if (full) mode else HandsFree.LIMITED).tools(all) + Tool(
                "continue_on_screen", "Ekranda davom etish",
                "Vositalaring yetmasa (qo'ng'iroq, SMS, budilnik, eslatma va boshqalar), so'rovni ekranda davom ettirish uchun bildirishnoma chiqaradi.",
                Risk.SAFE,
            ) {
                toScreen = true
                "Bildirishnoma chiqadi. Foydalanuvchiga telefonni ochib davom etishini ayt."
            }
            if (SystemClock.elapsedRealtime() - talkAt > 300_000) talk = Conversation()
            val agent = Agent(
                Model { (client ?: throw ModelException("Bu savolga suhbat modeli kerak, u esa sozlanmagan.")).send(model, it) }, ToolRegistry(tools), (if (full) mode else HandsFree.LIMITED).approver(),
                { Prompt.system(ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm (EEEE), VV")), true) + if (full) "" else LOCKED },
                cancelled = { !alive },
            )
            // Tushunilgan, lekin qulflangan holatda mumkin bo'lmagan buyruq ekranga o'tkaziladi.
            val u = Brain.understand(heard, LocalDateTime.now()).let { x ->
                if (x is Understood.Command && tools.none { it.name == x.call.name }) Understood.Command(ToolCall(null, "continue_on_screen", emptyMap())) else x
            }
            val r = (if (u != null) agent.offline(talk, heard, u) else agent.turn(talk, heard)).let {
                if (u != null && toScreen) TurnResult(it.conversation, "Buni ekranda davom ettiramiz. Bildirishnomani bosing.") else it
            }
            talk = r.conversation
            talkAt = SystemClock.elapsedRealtime()
            // Android fondagi ilovaga oyna ochishni taqiqlaydi: bir bosishlik bildirishnoma beramiz.
            val intents = phone.silent + listOfNotNull(phone.window)
            if (toScreen && intents.isEmpty()) {
                Ears.carry = heard
                tell("Davom etish uchun bosing", heard, PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS))
            }
            intents.forEachIndexed { n, i ->
                tell("Bajarish uchun bosing", heard, PendingIntent.getActivity(this, 10 + n, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS), 10 + n)
            }
            say(client, r.text)
        } catch (e: Cancelled) {
            // xizmat to'xtatildi
        } catch (e: ModelException) {
            Ears.status = e.message.orEmpty()
            beep(ToneGenerator.TONE_PROP_NACK)
            runCatching { say(null, e.message.orEmpty()) }
        } finally {
            vault.lock()
            http = null
            SpeechPack.release()
        }
    }

    private fun say(client: GeminiHttp?, text: String) {
        if (Speech.spoken(text).isEmpty()) return
        val p = Player(this)
        player = p
        try {
            val pcm = client?.let { c -> runCatching { Speech.parseAudio(c.send(Speech.TTS_MODEL, Speech.speakRequest(text))) }.getOrNull() }
            if (pcm != null) p.play(pcm) else {
                val local = LocalVoice(this)
                try {
                    local.speak(text)
                } finally {
                    local.close()
                }
            }
        } finally {
            player = null
        }
    }

    // ---------------------------------------------------------------- bildirishnoma

    private fun channels() {
        val m = getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel(QUIET, "Tinglash holati", NotificationManager.IMPORTANCE_LOW))
        m.createNotificationChannel(NotificationChannel(LOUD, "Ekranda davom etish", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun listening(): Notification = Notification.Builder(this, QUIET)
        .setSmallIcon(R.drawable.ic_mark)
        .setContentTitle("Jarvis chaqiruvni kutmoqda")
        .setContentText("Mikrofon yoniq. \"Jarvis\" deyilmaguncha ovoz telefondan chiqmaydi.")
        .setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), FLAGS))
        .addAction(
            Notification.Action.Builder(
                null, "O'chirish",
                PendingIntent.getService(this, 1, Intent(this, WakeService::class.java).setAction(STOP), FLAGS),
            ).build(),
        )
        .build()

    /** Qulf ekranida mazmuni ko'rinmaydi. */
    private fun tell(title: String, text: String, open: PendingIntent, id: Int = 2) {
        val n = Notification.Builder(this, LOUD)
            .setSmallIcon(R.drawable.ic_mark)
            .setContentTitle(title)
            .setContentText(text)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(120_000)
            .build()
        getSystemService(NotificationManager::class.java).notify(id, n)
    }

    companion object {
        private const val STOP = "uz.jarvis.STOP"
        private const val QUIET = "tinglash"
        private const val LOUD = "davom"
        private const val EARLY = .25f
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        private const val LOCKED = "\n\nHozir Jarvis qulflangan: eslatma, suhbat tarixi va kontaktlarni ko'rmaysan. " +
            "Savollarga bemalol javob ber. Vositang yo'q amal so'ralsa, continue_on_screen ishlat."

        /** Faqat oyna ko'rinib turganda chaqiriladi: Android fonda mikrofon xizmatini boshlashga ruxsat bermaydi. */
        fun sync(c: Context) {
            val q = Quick(c)
            val want = HandsFree.of(q.text("mode")) != HandsFree.OFF && q.read("print") != null && (q.text("apikey") != null || SpeechPack.ready(c)) &&
                c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val i = Intent(c, WakeService::class.java)
            if (want && !Ears.running) runCatching { c.startForegroundService(i) } else if (!want) c.stopService(i)
        }
    }
}
