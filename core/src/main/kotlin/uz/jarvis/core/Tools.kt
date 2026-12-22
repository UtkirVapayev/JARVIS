package uz.jarvis.core

/** Amalning xavf darajasi. Uni kod belgilaydi; model o'zgartira olmaydi. */
enum class Risk {
    /** Hech narsani o'zgartirmaydi, tashqariga chiqmaydi. */
    SAFE,

    /** Nimanidir o'zgartiradi yoki tashqariga ta'sir qiladi: ekranda tasdiq. */
    CONFIRM,

    /** Ortga qaytmaydi yoki o'ta nozik: barmoq izi / ekran qulfi. */
    CRITICAL,
}

enum class ParamType { TEXT, INTEGER, BOOLEAN }

class Param(
    val name: String,
    val label: String,
    val type: ParamType,
    val description: String,
    val required: Boolean = true,
    val maxLength: Int = 500,
    val range: LongRange = Long.MIN_VALUE..Long.MAX_VALUE,
)

/** Aniqlangan amal: ko'rsatilgan narsa va bajariladigan narsa bitta joyda bog'lanadi. */
class Plan(val details: List<Pair<String, String>>, val run: () -> String)

class Tool(
    val name: String,
    /** Tasdiq oynasidagi sarlavha. Buni model emas, dastur yozadi. */
    val title: String,
    val description: String,
    val risk: Risk,
    /** SAFE, lekin suhbatda ishonchsiz matn bo'lsa tasdiq so'raladi. */
    val guarded: Boolean = false,
    val params: List<Param> = emptyList(),
    /** Tasdiq oynasiga dastur qo'shadigan ma'lumot, masalan o'chiriladigan matnning o'zi. */
    val preview: (Args) -> List<Pair<String, String>> = { emptyList() },
    /** Bajarishdan oldin aniqlash kerak bo'lsa (ism -> raqam). Berilmasa, [run] ishlatiladi. */
    val plan: ((Args) -> Plan)? = null,
    val run: (Args) -> String = { throw IllegalStateException() },
) {
    init {
        require(NAME.matches(name)) { "vosita nomi noto'g'ri: $name" }
        require(params.map { it.name }.toSet().size == params.size) { "takroriy parametr: $name" }
    }

    private companion object {
        val NAME = Regex("[a-z][a-z0-9_]{1,40}")
    }
}

/** Tekshirilgan, o'zgarmas argumentlar. Tasdiqlangan narsa aynan bajariladi. */
class Args internal constructor(private val values: Map<String, Any>) {
    fun text(name: String): String = values[name] as String
    fun textOr(name: String, other: String): String = values[name] as? String ?: other
    fun integer(name: String): Long = values[name] as Long
    fun boolean(name: String): Boolean = values[name] as Boolean
    fun has(name: String): Boolean = name in values
    internal fun raw(name: String): Any? = values[name]
}

class BadArguments(message: String) : Exception(message)

class ToolRegistry(tools: List<Tool>) {
    private val byName: Map<String, Tool> = tools.associateBy { it.name }
    val all: List<Tool> = tools.toList()

    init {
        require(byName.size == tools.size) { "takroriy vosita nomi" }
    }

    operator fun get(name: String): Tool? = byName[name]

    /** Noma'lum maydon, noto'g'ri tur, haddan uzun matn: hammasi rad etiladi. */
    fun validate(tool: Tool, given: Map<String, Any?>): Args {
        val known = tool.params.associateBy { it.name }
        for (k in given.keys) if (k !in known) throw BadArguments("noma'lum parametr: ${Safe.oneLine(k, 40)}")
        val out = LinkedHashMap<String, Any>()
        for (p in tool.params) {
            val v = given[p.name]
            if (v == null) {
                if (p.required) throw BadArguments("parametr yetishmaydi: ${p.name}")
                continue
            }
            out[p.name] = when (p.type) {
                ParamType.TEXT -> {
                    val s = v as? String ?: throw BadArguments("${p.name}: matn kutilgan")
                    if (p.required && s.isBlank()) throw BadArguments("${p.name}: bo'sh")
                    if (s.length > p.maxLength) throw BadArguments("${p.name}: ${p.maxLength} belgidan uzun")
                    s
                }
                ParamType.INTEGER -> {
                    val n = when {
                        v is Long -> v
                        v is Double && v % 1.0 == 0.0 && v > -9e15 && v < 9e15 -> v.toLong()
                        else -> throw BadArguments("${p.name}: butun son kutilgan")
                    }
                    if (n !in p.range) throw BadArguments("${p.name}: ruxsat etilgan oraliqdan tashqarida")
                    n
                }
                ParamType.BOOLEAN -> v as? Boolean ?: throw BadArguments("${p.name}: ha/yo'q kutilgan")
            }
        }
        return Args(out)
    }
}
