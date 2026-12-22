package uz.jarvis.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.CheckBox
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import uz.jarvis.core.Agent
import uz.jarvis.core.Approver
import uz.jarvis.core.AuditEntry
import uz.jarvis.core.Backup
import uz.jarvis.core.BackupException
import uz.jarvis.core.Brain
import uz.jarvis.core.BasicTools
import uz.jarvis.core.Cancelled
import uz.jarvis.core.Conversation
import uz.jarvis.core.Decision
import uz.jarvis.core.Gemini
import uz.jarvis.core.HandsFree
import uz.jarvis.core.Json
import uz.jarvis.core.Look
import uz.jarvis.core.Model
import uz.jarvis.core.ModelException
import uz.jarvis.core.Mood
import uz.jarvis.core.Notes
import uz.jarvis.core.Outcome
import uz.jarvis.core.PhoneTools
import uz.jarvis.core.Prompt
import uz.jarvis.core.Proposal
import uz.jarvis.core.Speech
import uz.jarvis.core.ToolRegistry
import uz.jarvis.core.VoicePrint
import uz.jarvis.core.Wav
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Ovoz bilan ochib bo'lmadi: oddiy yo'l (barmoq izi) taklif qilinadi. */
private class VoiceRefused : Exception()

class MainActivity : Activity() {
    private class Line(val who: String, val text: String)

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    /** Ovoz alohida oqimda: javob o'qilayotganda yangi savol kutib qolmaydi. */
    private val voice = Executors.newSingleThreadExecutor()

    /** Har qulflashda oshadi. Eski ish natijasi yangi seansga tusha olmaydi. */
    internal val session = AtomicInteger()

    private lateinit var vault: Vault
    private lateinit var notes: Notes
    private lateinit var quick: Quick
    private var look = Look.all[0]

    // Faqat ochiq holatda to'ladi, faqat asosiy oqimda ishlatiladi.
    private var conversation = Conversation()
    private val lines = ArrayList<Line>()
    private var shared: String? = null
    private var busy = false
    private var typing = false
    private var visible = false
    private var authenticating = false
    private var lastPromptEnd = 0L
    private var promptCancel: CancellationSignal? = null
    private var http: GeminiHttp? = null
    private var recorder: Recorder? = null
    private var recordStart = 0L
    private var player: Player? = null
    private var speaking: GeminiHttp? = null
    private val localVoice = lazy { LocalVoice(this) }

    // Ikkalasi ham shifrlangan baytlar: fayl tanlash oynasi ilovani qulflasa ham, saqlab turish xavfsiz.
    private var backupOut: ByteArray? = null
    private var restoreIn: ByteArray? = null

    /** Google band bo'lib matnga aylanmagan gap: qayta gapirmasdan yuborish uchun, faqat xotirada. */
    private var unheard: ByteArray? = null
    private var backupDone = false
    private var pending: CompletableFuture<*>? = null
    private var permission: CompletableFuture<Boolean>? = null
    private var graceUntil = 0L
    private val dialogs = ArrayList<Dialog>()

    private val BG get() = look.bg
    private val CARD get() = look.card
    private val MINE get() = look.mine
    private val TEXT get() = look.text
    private val MUTED get() = look.muted
    private val ACCENT get() = look.accent
    private val WARN get() = look.warn

    private lateinit var hud: HudView
    private lateinit var hudText: TextView
    private lateinit var lockHud: HudView
    private lateinit var lockView: LinearLayout
    private lateinit var lockText: TextView
    private lateinit var lockButton: Button
    private lateinit var chatView: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var send: Button
    private lateinit var banner: TextView
    private lateinit var attachment: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Crash.watch(this)
        // Oyna asosi shu yerda yaratiladi. Busiz insetsController ilovani ochilishida yiqitadi.
        window.decorView
        protect(window)
        vault = Vault(this)
        quick = Quick(this)
        look = Look.of(getSharedPreferences("korinish", MODE_PRIVATE).getString("mavzu", null))
        notes = Notes({ vault.read("notes") }, { vault.write("notes", it) })
        setContentView(build())
        window.decorView.filterTouchesWhenObscured = true
        showLocked("Suhbat va kalitlar shifrlangan.")
        if (state == null) take(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
        refresh()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        // Bekor qilingan parol oynasidan qaytish yangi oynani ochib yubormasin.
        if (!vault.open && !authenticating && SystemClock.elapsedRealtime() - lastPromptEnd > 1500) {
            if (Ears.trusted() && HandsFree.of(quick.text("mode")) == HandsFree.FULL) openWith { if (!vault.unlockByVoice(quick)) throw VoiceRefused() }
            else unlock()
        }
        WakeService.sync(this)
    }

    override fun onStop() {
        super.onStop()
        visible = false
        // Parol so'rash oynasi ham bizni to'xtatishi mumkin; u tugagach qayta tekshiriladi.
        if (authenticating) return
        // Budilnik qo'yilganda Soat ilovasi bir lahza ko'rinib yopiladi: shunga qulflanib qolmasin.
        val left = graceUntil - SystemClock.elapsedRealtime()
        if (left <= 0) lock() else main.postDelayed({ if (!visible && !authenticating) lock() }, left)
    }

    override fun onDestroy() {
        lock()
        worker.shutdown()
        voice.shutdown()
        if (localVoice.isInitialized()) localVoice.value.close()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- qulf

    /** Skrinshot, ekran yozish va ustidan chizilgan oynalarga qarshi. Dialog oynalariga ham kerak. */
    private fun protect(w: Window) {
        w.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 31) w.setHideOverlayWindows(true)
    }

    private fun lock() {
        session.incrementAndGet()
        Ears.front = null
        Ears.trustedUntil = 0
        http?.cancel()
        http = null
        recorder?.cancel()
        recorder = null
        hush()
        pending?.cancel(true)
        pending = null
        permission = null
        promptCancel?.cancel()
        promptCancel = null
        dialogs.toList().forEach { it.dismiss() }
        dialogs.clear()
        vault.lock()
        worker.execute { SpeechPack.release() }
        conversation = Conversation()
        lines.clear()
        unheard = null
        busy = false
        input.setText("")
        list.removeAllViews()
        Ears.hold = false
        showLocked("Qulflandi.")
    }

    private fun showLocked(text: String) {
        chatView.visibility = View.GONE
        lockView.visibility = View.VISIBLE
        lockText.text = text
        lockButton.text = "Ochish"
        lockButton.setOnClickListener { unlock() }
        lockButton.setOnLongClickListener(null)
    }

    private fun unlock() {
        if (authenticating) return
        if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            showLocked("Jarvis ishlashi uchun telefonda ekran qulfi (PIN, parol yoki barmoq izi) bo'lishi shart. Ma'lumotlar shu qulf bilan himoyalanadi.")
            lockButton.text = "Ekran qulfini o'rnatish"
            lockButton.setOnClickListener { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
            return
        }
        authenticate("Jarvis", "Shifrlangan suhbatni ochish") { ok ->
            if (ok) openWith { vault.unlock() }
        }
    }

