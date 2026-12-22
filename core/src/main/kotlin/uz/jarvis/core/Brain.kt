package uz.jarvis.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Oflayn tushunilgan narsa: yo vosita chaqiruvi, yo tayyor javob. */
sealed class Understood {
    class Command(val call: ToolCall) : Understood()
    class Say(val text: String) : Understood()
}

/**
 * O'zbekcha buyruqlarni internetsiz va API'siz tushunadi. Bu sun'iy intellekt emas, qoidalar:
 * tushunmasa, taxmin qilmaydi va null qaytaradi. Topilgan amal ham [Policy] dan o'tadi.
 */
object Brain {
    private class Word(val raw: String, val key: String)

    private val DIGIT = Regex("[0-9]+")
    private val CASE = listOf("larga", "lardan", "larda", "larni", "gacha", "ining", "ning", "dan", "ga", "ka", "qa", "da", "ni", "ta")
    private val UNITS = mapOf(
        "nol" to 0, "bir" to 1, "ikki" to 2, "uch" to 3, "tort" to 4, "besh" to 5, "olti" to 6, "yetti" to 7, "etti" to 7,
        "sakkiz" to 8, "toqqiz" to 9, "on" to 10, "yigirma" to 20, "ottiz" to 30, "qirq" to 40, "ellik" to 50,
        "oltmish" to 60, "yetmish" to 70, "sakson" to 80, "toqson" to 90, "yuz" to 100,
    )
    private val WEEK = listOf("dushanba", "seshanba", "chorshanba", "payshanba", "juma", "shanba", "yakshanba")
    private val WEEK_ID = listOf("du", "se", "ch", "pa", "ju", "sh", "ya")
    private val MONTHS = listOf("yanvar", "fevral", "mart", "aprel", "may", "iyun", "iyul", "avgust", "sentyabr", "oktyabr", "noyabr", "dekabr")
    private val FILLER = setOf("jarvis", "hey", "iltimos", "menga", "mening", "endi", "qani", "xop", "hop", "ilovasini", "ilovasi", "dasturini", "ilovani", "dasturi")

    const val HELP = "Internetsiz ham quyidagilarni bajara olaman: budilnik va taymer, taqvimga yozish, qo'ng'iroq va SMS, " +
        "ilova va xarita ochish, chiroq, media ovozi, batareya, soat va sana, eslatmalar. " +
        "Masalan: \"ertalab 7 ga budilnik qo'y\", \"Azizga qo'ng'iroq qil\", \"chiroqni yoq\"."

