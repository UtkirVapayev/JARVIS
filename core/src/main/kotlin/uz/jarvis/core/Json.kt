package uz.jarvis.core

/** Kichik va qat'iy JSON. Tashqi kutubxona yo'q; chuqurlik va hajm cheklangan. */
class JsonException(message: String) : Exception(message)

object Json {
    private const val MAX_DEPTH = 64

    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value(0)
        p.end()
        return v
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String): Map<String, Any?> =
        parse(text) as? Map<String, Any?> ?: throw JsonException("obyekt kutilgan edi")

    fun write(v: Any?): String = StringBuilder().also { put(it, v, 0) }.toString()

    private fun put(o: StringBuilder, v: Any?, depth: Int) {
        if (depth > MAX_DEPTH) throw JsonException("juda chuqur")
        when (v) {
            null -> o.append("null")
            is Boolean -> o.append(v)
            is Int, is Long -> o.append(v)
            is Double -> {
                if (v.isNaN() || v.isInfinite()) throw JsonException("noto'g'ri son")
                o.append(v)
            }
            is String -> quote(o, v)
            is Map<*, *> -> {
                o.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) o.append(',')
                    first = false
                    quote(o, k as String)
                    o.append(':')
                    put(o, x, depth + 1)
                }
                o.append('}')
            }
            is List<*> -> {
                o.append('[')
                v.forEachIndexed { i, x ->
                    if (i > 0) o.append(',')
                    put(o, x, depth + 1)
                }
                o.append(']')
            }
            else -> throw JsonException("qo'llanmaydigan tur: ${v.javaClass.simpleName}")
        }
    }

    private fun quote(o: StringBuilder, s: String) {
        // Bir marta hisoblanadi: uzun matnda har belgi uchun qayta tekshirish juda sekin.
        val wellFormed = paired(s)
        o.append('"')
        for (c in s) when {
            c == '"' -> o.append("\\\"")
            c == '\\' -> o.append("\\\\")
            c == '\n' -> o.append("\\n")
            c == '\r' -> o.append("\\r")
            c == '\t' -> o.append("\\t")
            c < ' ' || c == '\u2028' || c == '\u2029' || !wellFormed && c.isSurrogate() ->
                o.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> o.append(c)
        }
        o.append('"')
    }

    // Juftlanmagan surrogat UTF-8 ga o'tganda buziladi. Tekshiruv butun satr bo'yicha:
    // bitta yolg'iz surrogat bo'lsa, shu satrdagi hammasi \u ko'rinishida yoziladi.
    private fun paired(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            if (s[i].isHighSurrogate()) {
                if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return false
                i++
            } else if (s[i].isLowSurrogate()) return false
            i++
        }
        return true
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun end() {
            ws()
            if (i != s.length) fail("ortiqcha matn")
        }

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) fail("juda chuqur")
            ws()
            if (i >= s.length) fail("kutilmagan tugash")
            return when (s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> num()
            }
        }

        private fun obj(depth: Int): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++
            ws()
            if (peek('}')) return m
            while (true) {
                ws()
                if (i >= s.length || s[i] != '"') fail("kalit kutilgan edi")
                val k = str()
                ws()
                need(':')
                // Takroriy kalit: tasdiq oynasi bir qiymatni, bajaruvchi boshqasini ko'rmasin.
                if (m.containsKey(k)) fail("takroriy kalit")
                m[k] = value(depth + 1)
                ws()
                if (peek('}')) return m
                need(',')
            }
        }

        private fun arr(depth: Int): List<Any?> {
            val l = ArrayList<Any?>()
            i++
            ws()
            if (peek(']')) return l
            while (true) {
                l.add(value(depth + 1))
                ws()
                if (peek(']')) return l
                need(',')
            }
        }

        private fun str(): String {
            val b = StringBuilder()
            i++
            while (true) {
                if (i >= s.length) fail("satr yopilmagan")
                val c = s[i++]
                when {
                    c == '"' -> return b.toString()
                    c < ' ' -> fail("boshqaruv belgisi")
                    c == '\\' -> {
                        if (i >= s.length) fail("satr yopilmagan")
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> b.append(e)
                            'b' -> b.append('\b')
                            'f' -> b.append('\u000C')
                            'n' -> b.append('\n')
                            'r' -> b.append('\r')
                            't' -> b.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) fail("\\u to'liq emas")
                                var n = 0
                                repeat(4) {
                                    val d = Character.digit(s[i++], 16)
                                    if (d < 0) fail("\\u noto'g'ri")
                                    n = n * 16 + d
                                }
                                b.append(n.toChar())
                            }
                            else -> fail("noto'g'ri belgi")
                        }
                    }
                    else -> b.append(c)
                }
            }
        }

        private fun num(): Any {
            val m = NUMBER.matchAt(s, i) ?: fail("noto'g'ri qiymat")
            i = m.range.last + 1
            val t = m.value
            if (t.none { it == '.' || it == 'e' || it == 'E' }) {
                t.toLongOrNull()?.let { return it }
            }
            val d = t.toDouble()
            if (d.isInfinite()) fail("son juda katta")
            return d
        }

        private fun lit(t: String, v: Any?): Any? {
            if (!s.startsWith(t, i)) fail("noto'g'ri qiymat")
            i += t.length
            return v
        }

        private fun peek(c: Char): Boolean {
            if (i < s.length && s[i] == c) {
                i++
                return true
            }
            return false
        }

        private fun need(c: Char) {
            if (!peek(c)) fail("'$c' kutilgan edi")
        }

        private fun ws() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        }

        private fun fail(m: String): Nothing = throw JsonException("$m ($i-o'rin)")
    }

    private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
}
