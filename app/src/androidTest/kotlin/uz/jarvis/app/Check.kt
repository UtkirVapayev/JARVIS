package uz.jarvis.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.EditText
import android.widget.TextView
import uz.jarvis.core.Backup
import uz.jarvis.core.Decision
import uz.jarvis.core.Look
import uz.jarvis.core.Notes
import uz.jarvis.core.Proposal
import uz.jarvis.core.VoicePrint
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Haqiqiy Android'da odamdek bosib chiqadigan sinov. Tashqi kutubxonasiz.
 * Qurilmada PIN 1234 o'rnatilgan bo'lishi kerak (tools/emulyator.sh).
 */
class Check : Instrumentation() {
    private val log = StringBuilder()
    private lateinit var activity: Activity

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        super.onStart()
        var failed = 0
        val steps = listOf<Pair<String, () -> Unit>>(
            "ovoz modellari" to ::voiceModels,
            "kichik ombor" to ::quickStore,
            "zaxira" to ::backup,
            "ochilish va PIN" to ::opens,
            "kalitsiz buyruqlar" to ::offline,
            "kalit va xato xabari" to ::keyAndError,
            "tasdiq oynasi" to ::approval,
            "ko'rinishlar" to ::looks,
            "sozlama oynalari" to ::dialogs,
            "cheklangan rejim" to ::limited,
            "ovoz bilan to'liq rejim" to ::full,
            "chiqib qaytish" to ::leaveAndReturn,
            "telefon amallari" to ::phone,
            "oflayn nutq modeli" to ::speechPack,
        )
        for ((name, step) in steps) {
            val e = runCatching(step).exceptionOrNull()
            if (e != null) failed++
            say(if (e == null) "OK    $name" else "XATO  $name: $e\n" + e.stackTrace.take(8).joinToString("\n") { "        $it" } + "\n      ekranda: ${texts()}")
            
        }
        say(if (failed == 0) "NATIJA: hammasi o'tdi" else "NATIJA: $failed ta xato")
        finish(if (failed == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply { putString("stream", "\n$log") })
    }

    private fun say(s: String) {
        log.append(s).append('\n')
        android.util.Log.i("JarvisCheck", s)
    }

    // ---------------------------------------------------------------- qadamlar

    private fun pcm(n: String) = Voice.shorts(context.assets.open(n).use { it.readBytes() })

    private fun voiceModels() = Voice(targetContext).use { v ->
        val yes = v.detector.best(pcm("jarvis.pcm"))
        val no = v.detector.best(pcm("begona_gap.pcm"))
        val owner = v.print.of(pcm("egasi.pcm"))
        val same = VoicePrint.likeness(owner, v.print.of(pcm("begona_gap.pcm")))
        val other = VoicePrint.likeness(owner, v.print.of(pcm("boshqa.pcm")))
        say("      chaqiruv %.1f (14.5), oddiy gap %.1f (-7.5), egasi %.2f (0.86), begona %.2f (0.20)".format(yes, no, same, other))
        check(yes > 8 && no < 0) { "chaqiruv modeli" }
        check(same > .75f && other < .35f) { "ovoz izi" }
        // Oqim rejimi: jimlik, so'z, jimlik.
        val stream = ShortArray(32000) + pcm("jarvis.pcm") + ShortArray(16000)
        v.detector.threshold = Voice.WAKE
        v.detector.reset()
        var hits = 0
        val t = System.nanoTime()
        for (i in 0 until stream.size / 1280) if (v.detector.push(stream.copyOfRange(i * 1280, (i + 1) * 1280))) hits++
        say("      oqimda $hits marta, ${(System.nanoTime() - t) / 1_000_000} ms / ${stream.size / 16} ms ovoz")
        check(hits == 1) { "oqimda $hits marta eshitildi" }
    }

    private fun quickStore() {
        val q = Quick(targetContext)
        q.write("probe", "salom")
        check(q.text("probe") == "salom")
        q.wipe()
        check(q.text("probe") == null)
    }

    private fun backup() {
        val p = "uzun-parol-123".toCharArray()
        check(Backup.open(p, Backup.seal(p, "o'zbekcha")) == "o'zbekcha")
    }

    private fun opens() {
        activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Thread.sleep(2500)
        shot("qulf")
        pin()
        waitFor("Salom.", 25)
        press("Sozlash")
        waitFor("Sozlamalar", 5)
        shot("sozlamalar")
        press("Yopish")
    }

