package uz.jarvis.core

/** Kontakt va ilova nomlarini telefonning o'zida qidirish. Ro'yxat modelga yuborilmaydi. */
object Names {
    private val CYR = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "yo", 'ж' to "j", 'з' to "z",
        'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r",
        'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "x", 'ц' to "s", 'ч' to "ch", 'ш' to "sh", 'щ' to "sh",
        'ъ' to "", 'ы' to "i", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya", 'ў' to "o", 'қ' to "q", 'ғ' to "g", 'ҳ' to "h",
    )

    /** Kirill/lotin, tutuq belgisi va katta-kichik harf farqini yo'qotadi. */
    fun key(s: String): List<String> {
        val o = StringBuilder()
        for (c in s.lowercase()) when {
            c in CYR -> o.append(CYR[c])
            c in "'ʻʼ‘’`´" -> {}
            c.isLetterOrDigit() -> o.append(c)
            else -> o.append(' ')
        }
        return o.split(' ').filter { it.isNotEmpty() }
    }

    /** Eng yaxshi darajadagi mosliklar; bir nechta bo'lsa, tanlovni foydalanuvchi qiladi. */
    fun <T> match(query: String, items: List<T>, name: (T) -> String): List<T> {
        val q = key(query)
        if (q.isEmpty()) return emptyList()
        val scored = items.mapNotNull { x ->
            val k = key(name(x))
            val s = when {
                k.isEmpty() -> 0
                k == q -> 4
                q.all { it in k } -> 3
                q.all { w -> w.length >= 2 && k.any { it.startsWith(w) } } -> 2
                // "onamga" -> "Onam": qo'shimcha qolib ketgan bo'lsa
                q.all { w -> k.any { it.length >= 3 && w.startsWith(it) && w.length - it.length <= 4 } } -> 1
                else -> 0
            }.let { if (it == 0 && k.isNotEmpty() && q.all { w -> k.any { n -> Repair.sounds(w, n) } }) -1 else it }
            if (s == 0) null else x to s
        }
        val best = scored.maxOfOrNull { it.second } ?: return emptyList()
        return scored.filter { it.second == best }.map { it.first }
    }
}

/** Telefon raqami. `*` va `#` taqiqlangan: xizmat kodlari pul yoki yo'naltirishga ta'sir qilishi mumkin. */
object Number {
    private val OK = Regex("\\+?[0-9]{3,15}")
    fun clean(s: String): String? = s.filterNot { it in " -()\u00a0." }.takeIf(OK::matches)
    fun looksLike(s: String) = s.none { it.isLetter() } && s.any { it.isDigit() }
}