    fun understand(text: String, now: LocalDateTime): Understood? {
        // Matn oxiridagi tinish belgilari olib tashlanadi, 7:30 kabi vaqt saqlanadi.
        val words = text.trim().split(Regex("\\s+")).map { it.trim(',', '.', '!', '?', '"', '«', '»', ';', '“', '”', ':') }
            .filter { it.isNotEmpty() }.map { Word(it, Names.key(it.replace(':', 'ː')).joinToString("").replace("ː", ":").ifEmpty { "·" }) }
            .let { l -> l.dropWhile { it.key in FILLER || like(it.key, "jarvis") } }
        if (words.isEmpty() || words.size > 40) return null
        val k = words.map { it.key }
        fun has(vararg stems: String) = k.any { w -> stems.any { like(w, it) } }
        fun cmd(name: String, vararg args: Pair<String, Any?>) =
            Understood.Command(ToolCall(null, name, args.filter { it.second != null }.toMap()))

        // Xabar va eslatma birinchi: ularning ichida boshqa buyruq so'zlari uchrashi mumkin.
        sms(words)?.let { (who, body) -> return cmd("send_sms", "who" to who, "text" to body) }
        note(words)?.let { return cmd("save_note", "text" to it) }
        if (has("eslatmalar") && !has("ochir") || k.joinToString(" ").contains("nimalarni eslab")) return cmd("search_notes")

        // Ikki xil amal bitta gapda bo'lsa, yarmini bajarib qo'yishdan ko'ra AI'ga berilgani yaxshi.
        val topics = listOf(
            has("budilnik", "uygot"), has("taymer"), has("chiroq", "fonar"), has("qongiroq"), has("batareya", "zaryad"),
            has("xarita"), has("taqvim"),
        ).count { it }
        if (topics > 1) return null

        if (has("budilnik", "uygot")) {
            if (has("ochir", "bekor")) return null
            val t = time(k, true) ?: return null
            val days = if (k.joinToString(" ").contains("har kuni")) WEEK_ID else if (k.any { it == "har" }) WEEK_ID.filterIndexed { i, _ -> k.any { w -> w.startsWith(WEEK[i]) && (i != 5 || !w.startsWith("shanbalik")) } } else emptyList()
            if (days.isEmpty() && date(k, now.toLocalDate()).let { it != null && it > now.toLocalDate().plusDays(1) }) return null
            return cmd("set_alarm", "hour" to t.first.toLong(), "minute" to t.second.toLong(), "days" to days.joinToString(",").ifEmpty { null })
        }
        if (has("taymer") || k.any { it == "keyin" || it == "song" } && has("eslat", "ogohlantir")) {
            val s = duration(k) ?: return null
            return cmd("set_timer", "seconds" to s.toLong())
        }
        if (has("chiroq", "fonar")) {
            if (has("ochir")) return cmd("flashlight", "on" to false)
            if (k.any { it.startsWith("yoq") || it.startsWith("yon") || it == "och" }) return cmd("flashlight", "on" to true)
            return null
        }
        if (k.any { it.startsWith("ovoz") } && !has("yoz")) {
            val n = numbers(k).firstOrNull()?.first
            if (n != null && n in 0..100) return cmd("set_volume", "percent" to n.toLong())
            if (has("ochir")) return cmd("set_volume", "percent" to 0L)
            if (has("maksimal") || k.contains("eng")) return cmd("set_volume", "percent" to 100L)
            return null
        }
        if (has("batareya", "zaryad", "quvvat")) return cmd("battery")

        val call = k.indexOfFirst { like(it, "qongiroq") }.takeIf { it > 0 }
            ?: k.indexOfFirst { it == "telefon" }.takeIf { it > 0 && k.getOrNull(it + 1)?.startsWith("qil") == true }
        if (call != null) return who(words.subList(0, call))?.let { cmd("call", "who" to it) }

        if (has("taqvim")) {
            val t = time(k, true) ?: return null
            val d = date(k, now.toLocalDate()) ?: now.toLocalDate()
            val title = words.filter { w -> !isTime(w.key) && !w.key.startsWith("taqvim") && listOf("yoz", "qosh", "qoy", "kirit").none { w.key.startsWith(it) } }
                .joinToString(" ") { it.raw }.trim().let { dropCase(it, "ni") }
            if (title.isBlank()) return null
            return cmd("create_event", "title" to title, "start" to d.atTime(t.first, t.second).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")))
        }

        if (has("xarita") || k.lastOrNull() in setOf("qayerda", "qaerda")) {
            val q = words.filter { w -> !like(w.key, "xarita") && listOf("korsat", "top", "och", "qayerda", "qaerda", "ber").none { w.key == it || it == "korsat" && w.key.startsWith(it) } }
            if (q.isEmpty()) return null
            return cmd("open_map", "query" to dropCase(q.joinToString(" ") { it.raw }, "ni"))
        }

        if (has("soat") && k.any { it.startsWith("necha") || it.startsWith("nechi") } && k.size <= 4)
            return Understood.Say("Soat ${now.format(DateTimeFormatter.ofPattern("HH:mm"))}.")
        if (k.size <= 6 && (k.any { it.startsWith("sana") } || k.any { it.startsWith("bugun") } && k.any { it.startsWith("nechanchi") || it.startsWith("qanday") && k.last() == "kun" || it.startsWith("qaysi") }))
            return Understood.Say("Bugun ${now.year}-yil ${now.dayOfMonth}-${MONTHS[now.monthValue - 1]}, ${WEEK[now.dayOfWeek.value - 1]}.")
        if (k.joinToString(" ").let { it.contains("nima qila olasan") || it.contains("nimalar qila olasan") || it == "yordam" }) return Understood.Say(HELP)

        // "Telegramni och": fe'l oxirida va oldida nom bor.
        val verb = k.indexOfLast { it == "och" || it == "ochib" || it == "oching" || it == "ochgin" || it == "tushir" }
        if (verb > 0 && verb >= k.size - 2 && verb <= 4) {
            val end = if (k[verb] == "tushir" && k[verb - 1] == "ishga") verb - 1 else verb
            val name = words.subList(0, end).filter { it.key !in FILLER }.joinToString(" ") { it.raw }
            if (name.isNotBlank()) return cmd("open_app", "name" to dropCase(name, "ni"))
        }
        return null
    }

    // ---------------------------------------------------------------- bo'laklar

    private fun sms(w: List<Word>): Pair<String, String>? {
        val at = w.indexOfFirst { it.key == "sms" || it.key.startsWith("sms") || like(it.key, "xabar") || it.key == "esemes" }
        if (at < 0 || w.drop(at).none { it.key.startsWith("yoz") || it.key.startsWith("yubor") || it.key.startsWith("jonat") }) return null
        val to = w.indexOfFirst { stem(it.key, "ga", "ka", "qa") != null && it.key.length > 3 || DIGIT.matches(it.key.removeSuffix("ga")) && it.key.length >= 5 }
        if (to < 0 || to > 3) return null
        val name = who(w.subList(0, to + 1)) ?: return null
        val deb = w.indexOfLast { it.key == "deb" || it.key == "degan" }
        val body = if (deb in (to + 1)..at) w.subList(to + 1, deb) else {
            val v = w.indexOfFirst { it.key.startsWith("yoz") || it.key.startsWith("yubor") || it.key.startsWith("jonat") }
            if (v < at || v < to) return null
            w.drop(v + 1)
        }
        return if (body.isEmpty()) null else name to body.joinToString(" ") { it.raw }
    }

    private fun note(w: List<Word>): String? {
        for (i in 1 until w.size) {
            val pair = w[i - 1].key + " " + w[i].key
            if (!(pair.startsWith("eslab qol") || pair.startsWith("yozib qoy") || pair.startsWith("eslatmaga yoz"))) continue
            val before = w.subList(0, i - 1)
            val body = if (before.isNotEmpty()) before else w.drop(i + 1)
            return dropCase(body.joinToString(" ") { it.raw }, "ni").removeSuffix(" deb").ifBlank { null }
        }
        return null
    }

    private fun who(w: List<Word>): String? {
        val l = w.filter { it.key !in FILLER && it.key != "raqamiga" && it.key != "raqamga" }
        if (l.isEmpty() || l.size > 4 && l.any { !it.key.all(Char::isDigit) }) return null
        return dropCase(l.joinToString(" ") { it.raw }, "ga", "ka", "qa").ifBlank { null }
    }

    /** "Azizga" -> "Aziz". Kontakt nomida qo'shimcha qolsa, [Names.match] ham uni kechiradi. */
    private fun dropCase(s: String, vararg ends: String): String {
        for (e in ends) {
            for (x in listOf("-$e", "'$e", e)) if (s.lowercase().endsWith(x) && s.length > x.length + 1) return s.dropLast(x.length).trim()
        }
        return s
    }

    private fun stem(k: String, vararg ends: String): String? = ends.firstOrNull { k.endsWith(it) && k.length > it.length + 1 }?.let { k.dropLast(it.length) }

    private fun value(k: String): Int? {
        val forms = listOf(k) + CASE.mapNotNull { e -> stem(k, e) ?: k.removeSuffix(e).takeIf { it != k && DIGIT.matches(it) } }
        for (f in forms) {
            if (DIGIT.matches(f) && f.length <= 4) return f.toInt()
            UNITS[f.removeSuffix("inchi").removeSuffix("nchi")]?.let { return it }
        }
        return null
    }

    /** Sonlar va ularning tugagan o'rni: "yigirma besh" -> 25. */
    private fun numbers(k: List<String>): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0
        while (i < k.size) {
            var v = value(k[i])
            if (v == null) {
                i++
                continue
            }
            val worded = !k[i][0].isDigit()
            // Qo'shimcha olgan son tugagan: "yettiga besh" ikki alohida son.
            while (worded && i + 1 < k.size && k[i] in UNITS && !k[i + 1][0].isDigit()) {
                val n = value(k[i + 1]) ?: break
                v = if (n == 100 && v!! < 10) v * 100 else if (v!! >= 10 && v % 10 == 0 && n < v && (n < 10 || v >= 100)) v + n else break
                i++
            }
            out += v!! to i
            i++
        }
        return out
    }