    /** Gemini kaliti yo'q paytda ham oddiy buyruqlar bajarilishi kerak. */
    private fun offline() {
        type("soat necha?")
        press("Yuborish")
        waitFor(Regex("^Soat [0-9]{2}:[0-9]{2}"), 8)
        type("Batareya qancha")
        press("Yuborish")
        waitFor("Batareya: ", 8)
        type("bozorga borishni eslab qol")
        press("Yuborish")
        waitFor("Eslatma saqlash", 8)
        Thread.sleep(1000)
        press("Tasdiqlash")
        waitFor("Saqlandi", 8)
        type("eslatmalarimni ko'rsat")
        press("Yuborish")
        waitFor(Regex("#[0-9]+: bozorga borish"), 8)
        type("Amir Temur kim?")
        press("Yuborish")
        waitFor("suhbat modeli kerak", 8)
        type("")
        shot("oflayn")
    }

    private fun speechPack() {
        SpeechPack.download(targetContext)
        for (i in 0 until 1200) if (SpeechPack.progress != null) Thread.sleep(500) else break
        check(SpeechPack.ready(targetContext)) { "yuklanmadi: ${SpeechPack.problem}" }
        val t = System.nanoTime()
        val said = SpeechPack.transcribe(targetContext, pcm("begona_gap.pcm"))
        say("      eshitildi: \"$said\" (${(System.nanoTime() - t) / 1_000_000} ms)")
        check(said.length > 15)
        SpeechPack.release()
        val v = LocalVoice(targetContext)
        say("      telefon ovozi: ${v.speak("Salom")}")
        v.close()
    }

    private fun keyAndError() {
        press("Sozlash")
        waitFor("Sozlamalar", 5)
        val fields = views().filterIsInstance<EditText>().filter { it.isShown }
        ui { fields.first { it.hint.toString().contains("kalit", true) }.setText("sinov-uchun-yaroqsiz-kalit-000") }
        press("Saqlash")
        gone("Sozlamalar")
        shot("suhbat_bosh")
        type("Amir Temur haqida gapir")
        press("Yuborish")
        // Yaroqsiz kalit yoki internet yo'q: ikkalasida ham tushunarli xabar chiqishi kerak.
        waitFor(Regex("yaroqsiz|rad etildi|qabul qilmadi|ulanib bo'lmadi|serverlari hozir band"), 60)
        type("")
        shot("suhbat_xato")
    }

    private fun approval() {
        val a = activity as MainActivity
        val ask = { d: Decision -> FutureTask(Callable { a.confirm(Proposal("Sinov", listOf("Matn" to "bozor"), d, false), a.session.get()) }).also { Thread(it).start() } }
        val no = ask(Decision.CONFIRM)
        waitFor("bozor", 5)
        shot("tasdiq")
        press("Rad etish")
        check(!no.get(5, TimeUnit.SECONDS))
        val yes = ask(Decision.CONFIRM)
        waitFor("bozor", 5)
        Thread.sleep(1000)
        press("Tasdiqlash")
        check(yes.get(5, TimeUnit.SECONDS))
        val strong = ask(Decision.BIOMETRIC)
        waitFor("bozor", 5)
        Thread.sleep(1000)
        press("Barmoq izi bilan tasdiqlash")
        Thread.sleep(2000)
        pin()
        check(strong.get(20, TimeUnit.SECONDS))
        val pick = FutureTask(Callable { a.host(a.session.get()).choose("Kimga?", listOf("Aziz", "Azizbek")) }).also { Thread(it).start() }
        waitFor("Kimga?", 5)
        press("Bekor qilish")
        check(pick.get(5, TimeUnit.SECONDS) == -1)
    }

    private fun looks() {
        for (k in Look.all.drop(1) + Look.all[0]) {
            press("Sozlash")
            press(Regex("^Ko'rinish: "))
            waitFor("Ko'rinish", 5)
            val row = views().first { it.contentDescription?.startsWith(k.title + ".") == true }
            ui { row.performClick() }
            Thread.sleep(1200)
            waitFor("JARVIS", 5)
            shot("korinish_${k.id}")
        }
    }