    private fun openWith(open: () -> Unit) {
            val s = session.get()
            worker.execute {
                val result = runCatching {
                    open()
                    if (s != session.get()) {
                        // Ochilayotganda ilovadan chiqib ketilgan: kalit xotirada qolmasin.
                        vault.lock()
                        throw Cancelled()
                    }
                    val c = vault.read("chat")?.let(Conversation::fromJson) ?: Conversation()
                    val l = vault.read("lines")?.let(::parseLines) ?: emptyList()
                    c to l
                }
                main.post {
                    if (s != session.get()) return@post
                    result.fold({ (c, l) ->
                        conversation = c
                        lines.clear()
                        lines.addAll(l)
                        lockView.visibility = View.GONE
                        chatView.visibility = View.VISIBLE
                        refresh()
                        afterUnlock()
                    }, { e ->
                        vault.lock()
                        if (e is VoiceRefused) unlock() else damaged(e is VaultLost)
                    })
                }
            }
    }

    private fun afterUnlock() {
        if (backupDone) {
            backupDone = false
            runCatching { vault.write("backup", LocalDate.now().toString()) }
        }
        WakeService.sync(this)
        Ears.front = { pcm ->
            val key = runCatching { vault.read("apikey") }.getOrNull()
            if (visible && !busy && recorder == null && player == null && dialogs.isEmpty()) {
                heard(key, Voice.bytes(pcm), session.get())
            }
        }
        val carried = Ears.carry
        Ears.carry = null
        val key = runCatching { vault.read("apikey") }.getOrNull()
        if (restoreIn != null) restore()
        else if (carried != null) ask(key, carried, carried, null, true)
    }

    private fun damaged(lost: Boolean) {
        showLocked(
            if (lost) "Ekran qulfi o'chirilgan yoki almashtirilgani uchun eski kalit yo'q qilindi. Eski ma'lumotni ochib bo'lmaydi."
            else "Omborni ochib bo'lmadi. Qayta urinib ko'ring; takrorlansa, tugmani uzoq bosib, uni tozalash mumkin.",
        )
        if (lost) {
            lockButton.text = "Tozalab, yangidan boshlash"
            lockButton.setOnClickListener { confirmWipe() }
        } else lockButton.setOnLongClickListener { confirmWipe(); true }
    }

    private fun confirmWipe() = show(
        dialog("Hammasi o'chirilsinmi?", "Kalit, suhbat va eslatmalar o'chadi. Ortga qaytarib bo'lmaydi.")
            .setNegativeButton("Yo'q", null)
            .setPositiveButton("O'chirish") { _, _ ->
                lock()
                vault.wipe()
                quick.wipe()
                WakeService.sync(this)
                showLocked("Tozalandi.")
            },
    )