    private fun duration(k: List<String>): Int? {
        var s = 0
        for ((v, at) in numbers(k)) {
            val u = k.getOrNull(at + 1) ?: continue
            val half = if (k.getOrNull(at + 1) == "yarim") 1 else 0
            val unit = if (half == 1) k.getOrNull(at + 2) ?: continue else u
            val m = when {
                unit.startsWith("soat") -> 3600
                unit.startsWith("daqiqa") || unit.startsWith("minut") -> 60
                unit.startsWith("soniya") || unit.startsWith("sekund") -> 1
                else -> continue
            }
            s += v * m + half * m / 2
        }
        if (s == 0 && k.any { it == "yarim" } && k.any { it.startsWith("soat") }) s = 1800
        return s.takeIf { it in 1..86_400 }
    }

    private fun time(k: List<String>, bareHour: Boolean): Pair<Int, Int>? {
        var h: Int? = null
        var m = 0
        for (w in k) {
            val c = CASE.firstNotNullOfOrNull { stem(w, it)?.takeIf { x -> ':' in x } } ?: w
            val p = c.split(':')
            if (p.size == 2 && p.all { it.isNotEmpty() && it.length <= 2 && DIGIT.matches(it) }) {
                h = p[0].toInt()
                m = p[1].toInt()
            }
        }
        if (h == null && bareHour) {
            // Sana ("25-dekabr") va davomiylik soat emas.
            val n = numbers(k).filter { (_, at) -> MONTHS.none { k.getOrNull(at + 1)?.startsWith(it) == true || k[at].contains(it) } && listOf("daqiqa", "minut", "kun").none { k.getOrNull(at + 1)?.startsWith(it) == true } }
            if (n.isEmpty() || n.size > 2) return null
            h = n[0].first
            // "to'rt yetti" kabi g'alati juftlik ko'pincha xato eshitilgan gap: taxmin qilinmaydi.
            if (n.size == 2 && (n[1].first % 5 != 0 || n[1].first == 0)) return null
            if (n.size == 2) m = n[1].first else if (k.getOrNull(n[0].second + 1)?.startsWith("yarim") == true) m = 30
        }
        if (h == null || h !in 0..23 || m !in 0..59) return null
        val late = k.any { it.startsWith("kechqurun") || it.startsWith("oqshom") || it.startsWith("kechki") } || k.joinToString(" ").contains("tushdan keyin")
        val night = k.any { it.startsWith("kechasi") || it.startsWith("tunda") || it.startsWith("tungi") }
        if (late && h in 1..11 || night && h in 8..11) h += 12
        return h to m
    }