    private fun dialogs() {
        press("Sozlash")
        press("Zaxira nusxa olish")
        waitFor("Zaxira nusxa", 5)
        shot("zaxira")
        press("Yopish")
        press("Sozlash")
        press("Qo'lsiz rejim va ovozim")
        waitFor("Qo'lsiz rejim", 5)
        shot("qolsiz")
        press(Regex("^Cheklangan"))
        press("Saqlash")
        waitFor("Avval ovozingizni", 5)
        press("Ovozimni o'rgatish")
        waitFor("1 / 9", 5)
        shot("orgatish")
        press("Yozish")
        Thread.sleep(4500)
        waitFor("Yaxshi eshitilmadi|Qabul qilindi".toRegex(), 8)
        press("Bekor qilish")
        press("Tozalash")
        waitFor("Suhbat tozalansinmi?", 5)
        press("Yo'q")
    }

    private fun limited() {
        // Ovoz izi emulyatorda yozib bo'lmaydi: namunadan olinadi.
        Voice(targetContext).use { Quick(targetContext).write("print", Voice.pack(it.print.of(pcm("egasi.pcm")))) }
        press("Sozlash")
        press("Qo'lsiz rejim va ovozim")
        press(Regex("^Cheklangan"))
        press("Saqlash")
        Thread.sleep(1500)
        listening()
    }

    private fun full() {
        press("Sozlash")
        press("Qo'lsiz rejim va ovozim")
        press(Regex("^Ovoz bilan to'liq"))
        press("Saqlash")
        press("Tushundim, yoqish")
        Thread.sleep(2000)
        pin()
        for (i in 0 until 40) if (Quick(targetContext).text("mode") == "full") break else Thread.sleep(250)
        check(Quick(targetContext).text("mode") == "full") { "rejim: ${Quick(targetContext).text("mode")}" }
        listening()
        val v = Vault(targetContext)
        check(v.unlockByVoice(Quick(targetContext))) { "ovoz bilan ochilmadi" }
        Notes({ v.read("notes") }, { v.write("notes", it) }).add("sinov eslatmasi")
        v.lock()
        press("Sozlash")
        press("Qo'lsiz rejim va ovozim")
        press(Regex("^O'chiq"))
        press("Saqlash")
        Thread.sleep(2500)
        check(!Vault(targetContext).unlockByVoice(Quick(targetContext))) { "o'chirilgandan keyin ham ovoz ochyapti" }
        check(!Ears.running) { "xizmat to'xtamadi" }
    }

    private fun listening() {
        for (i in 0 until 100) if (Ears.running) break else Thread.sleep(250)
        Thread.sleep(5000)
        check(Ears.running) { "tinglash ishlamadi: ${Ears.status}" }
        check(!Ears.status.startsWith("Tinglash to'xtadi")) { Ears.status }
    }

    private fun leaveAndReturn() {
        shell("input keyevent KEYCODE_HOME")
        Thread.sleep(500)
        // Suhbat ko'rinishi yopilishi va kalit xotiradan ketishi kerak.
        var waited = 500
        while (visibleChat() && waited < 15_000) {
            Thread.sleep(250)
            waited += 250
        }
        say("      chiqilgach ${waited} ms ichida qulflandi")
        check(!visibleChat()) { "chiqilganda qulflanmadi" }
        shell("am start -n uz.jarvis.shaxsiy/uz.jarvis.app.MainActivity")
        Thread.sleep(3000)
        waitFor("Ochish", 5)
        pin()
        waitFor("Tozalash", 25)
    }

    private fun visibleChat() = ui {
        fun has(v: View): Boolean = v.visibility == View.VISIBLE && (v is EditText || v is ViewGroup && (0 until v.childCount).any { has(v.getChildAt(it)) })
        has(activity.findViewById(android.R.id.content))
    }

    private fun type(t: String) {
        val f = views().filterIsInstance<EditText>().first { it.isShown }
        ui { f.setText(t) }
    }

    private fun phone() {
        val a = activity as MainActivity
        val p = AndroidPhone(a, a.host(a.session.get()))
        say("      batareya: ${p.battery()}")
        check(p.battery().contains("%"))
        p.volume(40)
        val s = p.app("Settings")
        check(s.id.contains("settings", true)) { s.id }
        p.alarm(7, 30, "sinov", listOf(java.time.DayOfWeek.MONDAY))
        check(p.silent.size == 1)
    }

    // ---------------------------------------------------------------- yordamchilar

    private fun <T> ui(f: () -> T): T {
        val t = FutureTask(Callable { f() })
        runOnMainSync(t)
        return t.get()
    }

    private fun views(): List<View> = ui {
        val out = ArrayList<View>()
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        // Eng ustki oyna birinchi.
        WindowInspector.getGlobalWindowViews().reversed().forEach(::walk)
        out
    }