    private fun authenticate(title: String, text: String, done: (Boolean) -> Unit) {
        authenticating = true
        val s = session.get()
        val signal = CancellationSignal()
        promptCancel = signal
        fun finish(ok: Boolean) {
            if (!authenticating) return
            authenticating = false
            lastPromptEnd = SystemClock.elapsedRealtime()
            if (promptCancel === signal) promptCancel = null
            done(ok && s == session.get())
            // Autentifikatsiya paytida ilovadan chiqib ketilgan bo'lsa, ochiq qolmasin.
            main.postDelayed({ if (!visible && !authenticating) lock() }, 1000)
        }
        val p = BiometricPrompt.Builder(this)
            .setTitle(title)
            .setDescription(text)
            .setConfirmationRequired(true)
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
            .build()
        try {
            p.authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) = finish(true)
                override fun onAuthenticationError(code: Int, message: CharSequence) = finish(false)
            })
        } catch (e: RuntimeException) {
            finish(false)
        }
    }

    // ---------------------------------------------------------------- suhbat

    private fun take(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        val t = runCatching { i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() }.getOrNull()
        shared = t?.take(MAX_SHARED)?.ifBlank { null }
    }

    private fun submit() {
        val text = input.text.toString().trim()
        val extra = shared
        if (busy || !vault.open || text.isEmpty() && extra == null) return
        val key = runCatching { vault.read("apikey") }.getOrNull()
        ask(key, text.ifEmpty { "Bu matnni qisqacha tushuntir." }, text, extra, false)
    }

    /** @param typed xato bo'lsa yozish maydoniga qaytariladigan matn. */
    private fun ask(key: String?, question: String, typed: String, extra: String?, spoken: Boolean) {
        val before = conversation
        val s = session.get()
        val client = key?.let { GeminiHttp(it, ::serverBusy) }
        val model = model()
        hush()
        val phone = AndroidPhone(this, host(s))
        http = client
        busy = true
        shared = null
        input.setText("")
        add(Line(ME, if (extra == null) question else "$question\n\n[Ulashilgan matn, ${extra.length} belgi]"))
        refresh()

        worker.execute {
            val agent = Agent(
                Model { (client ?: throw ModelException("Bu savolga suhbat modeli kerak: Sozlash'da Gemini kalitini kiriting.\n\n${Brain.HELP}")).send(model, it) },
                ToolRegistry(BasicTools.notes(notes) + PhoneTools.all(phone) { LocalDateTime.now() }),
                Approver { p -> confirm(p, s) },
                { Prompt.system(ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm (EEEE), VV")), spoken) },
                { e -> main.post { if (s == session.get()) report(e) } },
                { s != session.get() },
            )
            val r = runCatching {
                // Oddiy buyruqlar telefonning o'zida tushuniladi: tez, internetsiz va limitsiz.
                val u = if (extra == null) Brain.understand(question, LocalDateTime.now()) else null
                if (u != null) agent.offline(before, question, u) else agent.turn(before, question, extra)
            }
            main.post {
                if (s != session.get()) return@post
                busy = false
                http = null
                r.fold({
                    conversation = it.conversation
                    add(Line(BOT, it.text))
                    save()
                    // Boshqa ilova ochilsa, Jarvis qulflanadi: ovoz yarmida uzilgandan ko'ra boshlanmagani yaxshi.
                    if (spoken && phone.window == null) speak(key, it.text)
                }, { e ->
                    if (e !is Cancelled) add(Line(SYS, (e as? ModelException)?.message ?: "Kutilmagan xato (${e.javaClass.simpleName})."))
                    // Yuborilmagan savol yo'qolmasin.
                    if (input.text.isEmpty()) input.setText(typed)
                    if (shared == null) shared = extra
                })
                refresh()
                launch(phone)
            }
        }
    }

    private fun launch(phone: AndroidPhone) {
        if (phone.silent.isNotEmpty()) graceUntil = SystemClock.elapsedRealtime() + 5000
        for (i in phone.silent + listOfNotNull(phone.window)) {
            val problem = try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                null
            } catch (e: ActivityNotFoundException) {
                "Bu amal uchun telefonda mos ilova topilmadi."
            } catch (e: RuntimeException) {
                "Telefon bu amalga ruxsat bermadi."
            }
            if (problem != null) {
                add(Line(SYS, problem))
                save()
                refresh()
            }
        }
    }

    internal fun host(s: Int) = object : AndroidPhone.Host {
        override fun contactsAllowed(): Boolean {
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) return true
            return await(s, false) { f ->
                permission = f
                requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), ASK_CONTACTS)
            }
        }

        override fun choose(title: String, options: List<String>): Int = await(s, -1) { f ->
            val d = AlertDialog.Builder(this@MainActivity, dialogStyle()).setTitle(title).setCancelable(false)
                .setItems(options.toTypedArray<CharSequence>()) { _, i -> f.complete(i) }
                .setNegativeButton("Bekor qilish") { _, _ -> f.complete(-1) }
                .create()
            show(d)
            f.whenComplete { _, _ -> main.post { d.dismiss() } }
        }
    }

    /** Ishchi oqimda chaqiriladi va javobni kutadi. Vaqt o'tsa yoki qulflansa: [otherwise]. */
    private fun <T> await(s: Int, otherwise: T, begin: (CompletableFuture<T>) -> Unit): T {
        val answer = CompletableFuture<T>()
        main.post {
            if (s != session.get() || isFinishing) answer.cancel(true) else {
                pending = answer
                begin(answer)
            }
        }
        return try {
            answer.get(90, TimeUnit.SECONDS)
        } catch (e: Exception) {
            answer.cancel(true)
            otherwise
        } finally {
            main.post { if (pending === answer) pending = null }
        }
    }

    internal fun confirm(p: Proposal, s: Int): Boolean = await(s, false) { approval(p, it) }

    private fun approval(p: Proposal, answer: CompletableFuture<Boolean>) {
        val strong = p.decision == Decision.BIOMETRIC
        val body = buildString {
            for ((k, v) in p.details) append(k).append(":\n").append(v).append("\n\n")
            if (p.tainted) append("⚠ Suhbatda boshqa ilovadan kelgan matn bor. Bu amalni o'zingiz so'raganingizga ishonch hosil qiling.")
        }.trim()
        val d = dialog(p.title, body)
            .setCancelable(false)
            .setNegativeButton("Rad etish") { _, _ -> answer.complete(false) }
            .setPositiveButton(if (strong) "Barmoq izi bilan tasdiqlash" else "Tasdiqlash", null)
            .create()
        show(d)
        answer.whenComplete { _, _ -> main.post { d.dismiss() } }
        val yes = d.getButton(AlertDialog.BUTTON_POSITIVE)
        yes.filterTouchesWhenObscured = true
        // Yozib turgan barmoq tasodifan bosib yubormasin.
        yes.isEnabled = false
        main.postDelayed({ yes.isEnabled = true }, 700)
        yes.setOnClickListener {
            if (!strong) answer.complete(true)
            else authenticate(p.title, "Amalni tasdiqlash") { ok -> if (ok) answer.complete(true) }
        }
    }

    private fun report(e: AuditEntry) {
        val how = when (e.outcome) {
            Outcome.DONE -> "✓"
            Outcome.DENIED -> "rad etildi"
            Outcome.REJECTED -> "himoya to'xtatdi"
            Outcome.FAILED -> "xato"
        }
        add(Line(SYS, listOf(e.title, e.detail, how).filter { it.isNotEmpty() }.joinToString(" · ")))
        refresh()
    }

    private fun add(l: Line) {
        lines.add(l)
        while (lines.size > MAX_LINES) lines.removeAt(0)
    }

    private fun save() {
        val ok = runCatching {
            vault.write("chat", conversation.toJson())
            vault.write("lines", Json.write(lines.map { mapOf("w" to it.who, "t" to it.text) }))
        }.isSuccess
        if (!ok) add(Line(SYS, "Suhbatni saqlab bo'lmadi."))
    }

    private fun parseLines(s: String): List<Line> =
        (Json.parse(s) as List<*>).map { it as Map<*, *> }.map { Line(it["w"] as String, it["t"] as String) }

    private fun model() = runCatching { vault.read("model") }.getOrNull() ?: DEFAULT_MODEL

    // ---------------------------------------------------------------- ovoz

    /** Pastdagi bitta tugma: gapirish, tugatish, to'xtatish yoki yuborish. */
    private fun action() {
        when {
            recorder != null -> recorder?.stop()
            player != null || speaking != null -> {
                hush()
                refresh()
            }
            input.text.isNotBlank() || shared != null -> submit()
            !busy -> listen()
        }
    }

    private fun listen() {
        val key = runCatching { vault.read("apikey") }.getOrNull()
        if (key == null && !SpeechPack.ready(this)) {
            add(Line(SYS, "Ovozni tushunish uchun Sozlash'da oflayn nutq modelini yuklang (kalit kerak emas) yoki Gemini kalitini kiriting. Yozma buyruqlar hozir ham ishlaydi."))
            refresh()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), ASK_MIC)
            return
        }
        val s = session.get()
        val r = Recorder(level = { hud.level = it })
        recorder = r
        recordStart = SystemClock.elapsedRealtime()
        Ears.hold = true
        r.start { pcm -> main.post { if (recorder === r) heard(key, pcm, s) } }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tick(r)
    }

    private fun tick(r: Recorder) {
        if (recorder !== r) return
        actionLabel()
        main.postDelayed({ tick(r) }, 500)
    }

    private fun heard(key: String?, pcm: ByteArray?, s: Int) {
        recorder = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (s != session.get()) return
        if (pcm == null || pcm.size < Recorder.RATE) {
            add(Line(SYS, if (pcm == null) "Mikrofondan yozib bo'lmadi. Boshqa ilova band qilgan bo'lishi mumkin." else "Yozuv juda qisqa. Gapirib bo'lgach, \"Tugatish\"ni bosing."))
            refresh()
            return
        }
        val client = key?.let { GeminiHttp(it, ::serverBusy) }
        val model = model()
        http = client
        busy = true
        refresh()
        worker.execute {
            val r = runCatching { Hear.text(this, Voice.shorts(pcm), client, model) }
            main.post {
                if (s != session.get()) return@post
                busy = false
                http = null
                val text = r.getOrNull()
                unheard = if (r.isFailure) pcm else null
                if (text != null) ask(key, text, text, null, true) else {
                    val e = r.exceptionOrNull()
                    add(Line(SYS, if (e == null) "Gapingizni tushunmadim. Yana bir marta ayting." else (e as? ModelException)?.message ?: "Ovozni o'qib bo'lmadi."))
                    refresh()
                }
            }
        }
    }

    /** Ishchi oqimda chaqiriladi. */
    private fun serverBusy() {
        main.post { if (busy) hudText.text = "Google band, qayta urinyapman…" }
    }

    private fun speak(key: String?, text: String) {
        if (Speech.spoken(text).isEmpty()) return
        hush()
        val client = key?.let { GeminiHttp(it, ::serverBusy) }
        val p = Player(this) { hud.level = it }
        speaking = client
        player = p
        refresh()
        voice.execute {
            val e = runCatching {
                val pcm = client?.let { c -> runCatching { Speech.parseAudio(c.send(Speech.TTS_MODEL, Speech.speakRequest(text))) }.getOrNull() }
                if (pcm != null) p.play(pcm)
                else if (player === p && !localVoice.value.speak(text)) throw ModelException("Telefonda o'zbek yoki turk ovozi topilmadi.")
            }.exceptionOrNull()
            main.post {
                // Boshqa javob boshlangan yoki to'xtatilgan bo'lsa, bu natija kerak emas.
                if (player !== p) return@post
                player = null
                speaking = null
                if (e != null) add(Line(SYS, "Javobni ovozda o'qib bo'lmadi. ${(e as? ModelException)?.message ?: ""}".trim()))
                refresh()
            }
        }
    }

    private fun hush() {
        player?.stop()
        player = null
        speaking?.cancel()
        speaking = null
        if (localVoice.isInitialized()) localVoice.value.stop()
    }

    private fun actionLabel() {
        Ears.hold = recorder != null || player != null
        hud.mood = when {
            recorder != null -> Mood.LISTENING
            player != null -> Mood.SPEAKING
            busy -> Mood.THINKING
            else -> Mood.IDLE
        }
        hudText.text = when (hud.mood) {
            Mood.LISTENING -> "Tinglayapman"
            Mood.SPEAKING -> "Gapiryapman"
            Mood.THINKING -> "O'ylayapman"
            else -> if (Ears.running) "\"Jarvis\" deb chaqiring" else "Tayyorman"
        }
        val t = when {
            recorder != null -> {
                val n = ((SystemClock.elapsedRealtime() - recordStart) / 1000).toInt()
                "Tugatish %d:%02d".format(n / 60, n % 60)
            }
            player != null -> "To'xtatish"
            input.text.isNotBlank() || shared != null -> "Yuborish"
            else -> "Gapirish"
        }
        if (send.text.toString() != t) send.text = t
        val on = !busy || recorder != null || player != null
        send.isEnabled = on
        send.alpha = if (on) 1f else 0.4f
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, names, results)
        if (code == ASK_CONTACTS) {
            permission?.complete(results.firstOrNull() == PackageManager.PERMISSION_GRANTED)
            permission = null
            return
        }
        if (code != ASK_MIC || !vault.open) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen()
        else {
            add(Line(SYS, "Gapirish uchun mikrofon ruxsati kerak. Uni telefon Sozlamalari → Ilovalar → Jarvis bo'limida yoqish mumkin. Yozib so'rash ruxsatsiz ham ishlaydi."))
            refresh()
        }
    }

    // ---------------------------------------------------------------- zaxira

    private fun backup() {
        val password = field("Zaxira paroli").apply {
            // Ko'rinib turadi: foydalanuvchi uni saqlab qo'yishi kerak. Ekran yozuvdan himoyalangan.
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            setText(Backup.newPassword())
        }
        val problem = label("", 14f, WARN)
        val box = column().apply {
            setPadding(dp(24), dp(12), dp(24), 0)
            addView(label("Eslatmalar va suhbat shu parol bilan shifrlanadi. Faylni Google Drive yoki boshqa joyga saqlash mumkin.\n\nAvval parolni nusxalab, parol menejeriga saqlang: usiz zaxirani hech kim ocha olmaydi. Ilovadan chiqsangiz bu oyna yopiladi; qaytib oching va saqlagan parolingizni shu yerga qo'ying. Gemini kaliti zaxiraga kirmaydi.", 14f, MUTED))
            addView(password, gap(12))
            addView(problem, gap(8))
        }
        val d = AlertDialog.Builder(this, dialogStyle()).setTitle("Zaxira nusxa").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Parolni saqladim, davom etish", null).setNegativeButton("Yopish", null).create()
        show(d)
        val yes = d.getButton(AlertDialog.BUTTON_POSITIVE)
        yes.setOnClickListener {
            val p = password.text.toString().trim()
            if (p.length < Backup.MIN_PASSWORD) {
                problem.text = "Parol kamida ${Backup.MIN_PASSWORD} belgi bo'lsin."
                return@setOnClickListener
            }
            yes.isEnabled = false
            problem.text = "Shifrlanmoqda…"
            val s = session.get()
            worker.execute {
                val r = runCatching {
                    Backup.seal(p.toCharArray(), Backup.pack(notes.all().map { it.text }, vault.read("chat"), vault.read("lines")))
                }
                main.post {
                    if (s != session.get()) return@post
                    val b = r.getOrNull()
                    if (b == null) {
                        yes.isEnabled = true
                        problem.text = "Zaxira tayyorlab bo'lmadi."
                        return@post
                    }
                    d.dismiss()
                    backupOut = b
                    pick(
                        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "Jarvis-zaxira-${LocalDate.now()}.jbk"),
                        SAVE_FILE,
                    )
                }
            }
        }
    }

    private fun pick(i: Intent, code: Int) {
        try {
            startActivityForResult(i, code)
        } catch (e: RuntimeException) {
            backupOut = null
            toast("Telefonda fayl tanlash oynasi topilmadi.")
        }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val uri = data?.data
        when (code) {
            SAVE_FILE -> {
                val b = backupOut
                backupOut = null
                if (result != RESULT_OK || uri == null) return
                if (b == null) toast("Zaxira saqlanmadi: ilova qayta ishga tushgan. Yana urinib ko'ring.") else writeBackup(uri, b)
            }
            OPEN_FILE -> if (result == RESULT_OK && uri != null) readBackup(uri)
        }
    }

    private fun writeBackup(uri: Uri, b: ByteArray) = voice.execute {
        // Yozib bo'lgach qayta o'qiladi: yarim yozilgan zaxira "tayyor" deyilmasin.
        val ok = runCatching {
            // Ayrim bulutli ilovalar "wt" rejimini qo'llamaydi; fayl yangi, shuning uchun "w" ham to'g'ri.
            val out = runCatching { contentResolver.openOutputStream(uri, "wt") }.getOrNull() ?: contentResolver.openOutputStream(uri, "w")
            out!!.use { it.write(b) }
            contentResolver.openInputStream(uri)!!.use { it.readBytes() }.contentEquals(b)
        }.getOrDefault(false)
        main.post {
            toast(if (ok) "Zaxira saqlandi va tekshirildi." else "Zaxira to'liq saqlanmadi. Boshqa joyni tanlab, qayta urinib ko'ring.")
            if (ok) {
                backupDone = true
                if (vault.open && lockView.visibility == View.GONE) afterUnlock()
            }
        }
    }

    private fun readBackup(uri: Uri) = voice.execute {
        val b = runCatching {
            contentResolver.openInputStream(uri)!!.use { s ->
                val o = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16_384)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    check(o.size() <= Backup.MAX_SIZE)
                }
                o.toByteArray()
            }
        }.getOrNull()
        main.post {
            if (b == null) toast("Faylni o'qib bo'lmadi.") else {
                restoreIn = b
                // Aks holda qulf ochilgach davom etadi.
                if (vault.open && lockView.visibility == View.GONE) restore()
            }
        }
    }

    private fun restore() {
        val b = restoreIn ?: return
        restoreIn = null
        val password = field("Zaxira paroli").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        val problem = label("", 14f, WARN)
        val box = column().apply {
            setPadding(dp(24), dp(12), dp(24), 0)
            addView(label("Hozirgi ma'lumot o'chmaydi: yetishmayotgan eslatmalar qo'shiladi. Suhbat faqat hozirgisi bo'sh bo'lsa tiklanadi.", 14f, MUTED))
            addView(password, gap(12))
            addView(problem, gap(8))
        }
        val d = AlertDialog.Builder(this, dialogStyle()).setTitle("Zaxiradan tiklash").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Tiklash", null).setNegativeButton("Yopish", null).create()
        show(d)
        val yes = d.getButton(AlertDialog.BUTTON_POSITIVE)
        yes.setOnClickListener {
            val p = password.text.toString().trim().toCharArray()
            yes.isEnabled = false
            problem.text = "Ochilmoqda…"
            val s = session.get()
            val chatEmpty = lines.isEmpty() && conversation.contents.isEmpty()
            worker.execute {
                val r = runCatching {
                    val c = Backup.unpack(Backup.open(p, b))
                    // Avval hammasi tekshiriladi, keyin yoziladi.
                    val chat = c.chat?.let(Conversation::fromJson)
                    val old = c.lines?.let(::parseLines).orEmpty()
                    Triple(notes.merge(c.notes), chat, old)
                }
                main.post {
                    if (s != session.get()) return@post
                    r.fold({ (added, chat, old) ->
                        d.dismiss()
                        if (chatEmpty && chat != null) {
                            conversation = chat
                            lines.addAll(old)
                        }
                        add(Line(SYS, "Zaxiradan tiklandi: $added ta yangi eslatma."))
                        save()
                        refresh()
                    }, { e ->
                        yes.isEnabled = true
                        problem.text = (e as? BackupException)?.message ?: "Tiklab bo'lmadi."
                    })
                }
            }
        }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    // ---------------------------------------------------------------- sozlamalar

    private fun settings() {
        val hasKey = runCatching { vault.read("apikey") }.getOrNull() != null
        val key = field(if (hasKey) "Kalit saqlangan. Almashtirish uchun yozing" else "Gemini API kaliti")
        key.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val name = field("Model")
        name.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        name.setText(model())
        val problem = label("", 14f, WARN)
        val style = button("Ko'rinish: ${look.title}", false)
        val hands = button("Qo'lsiz rejim va ovozim", false)
        val packText = label("", 14f, MUTED)
        val pack = button("", !SpeechPack.ready(this))
        val probe = button("Gemini aloqasini tekshirish", false)
        val save = button("Zaxira nusxa olish", false)
        val open = button("Zaxiradan tiklash", false)
        val box = column().apply {
            setPadding(dp(24), dp(12), dp(24), 0)
            addView(label("Buyruqlar kalitsiz ham ishlaydi. Erkin suhbat uchun Gemini kaliti kerak: uni aistudio.google.com saytida olasiz. U shu telefonda shifrlab saqlanadi va faqat Google serveriga yuboriladi. Bepul tarifda Google yozganlaringizdan xizmatini yaxshilash uchun foydalanishi mumkin.", 14f, MUTED))
            addView(key, gap(12))
            addView(name, gap(12))
            addView(problem, gap(8))
            addView(packText, gap(8))
            addView(pack, gap(4))
            if (hasKey) addView(probe, gap(4))
            addView(style, gap(4))
            addView(hands, gap(4))
            addView(label(lastBackup(), 14f, MUTED), gap(12))
            addView(save, gap(4))
            addView(open, gap(4))
            Crash.last(context)?.let { report ->
                addView(button("Oxirgi xato hisobotini nusxalash", false).apply {
                    setOnClickListener {
                        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Jarvis xatosi", report))
                        Crash.clear(context)
                        toast("Nusxalandi. Unda shaxsiy ma'lumot yo'q, faqat xato joyi.")
                    }
                }, gap(4))
            }
        }
        val d = AlertDialog.Builder(this, dialogStyle())
            .setTitle("Sozlamalar")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Saqlash", null)
            .setNegativeButton("Yopish", null)
            .setNeutralButton("Hammasini o'chirish") { _, _ -> confirmWipe() }
            .create()
        show(d)
        fun packState() {
            if (!d.isShowing) return
            val p = SpeechPack.progress
            packText.text = when {
                p != null -> "Oflayn nutq modeli yuklanmoqda: $p%. Jarvis'dan chiqib tursangiz ham davom etadi, lekin tizim to'xtatsa, qayta bosing."
                SpeechPack.ready(this) -> "Oflayn nutq modeli o'rnatilgan: ovozli buyruqlar internetsiz ishlaydi."
                else -> SpeechPack.problem ?: "Ovozli buyruqlar internetsiz va kalitsiz ishlashi uchun nutq modelini bir marta yuklang (365 MB, Wi-Fi tavsiya etiladi)."
            }
            pack.text = if (SpeechPack.ready(this)) "Oflayn modelni o'chirish" else if (p != null) "Yuklanmoqda…" else "Oflayn nutq modelini yuklash"
            pack.isEnabled = p == null
            if (p != null) main.postDelayed(::packState, 700)
        }
        packState()
        pack.setOnClickListener {
            if (SpeechPack.ready(this)) SpeechPack.delete(this) else SpeechPack.download(this)
            main.postDelayed(::packState, 200)
        }
        probe.setOnClickListener {
            val k = runCatching { vault.read("apikey") }.getOrNull() ?: return@setOnClickListener
            probe.isEnabled = false
            problem.text = "Tekshirilmoqda…"
            val m = model()
            voice.execute {
                val report = GeminiHttp(k).probe(m)
                main.post {
                    problem.text = report
                    probe.isEnabled = true
                }
            }
        }
        style.setOnClickListener {
            d.dismiss()
            looks()
        }
        hands.setOnClickListener {
            d.dismiss()
            handsFree()
        }
        save.setOnClickListener {
            d.dismiss()
            backup()
        }
        open.setOnClickListener {
            d.dismiss()
            pick(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), OPEN_FILE)
        }
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val k = key.text.toString().trim()
            val m = name.text.toString().trim()
            when {
                k.isNotEmpty() && !KEY.matches(k) -> problem.text = "Kalit to'liq nusxalanmaganga o'xshaydi."
                k.isEmpty() && !hasKey -> d.dismiss()
                !Gemini.validModel(m) -> problem.text = "Model nomi noto'g'ri."
                else -> {
                    val ok = runCatching {
                        if (k.isNotEmpty()) vault.write("apikey", k)
                        vault.write("model", m)
                        if (HandsFree.of(quick.text("mode")) != HandsFree.OFF) shareKey()
                    }.isSuccess
                    if (ok) d.dismiss() else problem.text = "Saqlab bo'lmadi."
                }
            }
        }
    }

    // ---------------------------------------------------------------- ko'rinish tanlash

    private fun looks() {
        val box = column().apply { setPadding(dp(12), dp(8), dp(12), dp(8)) }
        val d = AlertDialog.Builder(this, dialogStyle()).setTitle("Ko'rinish").setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("Yopish", null).create()
        for (k in Look.all) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = round(k.bg, 14).apply { setStroke(dp(if (k.id == look.id) 3 else 1), if (k.id == look.id) k.accent else k.card) }
                addView(HudView(context, k), LinearLayout.LayoutParams(dp(84), dp(84)))
                addView(column().apply {
                    addView(label(k.title, 17f, k.accent))
                    addView(label(k.about, 14f, k.muted))
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
                contentDescription = "${k.title}. ${k.about}" + if (k.id == look.id) ". Tanlangan" else ""
                setOnClickListener {
                    d.dismiss()
                    wear(k)
                }
            }
            box.addView(row, gap(8))
        }
        show(d)
    }

    private fun wear(k: Look) {
        look = k
        getSharedPreferences("korinish", MODE_PRIVATE).edit().putString("mavzu", k.id).apply()
        val draft = input.text.toString()
        setContentView(build())
        window.decorView.filterTouchesWhenObscured = true
        input.setText(draft)
        if (vault.open) {
            lockView.visibility = View.GONE
            refresh()
        } else showLocked("Qulflandi.")
    }

    // ---------------------------------------------------------------- qo'lsiz rejim

    private fun shareKey() {
        vault.read("apikey")?.let { quick.write("apikey", it) }
        quick.write("model", model())
    }

    private fun handsFree() {
        val now = HandsFree.of(quick.text("mode"))
        val trained = quick.read("print") != null
        val group = RadioGroup(this)
        val names = listOf(
            HandsFree.OFF to "O'chiq\nMikrofon faqat \"Gapirish\" bosilganda ishlaydi.",
            HandsFree.LIMITED to "Cheklangan (tavsiya)\n\"Jarvis\" desangiz savolga javob beradi, chiroq, ovoz va batareya bilan ishlaydi. Qolganiga barmoq izi kerak.",
            HandsFree.FULL to "Ovoz bilan to'liq\nOvozingiz eslatma va suhbatni ham ochadi. Ovozingiz yozuvi yoki nusxasi ham ochishi mumkin.",
        )
        val ids = names.associate { (m, t) ->
            val b = RadioButton(this).apply {
                id = View.generateViewId()
                text = t
                textSize = 15f
                setTextColor(TEXT)
                setPadding(dp(8), dp(8), 0, dp(8))
                isChecked = m == now
            }
            group.addView(b, gap(4))
            b.id to m
        }
        val strict = CheckBox(this).apply {
            text = "Ovozni qattiqroq tekshirish (begona kamroq o'tadi, sizni ham ba'zan tanimasligi mumkin)"
            textSize = 14f
            minHeight = dp(48)
            setTextColor(TEXT)
            isChecked = quick.text("strict") == "1"
        }
        val teach = button(if (trained) "Ovozimni qayta o'rgatish" else "Ovozimni o'rgatish", !trained)
        val problem = label(if (now != HandsFree.OFF) "Holat: ${Ears.status.ifEmpty { if (Ears.running) "tinglayapti" else "to'xtagan" }}" else "", 14f, WARN)
        val box = column().apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(label("Chaqiruv so'zi telefonning o'zida taniladi. Mikrofon doim yoniq turadi va batareya ko'proq sarflanadi.", 14f, MUTED))
            addView(group, gap(8))
            addView(strict, gap(8))
            addView(teach, gap(12))
            addView(problem, gap(8))
        }
        val d = AlertDialog.Builder(this, dialogStyle()).setTitle("Qo'lsiz rejim").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Saqlash", null).setNegativeButton("Yopish", null).create()
        show(d)
        teach.setOnClickListener {
            d.dismiss()
            teach()
        }
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val mode = ids[group.checkedRadioButtonId] ?: HandsFree.OFF
            val need = listOfNotNull(
                Manifest.permission.RECORD_AUDIO,
                if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null,
            ).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            when {
                mode != HandsFree.OFF && quick.read("print") == null -> problem.text = "Avval ovozingizni o'rgating."
                mode != HandsFree.OFF && Manifest.permission.RECORD_AUDIO in need -> {
                    problem.text = "Mikrofonga ruxsat bering va yana \"Saqlash\"ni bosing."
                    requestPermissions(need.toTypedArray(), ASK_HANDS)
                }
                mode != HandsFree.OFF && runCatching { vault.read("apikey") }.getOrNull() == null && !SpeechPack.ready(this) -> problem.text = "Avval oflayn nutq modelini yuklang yoki Gemini kalitini kiriting."
                else -> {
                    if (mode != HandsFree.OFF && need.isNotEmpty()) requestPermissions(need.toTypedArray(), ASK_HANDS)
                    runCatching { quick.write("strict", if (strict.isChecked) "1" else "0") }
                    d.dismiss()
                    if (mode == HandsFree.FULL && now != HandsFree.FULL) warnFull() else apply(mode)
                }
            }
        }
    }

    private fun warnFull() = show(
        dialog(
            "Ovoz qulf o'rnini bosadimi?",
            "Bu rejimda ovozingiz tanilsa, eslatmalar, suhbat va kontaktlar barmoq izisiz ochiladi.\n\n" +
                "Ovozingiz yozib olingan yoki sun'iy yasalgan bo'lsa, begona ham ochishi mumkin. Ma'lumot kaliti ham telefonda kuchsizroq himoyada turadi.\n\n" +
                "Telefonning o'z qulfi o'zgarmaydi. Barcha eslatmalarni o'chirish kabi amallar baribir barmoq izi so'raydi. Istalgan payt o'chirib qo'yish mumkin.",
        ).setNegativeButton("Bekor qilish", null)
            .setPositiveButton("Tushundim, yoqish") { _, _ ->
                authenticate("Ovoz bilan to'liq rejim", "Yoqishni tasdiqlang") { ok -> if (ok) apply(HandsFree.FULL) }
            },
    )

    private fun apply(mode: HandsFree) {
        val ok = runCatching {
            stopService(Intent(this, WakeService::class.java))
            if (mode == HandsFree.FULL) vault.allowVoice(quick) else quick.delete(Vault.VOICE)
            if (mode == HandsFree.OFF) {
                quick.delete("apikey")
                quick.delete("model")
            } else shareKey()
            quick.write("mode", mode.id)
        }.isSuccess
        if (!ok) {
            quick.delete(Vault.VOICE)
            quick.delete("apikey")
            runCatching { quick.write("mode", HandsFree.OFF.id) }
            toast("Qo'lsiz rejimni yoqib bo'lmadi.")
        }
        // Eski xizmat mikrofonni bo'shatishi uchun.
        restartEars(0)
        if (ok) toast(if (mode == HandsFree.OFF) "Qo'lsiz rejim o'chirildi." else "Yoqildi. \"Jarvis\" deb chaqirib ko'ring.")
    }

    /** Eski xizmat to'liq to'xtaguncha kutadi: aks holda yangisi boshlanmay qolardi. */
    private fun restartEars(n: Int) {
        main.postDelayed({
            if (Ears.running && n < 30) restartEars(n + 1) else {
                if (visible) WakeService.sync(this)
                main.postDelayed({ if (vault.open) actionLabel() }, 800)
            }
        }, 400)
    }

    /** Olti marta "Jarvis" va uch gap: chaqiruvni tekshirish va ovoz izi uchun. */
    private fun teach() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), ASK_HANDS)
            toast("Mikrofonga ruxsat bering va qayta bosing.")
            return
        }
        val tasks = List(6) { "Jarvis" } + listOf(
            "Bugun havo qanday bo'ladi va soyabon olishim kerakmi?",
            "Ertaga ertalab soat yettida meni uyg'otib qo'y.",
            "Mening ovozimni eslab qol, begonalarga javob berma.",
        )
        val clips = ArrayList<ByteArray>()
        val step = label("", 14f, MUTED)
        val phrase = label("", 24f, ACCENT)
        val note = label("Tinch joyda, odatdagi ovozingizda gapiring. Telefonni har xil masofada tuting.", 14f, MUTED)
        val rec = button("Yozish", true)
        val box = column().apply {
            setPadding(dp(24), dp(8), dp(24), dp(8))
            addView(step)
            addView(phrase, gap(8))
            addView(note, gap(12))
            addView(rec, gap(16))
        }
        val d = AlertDialog.Builder(this, dialogStyle()).setTitle("Ovozimni o'rgatish").setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("Bekor qilish", null).setCancelable(false).create()
        fun next() {
            step.text = "${clips.size + 1} / ${tasks.size}"
            phrase.text = tasks[clips.size]
            rec.text = "Yozish"
            rec.isEnabled = true
        }
        show(d)
        next()
        val s = session.get()
        rec.setOnClickListener {
            rec.isEnabled = false
            rec.text = "Ayting…"
            Ears.hold = true
            var top = 0f
            val r = Recorder(if (clips.size < 6) 2 else 5) { if (it > top) top = it }
            recorder = r
            main.postDelayed({
                if (recorder === r && s == session.get()) r.start { pcm ->
                    main.post {
                        if (recorder !== r) return@post
                        recorder = null
                        actionLabel()
                        if (s != session.get() || !d.isShowing) return@post
                        if (pcm == null || top < .35f) {
                            note.text = "Yaxshi eshitilmadi. Tugmani bosib, darhol gapiring."
                            next()
                        } else {
                            clips += pcm
                            note.text = "Qabul qilindi."
                            if (clips.size < tasks.size) next() else {
                                rec.text = "Hisoblanmoqda…"
                                learn(clips, d, note, s)
                            }
                        }
                    }
                }
            }, 250)
        }
        d.setOnDismissListener {
            dialogs.remove(d)
            recorder?.cancel()
            recorder = null
            if (vault.open) actionLabel()
        }
    }

    private fun learn(clips: List<ByteArray>, d: Dialog, note: TextView, s: Int) = worker.execute {
        val r = runCatching {
            Voice(this).use { v ->
                val pcm = clips.map(Voice::shorts)
                val prints = listOf(pcm[0] + pcm[1] + pcm[2], pcm[3] + pcm[4] + pcm[5]).map(v.print::of) + pcm.drop(6).map(v.print::of)
                val mean = VoicePrint.average(prints)
                if (prints.minOf { VoicePrint.likeness(mean, it) } < .55f) throw ModelException("Yozuvlar bir-biriga o'xshamadi: shovqin yoki boshqa ovoz aralashgan. Tinchroq joyda qaytaring.")
                val scores = pcm.take(6).map(v.detector::best).sorted()
                // Talaffuzingiz modelga notanishroq bo'lsa, sezgirlik oshiriladi, lekin chegaradan pastga tushmaydi.
                val limit = minOf(Voice.WAKE, scores[1] - .5f).coerceAtLeast(Voice.WAKE_MIN)
                quick.write("print", Voice.pack(mean))
                quick.write("wake", limit.toString())
                scores.count { it > limit }
            }
        }
        main.post {
            if (s != session.get() || !d.isShowing) return@post
            r.fold({ n ->
                d.dismiss()
                show(
                    dialog("Ovozingiz saqlandi", "\"Jarvis\" so'zi 6 tadan $n tasida tanildi." + if (n < 4) " Bu kam: aniqroq aytib, qayta o'rgatib ko'ring." else "")
                        .setPositiveButton("Davom etish") { _, _ -> handsFree() },
                )
            }, { e ->
                note.text = (e as? ModelException)?.message ?: "Ovoz modelini ishga tushirib bo'lmadi (${e.javaClass.simpleName})."
            })
        }
    }

    private fun lastBackup(): String {
        val d = runCatching { vault.read("backup") }.getOrNull()
        return if (d == null) "Zaxira hali olinmagan. Telefon yo'qolsa yoki ilova o'chirilsa, ma'lumot tiklanmaydi." else "Oxirgi zaxira: $d"
    }

    private fun clearChat() {
        if (busy) return
        show(
            dialog("Suhbat tozalansinmi?", "Eslatmalar saqlanib qoladi.")
                .setNegativeButton("Yo'q", null)
                .setPositiveButton("Tozalash") { _, _ ->
                    conversation = Conversation()
                    lines.clear()
                    save()
                    refresh()
                },
        )
    }

    // ---------------------------------------------------------------- ko'rinish

    private fun build(): View {
        window.decorView.windowInsetsController?.setSystemBarsAppearance(if (look.light) LIGHT_BARS else 0, LIGHT_BARS)
        lockHud = HudView(this, look).apply {
            mood = Mood.LOCKED
            setOnClickListener { lockButton.performClick() }
            contentDescription = "Ochish"
        }
        hud = HudView(this, look).apply {
            setOnClickListener { action() }
            contentDescription = "Gapirish yoki to'xtatish"
        }
        hudText = label("", 13f, MUTED).apply {
            gravity = Gravity.CENTER
            if (look.mono) typeface = Typeface.MONOSPACE
        }
        lockText = label("", 16f, MUTED).apply { gravity = Gravity.CENTER }
        lockButton = button("Ochish", true)
        lockView = column().apply {
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            addView(lockHud, LinearLayout.LayoutParams(MATCH_PARENT, dp(260)))
            addView(title(30f).apply { letterSpacing = 0.3f; gravity = Gravity.CENTER }, gap(12))
            addView(lockText, gap(16))
            addView(lockButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(28) })
        }

        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(8), dp(8))
            addView(title(18f).apply { letterSpacing = 0.2f }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(button("Tozalash", false).apply { setOnClickListener { clearChat() } })
            addView(button("Sozlash", false).apply { setOnClickListener { if (!busy) settings() } })
        }
        banner = label("Suhbatda boshqa ilovadan kelgan matn bor. Tasdiq kuchaytirilgan; bekor qilish uchun suhbatni tozalang.", 13f, WARN).apply {
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        list = column().apply { setPadding(dp(16), dp(8), dp(16), dp(16)) }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(list)
        }
        attachment = label("", 13f, ACCENT).apply {
            setPadding(dp(20), dp(10), dp(20), dp(10))
            setOnClickListener {
                shared = null
                refresh()
            }
        }
        input = field("Xabar yozing").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 5
            filters = arrayOf(InputFilter.LengthFilter(8000))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) = actionLabel()
            })
        }
        send = button("Gapirish", true).apply { setOnClickListener { action() } }
        val bottom = LinearLayout(this).apply {
            gravity = Gravity.BOTTOM
            setPadding(dp(12), dp(8), dp(12), dp(12))
            addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
            addView(send)
        }
        chatView = column().apply {
            addView(top)
            addView(banner)
            addView(hud, LinearLayout.LayoutParams(MATCH_PARENT, dp(230)))
            addView(hudText)
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(attachment)
            addView(bottom)
        }
        return FrameLayout(this).apply {
            addView(BackView(context, look), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(chatView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(lockView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            setOnApplyWindowInsetsListener { _, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                // Fon ekran chetigacha yetadi, faqat mazmun suriladi.
                for (c in listOf(chatView, lockView)) c.setPadding(b.left + if (c === lockView) dp(32) else 0, b.top, b.right + if (c === lockView) dp(32) else 0, b.bottom)
                typing = i.isVisible(WindowInsets.Type.ime())
                sizeHud()
                WindowInsets.CONSUMED
            }
            if (Build.VERSION.SDK_INT < 35) window.setDecorFitsSystemWindows(false)
        }
    }

    /** Suhbat bor bo'lsa markaz kichrayadi, klaviatura ochilsa yashirinadi: matnga joy kerak. */
    private fun sizeHud() {
        val h = dp(if (typing) 0 else if (lines.isEmpty()) 280 else 150)
        hudText.visibility = if (typing) View.GONE else View.VISIBLE
        if (hud.layoutParams.height != h) hud.layoutParams = hud.layoutParams.apply { height = h }
    }

    private fun refresh() {
        if (!vault.open) return
        sizeHud()
        banner.visibility = if (conversation.tainted) View.VISIBLE else View.GONE
        val s = shared
        attachment.visibility = if (s == null) View.GONE else View.VISIBLE
        attachment.text = if (s == null) "" else "Ulashilgan matn qo'shiladi: ${s.length} belgi. Olib tashlash uchun bosing."
        actionLabel()
        list.removeAllViews()
        if (lines.isEmpty()) list.addView(label("Salom. \"Gapirish\"ni bosing yoki yozing. Buyruqlar internetsiz ham ishlaydi: \"7 ga budilnik qo'y\", \"Azizga qo'ng'iroq qil\", \"… eslab qol\".\n\nBoshqa ilovadagi matnni tahlil qilish uchun uni \"Ulashish\" orqali Jarvis'ga yuboring.", 16f, MUTED), gap(24))
        for (l in lines) list.addView(bubble(l), bubbleParams(l))
        val retry = unheard
        if (!busy && retry != null) list.addView(
            button("Gapimni qayta yuborish", false).apply {
                setOnClickListener {
                    unheard = null
                    heard(runCatching { vault.read("apikey") }.getOrNull(), retry, session.get())
                }
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        val last = lines.lastOrNull()
        if (!busy && player == null && last?.who == BOT) list.addView(
            button("Tinglash", false).apply {
                setOnClickListener { speak(runCatching { vault.read("apikey") }.getOrNull(), last.text) }
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun bubble(l: Line): TextView = when (l.who) {
        SYS -> label(l.text, 13f, MUTED).apply { gravity = Gravity.CENTER }
        else -> label(l.text, 16f, TEXT).apply {
            setTextIsSelectable(true)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = round(if (l.who == ME) MINE else CARD, look.corner)
        }
    }

    private fun bubbleParams(l: Line) = LinearLayout.LayoutParams(if (l.who == SYS) MATCH_PARENT else WRAP_CONTENT, WRAP_CONTENT).apply {
        topMargin = dp(10)
        if (l.who == ME) {
            gravity = Gravity.END
            marginStart = dp(48)
        } else if (l.who == BOT) marginEnd = dp(24)
    }

    private fun dialogStyle() = when (look.id) {
        "samarqand" -> R.style.Dialog_Samarqand
        "koinot" -> R.style.Dialog_Koinot
        "chogh" -> R.style.Dialog_Chogh
        "kunduz" -> R.style.Dialog_Kunduz
        else -> R.style.Dialog_Gologramma
    }

    private fun dialog(title: String, message: String) = AlertDialog.Builder(this, dialogStyle()).setTitle(title).setMessage(message)

    private fun show(b: AlertDialog.Builder) = show(b.create())

    private fun show(d: Dialog) {
        d.window?.let(::protect)
        d.setOnDismissListener { dialogs.remove(d) }
        dialogs.add(d)
        d.show()
        d.window?.decorView?.filterTouchesWhenObscured = true
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun label(t: String, size: Float, color: Int) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.15f)
    }

    private fun title(size: Float) = label("JARVIS", size, ACCENT).apply {
        typeface = Typeface.create(if (look.mono) Typeface.MONOSPACE else Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun button(t: String, filled: Boolean) = Button(this).apply {
        text = t
        isAllCaps = false
        stateListAnimator = null
        minHeight = dp(48)
        setPadding(dp(14), 0, dp(14), 0)
        background = round(if (filled) ACCENT else Color.TRANSPARENT, look.corner + 7)
        setTextColor(if (!filled) ACCENT else if (look.light) CARD else BG)
        filterTouchesWhenObscured = true
    }

    private fun field(h: String) = EditText(this).apply {
        hint = h
        textSize = 16f
        setTextColor(TEXT)
        setHintTextColor(MUTED)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = round(CARD, look.corner + 7)
        // Klaviatura yozilganlarni o'rganmasin, avtomatik to'ldirish xizmati ko'rmasin.
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }

    private fun round(color: Int, r: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
    }

    private fun gap(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val ME = "me"
        const val BOT = "bot"
        const val SYS = "sys"
        const val DEFAULT_MODEL = "gemini-3.8-flash"
        const val MAX_SHARED = 20_000
        const val MAX_LINES = 200
        const val ASK_MIC = 1
        const val SAVE_FILE = 2
        const val ASK_CONTACTS = 4
        const val OPEN_FILE = 3
        val KEY = Regex("[A-Za-z0-9_.-]{20,300}")
        const val ASK_HANDS = 5
        const val LIGHT_BARS = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    }
}
