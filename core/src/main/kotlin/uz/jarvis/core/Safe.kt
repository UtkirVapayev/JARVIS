package uz.jarvis.core

import java.security.SecureRandom

/** Ekranga chiqadigan va modelga beriladigan ishonchsiz matnni zararsizlantirish. */
object Safe {
    private val rnd = SecureRandom()

    /**
     * Ko'rinmas va yo'nalishni o'zgartiruvchi belgilar tasdiq oynasida matnni boshqacha
     * ko'rsatishi mumkin. Ular yashirilmaydi, ko'rinadigan kodga aylantiriladi.
     */
    fun visible(s: String): String {
        val o = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == '\n'.code || cp == '\t'.code) {
                o.appendCodePoint(cp)
                continue
            }
            when (Character.getType(cp).toByte()) {
                Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE,
                Character.UNASSIGNED, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                -> o.append("[U+").append(cp.toString(16).uppercase().padStart(4, '0')).append(']')
                else -> o.appendCodePoint(cp)
            }
        }
        return o.toString()
    }

    fun oneLine(s: String, max: Int): String {
        val v = visible(s).replace('\n', ' ').replace('\t', ' ')
        return if (v.length <= max) v else v.take(max) + "…"
    }

    /** Chegara belgisi har safar tasodifiy, shuning uchun matn ichidan yopib bo'lmaydi. */
    fun wrapUntrusted(source: String, content: String): String {
        val id = ByteArray(12).also(rnd::nextBytes).joinToString("") { "%02x".format(it) }
        return "<<<ISHONCHSIZ $id manba=${oneLine(source, 40)}>>>\n$content\n<<<TUGADI $id>>>"
    }
}