    private fun texts() = runCatching { views().filterIsInstance<TextView>().map { it.text.toString().take(70) }.filter { it.isNotBlank() } }.getOrDefault(emptyList())

    private fun waitFor(t: String, seconds: Int) = waitFor(Regex(Regex.escape(t)), seconds)

    private fun waitFor(r: Regex, seconds: Int) {
        for (i in 0 until seconds * 4) if (texts().any(r::containsMatchIn)) return else Thread.sleep(250)
        throw IllegalStateException("\"$r\" chiqmadi")
    }

    private fun gone(t: String) {
        for (i in 0 until 20) if (texts().none { it == t }) return else Thread.sleep(250)
        throw IllegalStateException("\"$t\" yopilmadi")
    }

    private fun press(t: String) = press(Regex("^" + Regex.escape(t) + "$", RegexOption.IGNORE_CASE))

    private fun press(r: Regex) {
        for (i in 0 until 24) {
            val v = views().filterIsInstance<TextView>().firstOrNull { it.isClickable && it.isEnabled && r.containsMatchIn(it.text) }
            if (v != null) {
                ui { v.performClick() }
                Thread.sleep(500)
                return
            }
            Thread.sleep(250)
        }
        throw IllegalStateException("tugma topilmadi: $r")
    }

    private fun shell(c: String) = ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(c)).use { String(it.readBytes()) }

    private fun pin() {
        // Tizim oynasi ochilganda ilovaning hech bir oynasida fokus qolmaydi.
        fun focused() = ui { WindowInspector.getGlobalWindowViews().any { it.hasWindowFocus() } }
        for (n in 1..3) {
            for (i in 0 until 48) if (!focused()) break else Thread.sleep(250)
            Thread.sleep(2000)
            if (focused()) break
            shell("input text 1234")
            Thread.sleep(600)
            shell("input keyevent KEYCODE_ENTER")
            for (i in 0 until 40) if (focused()) return else Thread.sleep(250)
        }
        check(focused()) { "PIN oynasi yopilmadi" }
    }

    /** Kesilgan matn, ekrandan chiqqan yoki bosish qiyin bo'lgan tugma: xato. */
    private fun layout(name: String) {
        val bad = ui {
            val d = targetContext.resources.displayMetrics
            val out = ArrayList<String>()
            fun walk(v: View, scrolls: Boolean) {
                if (v.visibility != View.VISIBLE) return
                if (v is TextView && v.text.isNotBlank() && v.isShown) {
                    val at = IntArray(2).also(v::getLocationOnScreen)
                    val l = v.layout
                    val t = v.text.toString().take(30)
                    if (at[0] < 0 || at[0] + v.width > d.widthPixels) out += "yon tomondan chiqqan: $t"
                    if (!scrolls && at[1] + v.height > d.heightPixels + 200) out += "pastdan chiqqan: $t"
                    if (l != null && v !is EditText && l.height > v.height - v.compoundPaddingTop - v.compoundPaddingBottom + 2) out += "kesilgan: $t"
                    if (l != null && v.isClickable && v !is EditText && l.lineCount > 3 && v !is android.widget.CompoundButton) out += "tugma juda tor: $t"
                    if (v is android.widget.Button && v.isClickable && v.height < 40 * d.density) out += "tugma past: $t (${(v.height / d.density).toInt()} dp)"
                }
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), scrolls || v is android.widget.ScrollView)
            }
            walk(WindowInspector.getGlobalWindowViews().last(), false)
            out
        }
        check(bad.isEmpty()) { "$name: $bad" }
    }

    /** Ilova o'zini o'zi chizadi: tizim skrinshoti FLAG_SECURE tufayli qora bo'lar edi. */
    private fun shot(name: String) {
        // Yangi oyna joylashib bo'lsin.
        Thread.sleep(700)
        waitForIdleSync()
        layout(name)
        val roots = ui { WindowInspector.getGlobalWindowViews() }
        val b = ui {
            val first = roots.first()
            val bitmap = Bitmap.createBitmap(first.width, first.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(bitmap)
            roots.forEachIndexed { i, v ->
                if (i > 0) c.drawColor(0x99000000.toInt())
                val at = IntArray(2).also(v::getLocationOnScreen)
                c.save()
                c.translate(at[0].toFloat(), at[1].toFloat())
                v.draw(c)
                c.restore()
            }
            bitmap
        }
        val dir = File(targetContext.getExternalFilesDir(null), "rasm").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