    private fun date(k: List<String>, today: LocalDate): LocalDate? {
        for ((i, w) in k.withIndex()) {
            if (w.startsWith("bugun")) return today
            if (w.startsWith("ertaga")) return today.plusDays(1)
            if (w.startsWith("indin")) return today.plusDays(2)
            // Yakshanba va shanba bir-birining ichida: aniq boshlanishi tekshiriladi.
            val d = WEEK.indexOfFirst { w.startsWith(it) }
            if (d >= 0) return today.plusDays(((d + 1 - today.dayOfWeek.value + 7) % 7).toLong().let { if (it == 0L) 7 else it })
            val mo = MONTHS.indexOfFirst { w.contains(it) && (w.startsWith(it) || w[0].isDigit()) }
            if (mo >= 0) {
                val day = w.takeWhile(Char::isDigit).toIntOrNull() ?: k.getOrNull(i - 1)?.let(::value) ?: return null
                val r = runCatching { LocalDate.of(today.year, mo + 1, day) }.getOrNull() ?: return null
                return if (r < today) r.plusYears(1) else r
            }
        }
        return null
    }

    private fun isTime(k: String) = value(k) != null || k == "ga" || k == "da" || k == "gacha" || k.matches(Regex("[0-9]{1,2}:[0-9]{2}.*")) || MONTHS.any { k.contains(it) } ||
        WEEK.any { k.startsWith(it) } || listOf("soat", "ertaga", "bugun", "indin", "ertalab", "kechqurun", "kuni", "tushdan", "keyin", "yarim").any { k.startsWith(it) }

