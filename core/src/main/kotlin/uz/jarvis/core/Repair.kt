package uz.jarvis.core

/**
 * Oflayn nutq tanishdan chiqqan matnni buyruq lug'ati bo'yicha tuzatadi: "bu dilnik ko'y" -> "budilnik qoy".
 * Lug'atda yo'q so'zlar (ismlar, xabar matni) o'zgarmaydi.
 */
object Repair {
    private val WORDS: List<String> = run {
        val n = listOf("bir", "ikki", "uch", "tort", "besh", "olti", "yetti", "sakkiz", "toqqiz", "on", "yigirma", "ottiz", "qirq", "ellik", "oltmish", "yetmish", "sakson", "toqson", "yuz")
        n.flatMap { listOf(it, it + "ga", it + "da") } + (
            "budilnik budilnikni taymer uygot chiroq chiroqni fonar yoq yoqib ochir ochirib qoy qoyib ovozni ovoz foiz foizga batareya zaryad qancha necha nechi " +
                "qongiroq qil qilib telefon xabar yoz yozib yubor yuborib sms deb och ochib soat soatga boldi daqiqa daqiqaga daqiqadan minutga soniyaga yarim yarimga keyin eslat " +
                "eslab qol xaritada korsat qayerda taqvimga ertalab kechqurun ertaga bugun kuni har dushanba seshanba chorshanba payshanba juma shanba yakshanba " +
                "eslatmalarimni eslatmalar bekor telegramni jarvis"
            ).split(' ')
    }.distinct()

    // Bir-biriga o'xshash eshitiladigan tovushlar.
    private val NEAR = HashMap<Int, Float>().apply {
        fun near(a: String, b: String, cost: Float) {
            for (x in a) for (y in b) if (x != y) {
                put(x.code * 256 + y.code, cost)
                put(y.code * 256 + x.code, cost)
            }
        }
        near("q", "kxg", .25f); near("k", "gx", .35f); near("x", "h", .1f); near("g", "h", .5f)
        near("o", "u", .3f); near("o", "a", .4f); near("e", "ia", .35f); near("i", "yu", .45f)
        near("b", "pv", .3f); near("d", "t", .3f); near("z", "s", .3f); near("j", "c", .3f); near("s", "c", .4f)
        near("v", "u", .5f); near("n", "m", .5f); near("l", "r", .6f)
    }

    private fun swap(a: Char, b: Char) = if (a == b) 0f else NEAR[a.code * 256 + b.code] ?: 1f
    private fun loose(c: Char) = if (c in "hyi'n") .5f else .8f

    private fun distance(a: String, from: Int, to: Int, w: String, limit: Float): Float {
        var p = FloatArray(w.length + 1)
        for (j in 1..w.length) p[j] = p[j - 1] + loose(w[j - 1])
        for (i in from until to) {
            val c = FloatArray(w.length + 1)
            c[0] = p[0] + loose(a[i])
            var low = c[0]
            for (j in 1..w.length) {
                c[j] = minOf(p[j] + loose(a[i]), c[j - 1] + loose(w[j - 1]), p[j - 1] + swap(a[i], w[j - 1]))
                low = minOf(low, c[j])
            }
            if (low > limit) return Float.MAX_VALUE
            p = c
        }
        return p[w.length]
    }

    /** Ism yoki ilova nomi eshitilishi bo'yicha o'xshashmi: "azezga" va "Aziz". */
    fun sounds(a: String, b: String): Boolean {
        if (a.length < 3 || b.length < 3) return false
        val limit = b.length * .22f
        return distance(a, 0, a.length, b, limit) <= limit
    }

    fun fix(text: String): String {
        val words = text.split(' ').map { Names.key(it).joinToString("") }.filter { it.isNotEmpty() }
        val s = words.joinToString("")
        if (s.isEmpty() || s.length > 200) return text
        val edge = HashSet<Int>()
        var at = 0
        for (w in words) {
            edge += at
            at += w.length
        }
        edge += at

        class Step(val cost: Float, val from: Int, val word: String?)

        val best = arrayOfNulls<Step>(s.length + 1)
        best[0] = Step(0f, 0, null)
        for (i in s.indices) {
            val c = best[i]!!.cost
            // Lug'atda yo'q harf: o'zgarmay o'tadi.
            val free = c + FREE
            if (best[i + 1].let { it == null || it.cost > free }) best[i + 1] = Step(free, i, null)
            for (w in WORDS) {
                val limit = if (w.length <= 3) .45f else minOf(1.7f, w.length * .27f)
                for (j in maxOf(i + 1, i + w.length - 2)..minOf(s.length, i + w.length + 2)) {
                    // So'z o'rtasidan boshlansa yoki tugasa, biroz qimmatroq.
                    val cut = (if (i in edge) 0f else .35f) + if (j in edge) 0f else .35f
                    if (w.length <= 3 && cut > .4f) continue
                    val d = distance(s, i, j, w, limit)
                    if (d > limit) continue
                    val total = c + d + cut + .3f
                    if (best[j].let { it == null || it.cost > total }) best[j] = Step(total, i, w)
                }
            }
        }
        val out = ArrayList<String>()
        var i = s.length
        val free = StringBuilder()
        while (i > 0) {
            val b = best[i]!!
            if (b.word == null) {
                free.insert(0, s[b.from])
                if (b.from in edge && b.from > 0) free.insert(0, ' ')
            } else {
                if (free.isNotBlank()) out.add(0, free.toString().trim())
                free.clear()
                out.add(0, b.word)
            }
            i = b.from
        }
        if (free.isNotBlank()) out.add(0, free.toString().trim())
        return out.joinToString(" ")
    }

    private const val FREE = .42f
}