    /** Nutq tanish bitta-ikkita harfda adashsa ham tushuniladi: "budilnek", "qongroq". */
    private fun like(word: String, stem: String): Boolean {
        if (word.startsWith(stem)) return true
        if (stem.length < 5) return false
        val limit = if (stem.length >= 7) 2 else 1
        return word.isNotEmpty() && word[0] == stem[0] && (-1..1).any { d -> stem.length + d in 1..word.length && distance(word.take(stem.length + d), stem) <= limit }
    }

    private fun distance(a: String, b: String): Int {
        var p = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val c = IntArray(b.length + 1)
            c[0] = i
            for (j in 1..b.length) c[j] = minOf(p[j] + 1, c[j - 1] + 1, p[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            p = c
        }
        return p[b.length]
    }

    /** Vosita natijasini foydalanuvchiga aytiladigan gapga aylantiradi. */
    fun answer(tool: String, result: String): String = when {
        result.startsWith("BAJARILMADI: ") || result.startsWith("RAD ETILDI: ") -> "Bajarilmadi: " + result.substringAfter(": ").removeSuffix(" Qayta urinma.")
        result.startsWith("XATO") -> "Bu amalni bajarib bo'lmadi."
        tool == "set_alarm" || tool == "set_timer" -> "Xo'p, soat ilovasiga topshirdim."
        tool == "call" -> "Raqamni ochdim, qo'ng'iroq tugmasini bosing."
        tool == "send_sms" -> "Xabarni tayyorladim, yuborish tugmasini bosing."
        tool == "create_event" -> "Tadbirni tayyorladim, saqlashni bosing."
        tool == "open_app" || tool == "open_map" -> "Ochyapman."
        tool == "battery" -> "Batareya: $result."
        tool == "search_notes" -> result.lines().filterNot { it.startsWith("<<<") }.joinToString("\n")
        else -> result
    }

    /** Turk ovozi o'zbekcha matnni tushunarliroq o'qishi uchun: telefonda o'zbek ovozi bo'lmasa. */
    fun turkish(s: String): String {
        var t = s.replace(Regex("[ʻʼ‘’`]"), "'")
        for ((a, b) in listOf("O'" to "Ö", "o'" to "ö", "G'" to "Ğ", "g'" to "ğ", "Sh" to "Ş", "SH" to "Ş", "sh" to "ş", "Ch" to "Ç", "CH" to "Ç", "ch" to "ç", "J" to "C", "j" to "c", "X" to "H", "x" to "h", "Q" to "K", "q" to "k", "'" to "")) t = t.replace(a, b)
        return t
    }
}

/**
 * Ko'p tilli CTC modelining chiqishini o'zbek lotiniga aylantiradi. Model bir tovushni turli alifboda
 * yozishi mumkin (ч, ç, č): ularning ehtimoli bitta o'zbekcha harfga yig'iladi.
 */
class Ctc(tokens: String) {
    private val group: IntArray

    init {
        val m = HashMap<Int, Int>()
        for (l in tokens.lineSequence()) {
            val at = l.lastIndexOf(' ')
            if (at < 0) continue
            val id = l.substring(at + 1).trim().toIntOrNull() ?: continue
            m[id] = if (id == 0) 0 else if (id < 4) -1 else sound(l.substring(0, at).ifEmpty { " " })
        }
        group = IntArray((m.keys.maxOrNull() ?: -1) + 1) { m[it] ?: -1 }
    }

    val size get() = group.size

    fun decode(logits: FloatArray): String {
        val o = StringBuilder()
        var last = -1
        val p = DoubleArray(SOUNDS.size + 1)
        for (f in 0 until logits.size / size) {
            var top = -Float.MAX_VALUE
            for (i in 0 until size) if (logits[f * size + i] > top) top = logits[f * size + i]
            p.fill(0.0)
            for (i in 0 until size) if (group[i] >= 0) p[group[i]] += kotlin.math.exp((logits[f * size + i] - top).toDouble())
            p[0] *= .5
            var best = 0
            for (i in 1 until p.size) if (p[i] > p[best]) best = i
            if (best != last && best != 0) o.append(SOUNDS[best - 1])
            last = best
        }
        return o.toString().trim()
    }

    private fun sound(t: String): Int {
        val c = if (t == "▁") " " else t
        if (c.length != 1) return -1
        TABLE[c[0]]?.let { return it }
        val base = java.text.Normalizer.normalize(c, java.text.Normalizer.Form.NFD)[0]
        return TABLE[base] ?: -1
    }

    companion object {
        private val MAP = listOf(
            " " to " ", "a" to "aаәآاæ", "b" to "bбب", "d" to "dдد", "e" to "eеэєھ", "f" to "fфف", "g" to "gгگ", "h" to "hһҳه",
            "i" to "iıиіїы", "j" to "jжҗجӂ", "k" to "kкكک", "l" to "lлљل", "m" to "mмم", "n" to "nнњن", "o" to "oо", "p" to "pпپ",
            "q" to "qқҡقӄ", "r" to "rрر", "s" to "sсسصث", "t" to "tтتط", "u" to "uуұүӯو", "v" to "vвwԝ", "x" to "xхخ", "y" to "yйј",
            "z" to "zзزذ", "ch" to "чҷӵچcçčć", "sh" to "шщشşšś", "g'" to "ғҕغğ", "ng" to "ңҥӈŋ", "o'" to "ўөӧöõő", "yo" to "ё",
            "yu" to "ю", "ya" to "я", "ts" to "ц",
        )
        private val SOUNDS = MAP.map { it.first }
        private val TABLE = HashMap<Char, Int>().apply { MAP.forEachIndexed { i, (_, cs) -> cs.forEach { put(it, i + 1) } } }

        fun normalize(pcm: ShortArray): FloatArray {
            var s = 0.0
            for (v in pcm) s += v
            val mean = s / pcm.size
            var q = 0.0
            for (v in pcm) q += (v - mean) * (v - mean)
            val d = kotlin.math.sqrt(q / pcm.size + 1e-5 * 32768.0 * 32768.0)
            return FloatArray(pcm.size) { ((pcm[it] - mean) / d).toFloat() }
        }
    }
}
